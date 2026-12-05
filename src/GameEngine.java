// AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
// AI-GENERATED-END

/**
 * Spiellogik. Implementiert GameService (Design Pattern: Facade).
 * Läuft auf dem Server; der Client sieht nur GameService + DTOs.
 *
 * Technologieunabhaengig: keine RMI-Abhaengigkeit mehr.
 * Fuer RMI-Betrieb wird RmiGameService als Adapter verwendet.
 * Fuer den JMS-Betrieb (Praktikum 3) steckt hinter JmsGameSkeleton jeweils
 * EINE GameEngine pro lokalem Server (siehe LocalServer).
 *
 * Einheiten: Kauf -> Bench -> per toField aufs Feld (begrenzt durch das Level).
 * 3 gleiche Einheiten (Bench + Feld zusammen) verschmelzen zur naechsten Sternstufe.
 *
 * Sitze/Beitritt (Praktikum 3): Die beiden Sitzplaetze koennen leer sein
 * (joined = false). ueber join() meldet sich ein Client an und bekommt einen
 * Platz; ueber leave() wird er wieder freigegeben. Der Primärserver (der dessen
 * Spieler am Zug ist) entscheidet mit canStart(), wann Runde 1 beginnt.
 */
public class GameEngine implements GameService {
    // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
    /** Brettgroesse und Bretthalfte: Spieler 0 besetzt die oberen Zeilen, Spieler 1 die unteren. */
    static final int BOARD_SIZE = 9;
    static final int PLAYER_ROWS = 4;
    /** Auf dem Feld duerfen hoechstens Level Einheiten stehen; Leveln kostet Gold. */
    static final int START_LEVEL = 2;
    static final int MAX_LEVEL = 9;
    static final int LEVEL_COST = 4;
    static final int BENCH_SIZE = 9;
    static final int SHOP_SIZE = 3;
    static final int REROLL_COST = 1;
    static final int INCOME = 5;

    private final Player[] players;
    /**
     * Client-ID der Spieler auf den Sitzen 0/1 (null = Sitzplatz frei).
     * Wird beim join() gespeichert, damit ein Reconnect desselben Clients
     * denselben Platz zurueckbekommt.
     */
    private final String[] clientIds = new String[2];
    private final List<GameListener> listeners = new ArrayList<>();
    private final UnitFactory factory;
    private int round = 0;
    private boolean gameOver = false;
    private String winnerName = null;
    /** Welcher Spieler ist aktuell am Zug (0 oder 1). */
    private int turn = 0;
    /**
     * Bevorzugter Sitzplatz fuer join() (-1 = erster freier Platz).
     * Der lokale Server setzt den Index seiner Server-ID ein, damit sich die
     * beiden Clients nie um denselben Platz "raufen" (sonst waeren zwei
     * gleichzeitige Joins nicht auflösbar - beide Replikas muessten sonst
     * unterschiedliche Sitzzuweisungen zusammenfuehren).
     */
    private final int seatPreference;
    /**
     * Darf ein NEUES Spiel gestartet werden, obwohl round > 0 ist?
     * Wird beim Verlassen eines laufenden Spiels gesetzt (leave -> Neuanmeldung
     * = Rematch). Nach einem regulaeren Spielende ohne leave gibt es keinen
     * automatischen Neustart.
     */
    private boolean rematchAllowed = false;
    /**
     * Fuehrt die Engine Kaempfe asynchron aus (Default: ja - RMI-Pfad, um
     * Deadlocks beim Ruecksprung der Callbacks zu vermeiden).
     * Der JMS-Pfad schaltet das ab (setCombatAsync(false)): dort muss EIN
     * Kommando EINEN abgeschlossenen Zustandsuebergang ergeben, sonst waere
     * der uebertragene Consit unvollstaendig (verlorene Updates beim Primärwechsel).
     */
    private boolean combatAsync = true;
    // AI-GENERATED-END

    // AI-GENERATED-START: Konstruktoren - Bestandskonstruktoren delegieren - 2026-11-02 12:41 CET
    /**
     * Erstellt eine LEERE GameEngine (Praktikum 3, JMS-Pfad):
     * beide Sitzplaetze sind frei, die Clients melden sich per join() an.
     */
    public GameEngine() {
        this(-1);
    }

    /**
     * Erstellt eine leere GameEngine mit bevorzugtem Sitzplatz fuer join()
     * (LocalServer: der eigene Client bekommt immer den Platz seiner Server-ID).
     */
    public GameEngine(int seatPreference) {
        this.seatPreference = seatPreference;
        this.factory = new UnitFactory(new Random());
        this.players = new Player[] {new Player(0, null), new Player(1, null)};
    }

    /** Erstellt die GameEngine (lokal, ohne RMI-Export). Beide Plaetze sind belegt. */
    protected GameEngine(String name0, String name1) {
        this(name0, name1, new UnitFactory(new Random()));
    }

    /**
     * Erstellt die GameEngine mit einem festen Port (nur fuer RMI-Betrieb ueber RmiGameService).
     * Der Parameter wird hier ignoriert; RmiGameService exportiert das Objekt.
     */
    protected GameEngine(String name0, String name1, int port) {
        this(name0, name1, new UnitFactory(new Random()));
    }

    /** Mit eigener Factory (z.B. fuer deterministische Tests). */
    protected GameEngine(String name0, String name1, UnitFactory factory) {
        this.seatPreference = -1;
        this.factory = factory;
        players = new Player[] {new Player(0, name0), new Player(1, name1)};
        // Bestandskonstruktoren (RMI/lokal): beide Plaetze gelten als beigetreten.
        players[0].joined = true;
        players[1].joined = true;
        clientIds[0] = "fixed-0";
        clientIds[1] = "fixed-1";
    }
    // AI-GENERATED-END

    // AI-GENERATED-START: Snapshots fuer Verzoegerungskompensation (Rewind/Replay) - 2026-11-15 CET
    /**
     * Tiefe Kopie des kompletten Spielzustands. Wird vor jedem Befehl erzeugt,
     * damit der Server bei einer verspaeteten Nachricht auf den frueheren
     * Zustand zurueckspulen und die spaeteren Befehle erneut ausfuehren kann.
     */
    public static final class Snapshot {
        private final int round;
        private final int turn;
        private final boolean gameOver;
        private final String winnerName;
        private final PlayerSnapshot[] players;
        private final long rngState;
        private final int nextUnitId;

        private Snapshot(int round, int turn, boolean gameOver, String winnerName,
                         Player[] players, UnitFactory factory) {
            this.round = round;
            this.turn = turn;
            this.gameOver = gameOver;
            this.winnerName = winnerName;
            this.players = new PlayerSnapshot[players.length];
            for (int i = 0; i < players.length; i++) {
                this.players[i] = new PlayerSnapshot(players[i]);
            }
            this.rngState = factory.rngState();
            this.nextUnitId = factory.nextId();
        }
    }

    private static final class PlayerSnapshot {
        private final int id;
        private final String name;
        private final boolean joined;
        private final int hp;
        private final int gold;
        private final int level;
        private final boolean ready;
        private final List<Unit> board;
        private final List<Unit> bench;
        private final List<Unit> shop;

        private PlayerSnapshot(Player p) {
            this.id = p.id;
            this.name = p.name;
            this.joined = p.joined;
            this.hp = p.hp;
            this.gold = p.gold;
            this.level = p.level;
            this.ready = p.ready;
            this.board = copyUnits(p.board);
            this.bench = copyUnits(p.bench);
            this.shop = copyUnits(p.shop);
        }

        private static List<Unit> copyUnits(List<Unit> units) {
            List<Unit> copy = new ArrayList<>(units.size());
            for (Unit u : units) copy.add(u.copy());
            return copy;
        }
    }

    /** Erzeugt einen Snapshot des aktuellen Zustands (unter dem Engine-Lock). */
    public synchronized Snapshot snapshot() {
        return new Snapshot(round, turn, gameOver, winnerName, players, factory);
    }

    /** Stellt einen frueheren Zustand wieder her (unter dem Engine-Lock). */
    public synchronized void restore(Snapshot snapshot) {
        this.round = snapshot.round;
        this.turn = snapshot.turn;
        this.gameOver = snapshot.gameOver;
        this.winnerName = snapshot.winnerName;
        for (int i = 0; i < players.length; i++) {
            Player p = players[i];
            PlayerSnapshot s = snapshot.players[i];
            p.name = s.name;
            p.joined = s.joined;
            p.hp = s.hp;
            p.gold = s.gold;
            p.level = s.level;
            p.ready = s.ready;
            p.board.clear();
            for (Unit u : s.board) p.board.add(u.copy());
            p.bench.clear();
            for (Unit u : s.bench) p.bench.add(u.copy());
            p.shop.clear();
            for (Unit u : s.shop) p.shop.add(u.copy());
        }
        factory.restoreRng(snapshot.rngState);
        factory.restoreNextId(snapshot.nextUnitId);
    }
    // AI-GENERATED-END

    // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
    /**
     * Startet das erste Spiel (Runde 1).
     *
     * @return true, wenn das Spiel gestartet wurde; false, wenn die Startbedingungen
     *         ({@link #canStart()}) nicht erfuellt sind (z.B. weil ein anderer
     *         Server das Spiel bereits gestartet hat).
     */
    public synchronized boolean start() {
        if (!canStart()) return false;
        rematchAllowed = false;
        startRound();
        return true;
    }

    /**
     * Duerfen die Plaetze belegt und ein (Neu-)Spiel gestartet werden?
     * Beide Spieler muessen beigetreten sein, es darf kein laufendes Spiel
     * geben, und nach einem laufenden Spiel erst nach einem leave+join (Rematch).
     */
    public synchronized boolean canStart() {
        return players[0].joined && players[1].joined && !isRunning()
                && (round == 0 || rematchAllowed);
    }

    /** Aktuelle Runde (0 = Spiel noch nicht gestartet). */
    public synchronized int currentRound() {
        return round;
    }

    /** Laeuft gerade ein Spiel (gestartet und nicht vorbei)? */
    public synchronized boolean isRunning() {
        return round > 0 && !gameOver;
    }

    /** Sind beide Sitzplaetze belegt? */
    public synchronized boolean bothJoined() {
        return players[0].joined && players[1].joined;
    }

    @Override
    // AI-GENERATED-END
    public synchronized void addListener(GameListener listener) {
        // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
        listeners.add(listener);
        // AI-GENERATED-END
        // AI-GENERATED-START: Feedback, wenn sich ein Client registriert - 2026-11-02 13:02 CET
        System.out.println("Client verbunden (Listener registriert) - insgesamt "
                + listeners.size() + " Listener.");
        // AI-GENERATED-END
    // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
    }

    // ---------- Beitritt / Verlassen (Praktikum 3) ----------

    /**
     * Ein Client tritt dem Spiel bei und bekommt den ersten freien Sitzplatz
     * (bevorzugt den {@code seatPreference}-Platz, damit sich die beiden lokalen
     * Server nie um denselben Platz raufen).
     *
     * @return die zugewiesene Spieler-ID (0 oder 1)
     * @throws GameRuleException wenn beide Plaetze belegt sind
     */
    @Override
    public synchronized int join(String clientId, String name) throws GameRuleException {
        // Reconnect: dieselbe Client-ID bekommt ihren alten Platz zurueck.
        for (int i = 0; i < 2; i++) {
            if (players[i].joined && clientId != null && clientId.equals(clientIds[i])) {
                return i;
            }
        }
        int seat = pickSeat();
        if (seat < 0) throw new GameRuleException("Spiel ist voll - beide Plaetze sind belegt");

        players[seat].resetStats(name);
        players[seat].joined = true;
        clientIds[seat] = clientId;
        System.out.println("[JOIN] " + clientId + " belegt Sitz " + seat
                + " (Name: " + players[seat].name + ")");

        fire(l -> l.onPlayerJoined(seat, players[seat].name));
        // Der Start erfolgt NICHT hier: nur der Server, dessen eigener Client
        // Sitz 0 hat, startet das Spiel (siehe LocalServer.shouldStart()),
        // sonst starteten BEIDE Replikas mit unterschiedlichem RNG-Zustand.
        return seat;
    }

    /**
     * Der Spieler mit der ID verlaesst das Spiel; der Platz wird frei.
     * Laeuft noch ein Spiel, endet es mit dem verbleibenden Spieler als Gewinner.
     */
    @Override
    public synchronized void leave(int playerId) throws GameRuleException {
        Player p = player(playerId);
        if (!p.joined) throw new GameRuleException("Spieler " + playerId + " ist nicht beigetreten");

        boolean wasRunning = isRunning();
        p.joined = false;
        p.ready = false;
        clientIds[playerId] = null;
        if (round > 0) rematchAllowed = true; // leave + join = Rematch
        System.out.println("[LEAVE] Spieler " + playerId + " (" + p.name + ") verlaesst das Spiel"
                + (wasRunning ? " - laufendes Spiel wird beendet" : ""));

        fire(l -> l.onPlayerLeft(playerId));
        if (wasRunning) {
            gameOver = true;
            winnerName = players[1 - playerId].name;
            fire(l -> l.onGameOver(winnerName));
        }
    }

    /** Erster freier Platz (bevorzugt die eigene Server-ID), -1 wenn keiner frei. */
    private int pickSeat() {
        if (seatPreference >= 0 && !players[seatPreference].joined) return seatPreference;
        for (int i = 0; i < 2; i++) {
            if (!players[i].joined) return i;
        }
        return -1;
    }

    // ---------- Replikation: Zustand exportieren/anwenden (Praktikum 3) ----------

    /**
     * Liefert den vollstaendigen, spieler-unabhaengigen Spielstand
     * (Nutzlast des {@link ConsitDTO} fuer die Server-Server-Replikation).
     */
    public synchronized ReplicaStateDto exportState() {
        return new ReplicaStateDto(round, turn, gameOver, winnerName,
                players[0].joined, players[1].joined,
                players[0].toDto(false), players[1].toDto(false),
                factory.rngState(), factory.nextId());
    }

    /**
     * Wendet einen uebertragenen Spielstand an (State-basierte Replikation).
     *
     * Es werden bewusst KEINE Callbacks ausgeloest - der empfangende Server
     * spielt die mitgelieferten {@link CallbackEventDto}s selbst an seinen
     * Client ab (siehe LocalServer.update()).
     */
    public synchronized void applyState(ReplicaStateDto s) {
        this.round = s.round();
        this.turn = s.turn();
        this.gameOver = s.gameOver();
        this.winnerName = s.winnerName();
        if (s.p0() != null) players[0].applyDto(s.p0(), s.p0Joined());
        else players[0].joined = s.p0Joined();
        if (s.p1() != null) players[1].applyDto(s.p1(), s.p1Joined());
        else players[1].joined = s.p1Joined();
        factory.restoreRng(s.rngState());
        factory.restoreNextId(s.nextUnitId());
    }

    /** Setzt, ob Kaempfe asynchron laufen sollen (JMS-Pfad: false, siehe Feld-Doku). */
    public synchronized void setCombatAsync(boolean async) {
        this.combatAsync = async;
    }

    /** Feuert einen Callback an alle Listener (Exception abgefangen). */
    private void fire(java.util.function.Consumer<GameListener> callback) {
        for (GameListener l : listeners) {
            try { callback.accept(l); }
            catch (Exception e) {
                System.err.println("Listener-Callback fehlgeschlagen: " + e.getMessage());
            }
        }
    }

    // ---------- Befehle (vom Client aufgerufen) ----------

    @Override
    // AI-GENERATED-END
    public synchronized PlayerDto buy(int playerId, int slot) throws GameRuleException {
        // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
        Player p = activePlayer(playerId);
        int idx = slot - 1;
        if (idx < 0 || idx >= p.shop.size()) throw new GameRuleException("Ungueltiger Shop-Slot: " + slot);
        Unit u = p.shop.get(idx);
        if (p.bench.size() >= BENCH_SIZE) throw new GameRuleException("Bench ist voll (" + BENCH_SIZE + ") - verkaufe etwas");
        if (p.gold < u.cost) throw new GameRuleException("Zu wenig Gold: " + u.name + " kostet " + u.cost + ", du hast " + p.gold);
        p.gold -= u.cost;
        p.bench.add(p.shop.remove(idx));
        combine(p);
        return p.toDto(false);
    }

    @Override
    // AI-GENERATED-END
    public synchronized PlayerDto sell(int playerId, int index) throws GameRuleException {
        // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
        Player p = activePlayer(playerId);
        Unit u = fieldUnit(p, index);
        p.gold += u.sellValue();
        p.board.remove(u);
        return p.toDto(false);
    }

    @Override
    // AI-GENERATED-END
    public synchronized PlayerDto sellBench(int playerId, int slot) throws GameRuleException {
        // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
        Player p = activePlayer(playerId);
        Unit u = benchUnit(p, slot);
        p.gold += u.sellValue();
        p.bench.remove(u);
        return p.toDto(false);
    }

    @Override
    // AI-GENERATED-END
    public synchronized PlayerDto move(int playerId, int index, int row, int col) throws GameRuleException {
        // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
        Player p = activePlayer(playerId);
        Unit u = fieldUnit(p, index);
        checkOwnHalf(p, row, col);
        Unit occupant = occupant(p, row, col);
        if (occupant != null && occupant != u) { // Tausch innerhalb des Feldes
            occupant.row = u.row;
            occupant.col = u.col;
        }
        u.row = row;
        u.col = col;
        return p.toDto(false);
    }

    @Override
    // AI-GENERATED-END
    public synchronized PlayerDto toField(int playerId, int benchSlot, int row, int col) throws GameRuleException {
        // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
        Player p = activePlayer(playerId);
        Unit u = benchUnit(p, benchSlot);
        checkOwnHalf(p, row, col);
        Unit occupant = occupant(p, row, col);
        if (occupant == null && p.board.size() >= p.level)
            throw new GameRuleException("Feld voll (" + p.board.size() + "/" + p.level
                    + ") - tausche eine Einheit aus oder steige ein Level auf");
        p.bench.remove(u);
        if (occupant != null) { // Tausch: die Feld-Einheit geht auf die Bench-Platz
            p.board.remove(occupant);
            occupant.row = -1;
            occupant.col = -1;
            p.bench.add(occupant);
        }
        u.row = row;
        u.col = col;
        p.board.add(u);
        return p.toDto(false);
    }

    @Override
    // AI-GENERATED-END
    public synchronized PlayerDto toBench(int playerId, int index) throws GameRuleException {
        // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
        Player p = activePlayer(playerId);
        Unit u = fieldUnit(p, index);
        if (p.bench.size() >= BENCH_SIZE) throw new GameRuleException("Bench ist voll (" + BENCH_SIZE + ")");
        p.board.remove(u);
        u.row = -1;
        u.col = -1;
        p.bench.add(u);
        return p.toDto(false);
    }

    @Override
    // AI-GENERATED-END
    public synchronized PlayerDto levelUp(int playerId) throws GameRuleException {
        // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
        Player p = activePlayer(playerId);
        if (p.level >= MAX_LEVEL) throw new GameRuleException("Maximales Level erreicht (" + MAX_LEVEL + ")");
        if (p.gold < LEVEL_COST) throw new GameRuleException("Zu wenig Gold zum Leveln (" + LEVEL_COST + ")");
        p.gold -= LEVEL_COST;
        p.level++;
        return p.toDto(false);
    }

    @Override
    // AI-GENERATED-END
    public synchronized PlayerDto reroll(int playerId) throws GameRuleException {
        // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
        Player p = activePlayer(playerId);
        if (p.gold < REROLL_COST) throw new GameRuleException("Zu wenig Gold fuer Reroll (" + REROLL_COST + ")");
        p.gold -= REROLL_COST;
        refillShop(p);
        return p.toDto(false);
    }

    @Override
    // AI-GENERATED-END
    public PlayerDto ready(int playerId) throws GameRuleException {
        // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
        Player p;
        boolean bothReady;
        int turnValue;
        PlayerDto result;

        synchronized (this) {
            p = activePlayer(playerId);
            p.ready = true;
            turn = 1 - playerId; // Nächster Spieler ist dran
            bothReady = players[0].ready && players[1].ready;
            turnValue = turn;
            result = p.toDto(false);
        } // Lock wird hier freigegeben, VOR den Callbacks

        // Callbacks AUSSERHALB des Locks senden, damit Clients getState() aufrufen koennen.
        for (GameListener l : listeners) {
            try { l.onTurnChanged(turnValue); }
            catch (Exception e) {
                System.err.println("Listener-Callback fehlgeschlagen: " + e.getMessage());
            }
        }

        // AI-GENERATED-START: Kampf-Modus asynchron/synchron (JMS: synchron) - 2026-12-05 CET
        // Callbacks AUSSERHALB des Locks senden, damit Clients getState() aufrufen koennen.
        // Kampf-Start:
        //  - asynchron (RMI/lokal): Deadlock-Vermeidung, die Clients warten auf die
        //    ready()-Antwort, waehrend die Callbacks zuruecklaufen wuerden;
        //  - synchron (JMS-Pfad, LocalServer): EIN Kommando muss EINEN vollstaendigen
        //    Zustandsuebergang ergeben, damit der Consit nach ready() alle Effekte
        //    (Kampf, Rundenwechsel) enthaelt - sonst ginge beim Primärwechsel
        //    der Zustand des laufenden Kampfes verloren.
        if (bothReady) {
            if (combatAsync) {
                Thread combatThread = new Thread(this::resolveCombatInternal, "combat");
                combatThread.start();
            } else {
                resolveCombatInternal();
            }
        }
        // AI-GENERATED-END
        return result;
    }

    @Override
    // AI-GENERATED-END
    public synchronized GameStateDto getState(int playerId) throws GameRuleException {
        // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
        Player p = player(playerId);
        Player opp = players[1 - playerId];
        return new GameStateDto(round, p.toDto(false), opp.toDto(true), gameOver, winnerName, turn);
    }
    // AI-GENERATED-END

    // AI-GENERATED-START: Aufgabe 6 - Benchmark-Aufruf (identischer Code lokal und remote) - 2026-11-02 14:40 CET
    @Override
    public long ping() {
        return System.nanoTime();
    }
    // AI-GENERATED-END

    // AI-GENERATED-START: JSON-RPC-Varianten - Marshalling/Unmarshalling mit JSON-P - 2026-11-02 14:10 CET
    @Override
    public synchronized String getStateJson(int playerId) throws GameRuleException {
        return JsonMapper.write(JsonMapper.toJson(getState(playerId)), true);
    }

    @Override
    public synchronized String executeJson(String commandJson) throws GameRuleException {
        JsonMapper.CommandRequest req = JsonMapper.parseCommand(commandJson);
        PlayerDto result;
        switch (req.cmd()) {
            case "buy" -> result = buy(req.playerId(), req.arg(0));
            case "sell" -> result = sell(req.playerId(), req.arg(0));
            case "sellbench" -> result = sellBench(req.playerId(), req.arg(0));
            case "tofield" -> result = toField(req.playerId(), req.arg(0), req.arg(1), req.arg(2));
            case "tobench" -> result = toBench(req.playerId(), req.arg(0));
            case "move" -> result = move(req.playerId(), req.arg(0), req.arg(1), req.arg(2));
            case "levelup" -> result = levelUp(req.playerId());
            case "reroll" -> result = reroll(req.playerId());
            case "ready" -> result = ready(req.playerId());
            default -> throw new GameRuleException("Unbekannter JSON-Befehl: \"" + req.cmd() + "\"");
        }
        return JsonMapper.write(JsonMapper.toJson(result), true);
    }
    // AI-GENERATED-END

    // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
    // ---------- interne Logik ----------

    private Player player(int id) throws GameRuleException {
        if (id < 0 || id > 1) throw new GameRuleException("Unbekannter Spieler: " + id);
        return players[id];
    }

    private Player activePlayer(int id) throws GameRuleException {
        Player p = player(id);
        if (!p.joined) throw new GameRuleException("Spieler ist nicht beigetreten");
        if (round == 0) throw new GameRuleException("Das Spiel hat noch nicht begonnen");
        if (gameOver) throw new GameRuleException("Das Spiel ist vorbei");
        if (p.ready) throw new GameRuleException("Du bist bereits bereit - warte auf den Gegner");
        if (id != turn) throw new GameRuleException("Du bist nicht dran — " + players[turn].name + " ist am Zug");
        return p;
    }

    /** 1-basierter Index -> Feld-Einheit. */
    private static Unit fieldUnit(Player p, int index) throws GameRuleException {
        int idx = index - 1;
        if (idx < 0 || idx >= p.board.size())
            throw new GameRuleException("Ungueltige Feld-Position: " + index);
        return p.board.get(idx);
    }

    /** 1-basierter Slot -> Bench-Einheit. */
    private static Unit benchUnit(Player p, int slot) throws GameRuleException {
        int idx = slot - 1;
        if (idx < 0 || idx >= p.bench.size())
            throw new GameRuleException("Ungueltige Bench-Position: " + slot);
        return p.bench.get(idx);
    }

    /** Darf auf row/col platziert werden? Gehoert die Zelle der eigenen Halbseite? */
    private static void checkOwnHalf(Player p, int row, int col) throws GameRuleException {
        int firstRow = firstRow(p);
        if (col < 0 || col >= BOARD_SIZE || row < firstRow || row >= firstRow + PLAYER_ROWS)
            throw new GameRuleException("Nur die eigene Bretthalfte ist belegbar (Zeilen " + firstRow
                    + "-" + (firstRow + PLAYER_ROWS - 1) + ")");
    }

    private static Unit occupant(Player p, int row, int col) {
        for (Unit u : p.board) {
            if (u.row == row && u.col == col) return u;
        }
        return null;
    }

    /** Erste Zeile der Bretthalfte eines Spielers. */
    private static int firstRow(Player p) {
        return p.id == 0 ? 0 : BOARD_SIZE - PLAYER_ROWS;
    }

    private void refillShop(Player p) {
        p.shop.clear();
        for (int i = 0; i < SHOP_SIZE; i++) p.shop.add(factory.randomUnit());
    }

    /**
     * Vereinigung (Sterne-System): 3 gleiche Einheiten (gleicher Name + gleiche Sternzahl,
     * Bench und Feld zusammengerechnet) verschmelzen zur naechsten Sternstufe –
     * Werte via Unit-Stern-Skala (2-Sterne 1.5x, 3-Sterne ueberproportional 4x).
     * Ueberlebende Einheit behaelt ihren Platz (Feld oder Bench).
     */
    private void combine(Player p) {
        boolean merged = true;
        while (merged) {
            merged = false;
            List<Unit> all = new ArrayList<>(p.board);
            all.addAll(p.bench);
            outer:
            for (int i = 0; i < all.size(); i++) {
                for (int j = i + 1; j < all.size(); j++) {
                    for (int k = j + 1; k < all.size(); k++) {
                        Unit a = all.get(i), b = all.get(j), c = all.get(k);
                        if (a.star >= 3 || a.star != b.star || b.star != c.star || !a.name.equals(b.name)
                                || !b.name.equals(c.name)) continue;
                        a.star++;
                        a.applyStar();
                        removeAnywhere(p, b);
                        removeAnywhere(p, c);
                        merged = true;
                        // Callbacks immer senden (Replay-Modus entfaellt in Praktikum 3)
                        for (GameListener l : listeners) {
                            try { l.onUnitCombined(p.id, a.name, a.star); }
                            catch (Exception e) {
                                System.err.println("Listener-Callback fehlgeschlagen: " + e.getMessage());
                            }
                        }
                        // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
                        break outer;
                    }
                }
            }
        }
    }

    private static void removeAnywhere(Player p, Unit u) {
        if (!p.board.remove(u)) p.bench.remove(u);
    }

    private void startRound() {
        // Daten-Updates unter Lock, Callbacks außerhalb (gleiche Strategie wie resolveCombat).
        int roundNum;
        int turnPlayer;
        synchronized (this) {
            round++;
            for (Player p : players) {
                p.gold += INCOME;
                p.ready = false;
                refillShop(p);
            }
            turn = round % 2; // Abwechselnd Spieler 0 und 1 beginnen
            roundNum = round;
            turnPlayer = turn;
        } // Lock wird hier freigegeben, VOR den Callbacks

        // Callbacks AUSSERHALB des Locks senden
        for (GameListener l : listeners) {
            try { l.onRoundStarted(roundNum); }
            catch (Exception e) {
                System.err.println("Listener-Callback fehlgeschlagen: " + e.getMessage());
            }
        }
        for (GameListener l : listeners) {
            try { l.onTurnChanged(turnPlayer); }
            catch (Exception e) {
                System.err.println("Listener-Callback fehlgeschlagen: " + e.getMessage());
            }
        }
    }

    private void resolveCombatInternal() {
        // Kampf-Simulation und Daten-Updates unter Lock, um Datenrennen zu vermeiden.
        // Callbacks werden AUSSERHALB des Locks gesendet, damit Clients getState() aufrufen
        // koennen, ohne vom Kampf-Thread blockiert zu werden (Deadlock-Vermeidung).
        List<CombatFrameDto> frames;
        List<String> log;
        CombatResultDto result;
        boolean isGameOver;
        String winner;

        synchronized (this) {
            frames = BoardCombat.run(players[0].board, players[1].board,
                    players[0].name, players[1].name);
            log = new ArrayList<>();
            for (CombatFrameDto f : frames) {
                log.add("--- Tick " + f.tick() + " ---");
                f.events().forEach(e -> log.add(e.text()));
            }

            int winnerId = -1;
            int alive0 = 0, alive1 = 0;
            if (!frames.isEmpty()) {
                for (UnitStateDto u : frames.get(frames.size() - 1).units()) {
                    if (!u.alive()) continue;
                    if (u.team() == 0) alive0++;
                    else alive1++;
                }
            }
            if (alive0 > 0 && alive1 == 0) winnerId = 0;
            else if (alive1 > 0 && alive0 == 0) winnerId = 1;

            int damage = 0;
            if (winnerId >= 0) {
                int survivors = winnerId == 0 ? alive0 : alive1;
                damage = 2 + survivors;
                players[1 - winnerId].hp -= damage;
            }

            result = new CombatResultDto(round, log, winnerId, damage);

            for (Player p : players) {
                if (p.hp <= 0) {
                    gameOver = true;
                    winnerName = players[1 - p.id].name;
                }
            }
            isGameOver = gameOver;
            winner = winnerName;
        } // Lock wird hier freigegeben, VOR den Callbacks

        // Callbacks AUSSERHALB des Locks senden — Clients koennen jetzt getState() aufrufen.
        for (GameListener l : listeners) {
            try { l.onCombatFrames(round, frames); }
            catch (Exception e) {
                System.err.println("Listener-Callback fehlgeschlagen: " + e.getMessage());
            }
        }

        for (GameListener l : listeners) {
            try { l.onCombatFinished(result); }
            catch (Exception e) {
                System.err.println("Listener-Callback fehlgeschlagen: " + e.getMessage());
            }
        }

        if (isGameOver) {
            for (GameListener l : listeners) {
                try { l.onGameOver(winner); }
                catch (Exception e) {
                    System.err.println("Listener-Callback fehlgeschlagen: " + e.getMessage());
                }
            }
        }
        if (!isGameOver) {
            // startRound() ist nicht synchronized und sendet Callbacks ebenfalls außerhalb des Locks
            startRound();
        }
    }
}
// AI-GENERATED-END
