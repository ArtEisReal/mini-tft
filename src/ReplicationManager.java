import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Verwaltet den Server-Server-Zustandsstrom (S-S-Contract) und loest die
 * Probleme der variablen Netz-Verzoegerung auf:
 *
 *  1. FALSCHE REIHENFOLGE: Die Seq-Folge je Herkunft wird ueberwacht.
 *     Kommt eine spaetere Seq vor einer frueheren an (Delay-Inversion), wird
 *     sie in einer Hold-back-Queue zurueckgehalten, bis die Luecke gefuellt
 *     ist - danach wird sie in kausaler Reihenfolge angewendet.
 *  2. VERALTETE NACHRICHTEN: Die Vektoruhr des Consits wird mit dem eigenen
 *     Stand vergliechen. Ein kausal AELTERER Consit wird verworfen (State-
 *     basierte Replikation: kein Zurueckdrehen noetig).
 *  3. KONKURRENZ: Wenn beide Server gleichzeitig geschrieben haben
 *     (z.B. zwei gleichzeitige Joins), greift eine deterministische
 *     Konfliktloesung - beide Replikas entscheiden identisch und konvergieren.
 *
 * Zustandsanwendung und Callback-Auslieferung uebernimmt der {@link ConsitApplier}
 * (die LocalServer-Instanz); diese Klasse kuemmert sich nur um Uhr, Seq und
 * Reihenfolge.
 */
public final class ReplicationManager {

    /** Ergebnis einer apply-Entscheidung (fuer Logs und Demo-Anzeige). */
    public enum Outcome {
        /** Consit angewendet (kausal neu). */
        APPLIED,
        /** Beitritts-Konflikt geloest: Sitzplaetze gemergt. */
        MERGED,
        /** Wegen Luecke zurueckgehalten (falsche Reihenfolge). */
        HELD,
        /** Seq bereits angewendet (Duplikat). */
        DROPPED_DUPLICATE,
        /** Kausal veraltet - verworfen. */
        DROPPED_STALE,
        /** Konkurrenter Schreibzugriff - deterministisch verworfen. */
        DROPPED_CONFLICT
    }

    /** Rueckkanal zum LocalServer: Zustand anwenden, Events ausliefern. */
    public interface ConsitApplier {
        /** Wendet den uebertragenen Spielstand auf die lokale Engine an (ohne Callbacks). */
        void applyState(ReplicaStateDto state);

        /** Liefert den lokalen Vollzustand (fuer den Beitritts-Merge). */
        ReplicaStateDto exportState();

        /** Spielt die mitgelieferten Client-Callbacks an den eigenen Client ab. */
        void deliverEvents(List<CallbackEventDto> events);

        /** Aktuelle Runde der lokalen Engine (0 = noch nicht gestartet). */
        int localRound();

        /** Ein state-sync wurde angewendet: Clients sollen neu laden. */
        void onStateSyncApplied();

        /**
         * Ein state-sync wurde verworfen, weil er unsere letzten eigenen
         * Schreibungen noch nicht sieht. Der eigene Server fordert den Stand
         * spaeter erneut an (der Peer hat unsere Nachricht inzwischen erhalten).
         */
        void onStateSyncStale();
    }

    private final String myServerId;
    private final ConsitApplier applier;

    /** Eigene Uhr [server-0, server-1] - spiegelt den angewandten Zustand wider. */
    private final VectorClock localClock = new VectorClock();

    /** Hoechste bereits angewandte Seq je Herkunftsserver. */
    private final Map<String, Integer> appliedSeq = new HashMap<>();

    /** Hold-back-Queues: Herkunft -> (Seq -> Consit) fuer Luecken. */
    private final Map<String, TreeMap<Integer, ConsitDTO>> pending = new HashMap<>();

    /** Zeitpunkt, zu dem sich die aelteste offene Luecke je Herkunft gebildet hat. */
    private final Map<String, Long> gapSince = new HashMap<>();

    /** Reentrancy-Schutz fuer drainPending(). */
    private boolean draining = false;

    public ReplicationManager(String myServerId, ConsitApplier applier) {
        this.myServerId = myServerId;
        this.applier = applier;
    }

    /** Liefert die eigene Vektoruhr (wird vom LocalServer beim Bauen eines Consit inkrementiert). */
    public VectorClock localClock() {
        return localClock;
    }

    /**
     * Wendet einen empfangenen Consit an (Reihenfolge, Luecken, Vektoruhr).
     * Danach werden alle in der Hold-back-Queue wartenden Nachfolger nachgezogen.
     *
     * @return das Ergebnis der Entscheidung (fuer Logging/Demo)
     */
    public synchronized Outcome apply(ConsitDTO consit) {
        Outcome outcome = decide(consit);
        drainPending();
        return outcome;
    }

    /**
     * Alter der aeltesten offenen Luecke in ms, oder -1 wenn keine Luecke offen ist.
     * Der LocalServer laeuft damit periodesch und fordert bei Bedarf den
     * vollstaendigen Spielstand an (requestState).
     */
    public synchronized long oldestGapAgeMs() {
        long oldest = -1;
        for (long since : gapSince.values()) {
            long age = System.currentTimeMillis() - since;
            if (age > oldest) oldest = age;
        }
        return oldest;
    }

    // ---------- Entscheidungslogik ----------

    private Outcome decide(ConsitDTO c) {
        String origin = c.originServerId();
        if (origin == null || origin.equals(myServerId)) {
            // Eigene Nachrichten werden nie zurueckgespiegelt (Schutz gegen Loops).
            return Outcome.DROPPED_DUPLICATE;
        }
        int seq = c.seq();
        int already = appliedSeq.getOrDefault(origin, 0);
        VectorClock.CausalRelation rel = c.vc().compare(localClock);

        // --- Duplikat: Seq bereits angewendet ---
        if (seq <= already) {
            log("DROP DUP    " + c.describe() + " (Seq " + seq + " <= " + already + ")");
            return Outcome.DROPPED_DUPLICATE;
        }

        // --- Kausal veraltet / identisch: verwerfen, Fortschritt vermerken ---
        if (rel == VectorClock.CausalRelation.BEFORE || rel == VectorClock.CausalRelation.EQUAL) {
            appliedSeq.put(origin, seq);
            gapSince.remove(origin);
            log("DROP STALE  " + c.describe() + " (kausal vor eigenem Stand " + localClock + ")");
            return Outcome.DROPPED_STALE;
        }

        // --- state-sync: vollstaendiger Stand, umgeht die Seq-Luecken-Regel ---
        if (ConsitDTO.OP_STATE_SYNC.equals(c.op())) {
            if (rel == VectorClock.CausalRelation.AFTER) {
                return doApply(c);
            }
            // CONCURRENT: der Peer sieht unsere letzten Schreibungen noch nicht.
            // Anwenden wuerde die eigenen Schreibungen zurueckdrehen -> verwerfen
            // und spaeter erneut anfordern.
            appliedSeq.put(origin, seq);
            gapSince.remove(origin);
            log("DROP SYNC   " + c.describe() + " (concurrent - eigene Schreibungen noch nicht beim Peer)");
            applier.onStateSyncStale();
            return Outcome.DROPPED_CONFLICT;
        }

        // --- Luecke: zurueckhalten, bis die fehlende Seq ankommt (falsche Reihenfolge!) ---
        if (seq > already + 1) {
            pending.computeIfAbsent(origin, k -> new TreeMap<>()).put(seq, c);
            gapSince.putIfAbsent(origin, System.currentTimeMillis());
            log("HOLD GAP    " + c.describe() + " (erwartet " + (already + 1) + ", warte auf Vorgaenger)");
            return Outcome.HELD;
        }

        // --- Seq passt, kausal neu: anwenden ---
        if (rel == VectorClock.CausalRelation.AFTER) {
            return doApply(c);
        }

        // --- CONCURRENT: paralleler Schreibzugriff ---
        // Beitrittsphase (noch keine Runde): Sitze mergen - beide gleichzeitigen
        // Joins bleiben sichtbar, statt dass ein Consit den anderen zurueckdraengt.
        if (c.state().round() == 0 && applier.localRound() == 0) {
            ReplicaStateDto merged = mergeJoinState(c);
            applier.applyState(merged);
            mergeClock(c.vc());
            appliedSeq.put(origin, seq);
            gapSince.remove(origin);
            applier.deliverEvents(c.events());
            log("MERGE JOIN  " + c.describe() + " -> Sitze zusammengefuehrt (Uhr " + localClock + ")");
            return Outcome.MERGED;
        }

        // Sonst: deterministischer Tie-Break - die groessere Vektoruhr gewinnt
        // (lexikographisch). Beide Replikas vergleichen dasselbe Uhrenpaar und
        // entscheiden deshalb identisch -> beide konvergieren auf denselben Stand.
        if (compareLex(c.vc(), localClock) > 0) {
            log("CONFLICT    " + c.describe() + " -> eingehender Consit gewinnt");
            return doApply(c);
        }
        appliedSeq.put(origin, seq);
        gapSince.remove(origin);
        log("DROP CONFLICT " + c.describe() + " -> eigener Stand gewinnt (deterministisch)");
        return Outcome.DROPPED_CONFLICT;
    }

    private Outcome doApply(ConsitDTO c) {
        applier.applyState(c.state());
        mergeClock(c.vc());
        appliedSeq.put(c.originServerId(), c.seq());
        gapSince.remove(c.originServerId());
        applier.deliverEvents(c.events());
        if (ConsitDTO.OP_STATE_SYNC.equals(c.op())) {
            applier.onStateSyncApplied();
        }
        log("APPLY       " + c.describe() + " (Uhr " + localClock + ")");
        return Outcome.APPLIED;
    }

    /** Elementweises Maximum der eigenen Uhr mit einer empfangenen. */
    private void mergeClock(VectorClock other) {
        for (int i = 0; i < VectorClock.SIZE; i++) {
            localClock.set(i, Math.max(localClock.get(i), other.get(i)));
        }
    }

    /**
     * Fuehrt zwei KONKURRENTE Beitritts-Zustaende zusammen: pro Sitz gewinnt
     * die Seite, die den Platz belegt hat; wenn BEIDE denselben Platz belegt
     * haben (sollte bei fester Server-ID-Sitzwahl nicht vorkommen), entscheidet
     * deterministisch die groessere Vektoruhr.
     */
    private ReplicaStateDto mergeJoinState(ConsitDTO incoming) {
        ReplicaStateDto local = applier.exportState();
        ReplicaStateDto inc = incoming.state();
        boolean incWins = compareLex(incoming.vc(), localClock) > 0;

        PlayerSeat p0 = mergeSeat(local.p0Joined(), local.p0(), inc.p0Joined(), inc.p0(), incWins);
        PlayerSeat p1 = mergeSeat(local.p1Joined(), local.p1(), inc.p1Joined(), inc.p1(), incWins);

        // Skalare Felder: in der Beitrittsphase (Runde 0) identisch; RNG/Ids werden
        // beim Start des Spiels ohnehin vom startenden Server uebernommen.
        return new ReplicaStateDto(inc.round(), inc.turn(), inc.gameOver(), inc.winnerName(),
                p0.joined, p1.joined, p0.player, p1.player,
                inc.rngState(), inc.nextUnitId());
    }

    private record PlayerSeat(boolean joined, PlayerDto player) {}

    private PlayerSeat mergeSeat(boolean localJoined, PlayerDto localPlayer,
                                 boolean incJoined, PlayerDto incPlayer, boolean incWins) {
        if (localJoined && incJoined) {
            // Beide beanspruchen denselben Platz: deterministisch Tie-Break.
            return incWins ? new PlayerSeat(true, incPlayer) : new PlayerSeat(true, localPlayer);
        }
        if (incJoined) return new PlayerSeat(true, incPlayer);
        if (localJoined) return new PlayerSeat(true, localPlayer);
        return new PlayerSeat(false, localPlayer);
    }

    /** Lexikographischer Vektoruhr-Vergleich: >0 wenn a groesser als b. */
    private static int compareLex(VectorClock a, VectorClock b) {
        for (int i = 0; i < VectorClock.SIZE; i++) {
            int d = a.get(i) - b.get(i);
            if (d != 0) return d;
        }
        return 0;
    }

    // ---------- Hold-back-Queue entleeren ----------

    private void drainPending() {
        if (draining) return; // Reentrancy: doApply -> deliverEvents -> ... -> apply
        draining = true;
        try {
            boolean progress;
            do {
                progress = false;
                for (String origin : new ArrayList<>(pending.keySet())) {
                    TreeMap<Integer, ConsitDTO> queue = pending.get(origin);
                    // Veraltete Eintraege (durch state-sync uebersprungen) rauswerfen
                    int applied = appliedSeq.getOrDefault(origin, 0);
                    queue.headMap(applied + 1, false).clear();
                    while (true) {
                        ConsitDTO head = queue.get(applied + 1);
                        if (head == null) break;
                        queue.remove(applied + 1);
                        decide(head); // Seq passt -> wird angewendet oder verworfen
                        applied = appliedSeq.getOrDefault(origin, 0);
                        progress = true;
                    }
                    if (queue.isEmpty()) gapSince.remove(origin);
                }
                pending.entrySet().removeIf(e -> e.getValue().isEmpty());
            } while (progress);
        } finally {
            draining = false;
        }
    }

    private void log(String line) {
        System.out.println("  [REPL " + myServerId + "] " + line);
    }
}
