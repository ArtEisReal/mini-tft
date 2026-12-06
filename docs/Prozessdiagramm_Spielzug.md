# Prozessdiagramm – Ein Spielzug (Kauf/Reroll/…) mit Konsistenz-Annotierungen

> Zeigt den vollständigen Pfad **eines Kommandos** vom Client durch die
> Replikation bis zum identischen Zustand auf beiden Replikas – inkl. der
> Behandlung falscher Nachrichtenreihenfolge (variabler S-S-Delay).

## 1. Ablauf eines Zuges

```mermaid
sequenceDiagram
    autonumber
    actor P as Spieler am Zug
    participant C as Client<br/>(Stub/JmsClient)
    participant L as LocalServer "server-0"<br/>PRIMÄR (schreibt)
    participant E as GameEngine
    participant R as ReplicationManager<br/>(Vektoruhr + Hold-back)
    participant Q as S-S-Queue<br/>mit zufälligem Delay 0..2s
    participant R2 as ReplicationManager<br/>von server-1
    participant L2 as LocalServer "server-1"<br/>SEKUNDÄR
    participant C2 as Client von Spieler 1

    rect rgb(235, 245, 255)
    Note over P,L: Phase 1 – Kommando (C-S, ohne Delay)
    P->>C: z.B. "Kaufen Slot 1"
    C->>L: buy(0, 1) auf mini-tft/c2s/server-0<br/>(asynchron, fire & forget)
    L->>E: skeleton.dispatch("buy", 0, [1])
    E->>E: aktiver Spieler? Zug-Reihenfolge?<br/>Gold abziehen, Unit auf die Bench
    E-->>L: PlayerDto (Rueckgabe)
    Note over L: WICHTIG: combatAsync=false –<br/>EIN Kommando = EIN abgeschlossener<br/>Zustandsuebergang (Kampf synchron)
    end

    rect rgb(255, 245, 235)
    Note over L,C: Phase 2 – eigener Schreibstand (Request/Reply)
    C->>L: getState(playerId) nach dem Befehl
    L-->>C: getStateReply (neuer Stand)
    Note over L,C: Lesart Konsistenz: READ-YOUR-WRITES –<br/>der Befehl liegt in derselben c2s-Queue<br/>vor dem getState, daher sieht der Client<br/>garantiert seinen eigenen Schreibstand.
    end

    rect rgb(235, 255, 235)
    Note over L,Q: Phase 3 – Consit bauen (S-S-Contract)
    L->>R: localClock.increment(0)  // eigener Tick
    Note over L: ConsitDTO = Consistency Unit:<br/>vc=[2,1], seq=2, op="buy",<br/>state=Vollzustand (RNG! beider Spieler),<br/>events=[gesammelte Callbacks]
    L->>Q: update(Consit) an mini-tft/s2s/server-1<br/>AMQ_SCHEDULED_DELAY = 0..2000 ms (zufaellig)
    end

    rect rgb(255, 235, 245)
    Note over Q,R2: Phase 4 – Netz mit VERZOEGERUNG (falsche Reihenfolge moeglich!)
    Q-->>R2: kausal fruehere Seq n+1 kann VOR n eintreffen
    R2->>R2: decide(): Seq-Luecke erkannt<br/>HOLD GAP -> Hold-back-Queue
    Note over R2: Luecke offen > 4 s? -><br/>requestState -> state-sync (Catch-up)
    end

    rect rgb(235, 245, 255)
    Note over R2,C2: Phase 5 – Anwenden und ausliefern
    R2->>R2: Vektoruhr-Vergleich:<br/>AFTER? -> APPLY / EQUAL/BEFORE? -> DROP STALE<br/>CONCURRENT? -> deterministischer Tie-Break / Join-Merge
    R2->>L2: applyState(Vollzustand)
    L2->>L2: engine.applyState() (ohne eigene Callbacks)
    R2->>L2: deliverEvents(events)
    L2->>C2: Callback an Client 1 via reply-Queue
    Note over L2,C2: Client 1 sieht den Kauf –<br/>Zustaende beider Replikas IDENTISCH<br/>(inkl. rngState -> naechster Shop identisch)
    end
```

## 2. Entscheidungsbaum in der `ReplicationManager.decide()` (Phase 4/5)

```mermaid
flowchart TD
    A[Consit empfangen<br/>von Peer] --> B{Seq bereits<br/>angewendet?}
    B -- ja --> B1[DUP verwerfen]
    B -- nein --> C{Vektoruhr:<br/>BEFORE oder EQUAL?}
    C -- ja --> C1[STALE verwerfen<br/>+ Seq-Fortschritt merken]
    C -- nein --> D{op = state-sync?}
    D -- ja, AFTER --> E[APPLY: Vollzustand uebernehmen<br/>+ onStateRefresh an Client]
    D -- ja, CONCURRENT --> F[verwerfen<br/>+ requestState spaeter erneut]
    D -- nein --> G{Seq = erwartet + 1?}
    G -- nein: zu gross --> H[HELD in Hold-back-Queue<br/>Gap-Timer starten]
    H -->|fehlende Seq kommt an<br/>oder Timeout -> state-sync| A
    G -- ja, Seq passt --> I{Vektoruhr}
    I -- AFTER --> E2[APPLY: state + Events]
    I -- CONCURRENT<br/>beide in Runde 0 --> J[MERGE JOIN:<br/>Sitzplaetze zusammenfuehren]
    I -- CONCURRENT<br/>sonst --> K{lexikographischer<br/>Tie-Break}
    K -- eingend groesser --> E2
    K -- eigener Stand groesser --> L[CONFLICT verwerfen<br/>deterministisch]
```

## 3. Konsistenz-Annotierungen je Phase

| Phase | Mechanismus | Konsistenz-Eigenschaft (Kap. 7) |
|---|---|---|
| 1 C-S | eigene Queue `c2s/<serverId>`, keine Delay-Simulation | Session-Konsistenz: Befehl geht immer an den lokalen (primären) Server |
| 2 getState | Request/Reply auf `c2s/<serverId>` (Befehl liegt davor in derselben Queue) | **Read-your-writes**: der Client liest den Effekt seines eigenen Kommandos vom lokalen Server |
| 3 Consit | Vektoruhr-Inkrement + seq + **Vollzustand** | **Consistency Unit** (S. 411): alles-oder-nichts inkl. RNG; State-basierter Update |
| 4 Netz | `AMQ_SCHEDULED_DELAY` 0..2000 ms pro Nachricht | Modelliert WAN-Verzögerung → kann **kausale Reihenfolge invertieren** |
| 5 Reihenfolge | Seq-Lücken-Erkennung + Hold-back-Queue | **Causal delivery**: nie anwenden, bevor der Vorgänger da ist |
| 5 Konflikt | Vektoruhr-Vergleich + lexikographischer Tie-Break | **Convergent consistency**: beide Replikas entscheiden identisch → konvergieren |
| 5 Catch-up | Lücken-Timeout (4 s) → `requestState` → `state-sync` | **Eventual consistency**: Lücken werden aktiv repariert, nicht endlos toleriert |
| C-S Lesart | `getState` (Request/Reply) | **Monotonic reads**: veraltete Consits werden verworfen, kein Zurückfallen |

## 4. Spezialfälle

* **Gleichzeitiger Join (CONCURRENT, Runde 0):** Zeilen-Merge der Sitze
  (`MERGE JOIN`) – beide Joins bleiben sichtbar, statt dass ein Consit den
  anderen verdrängt.
* **Kampf:** In JMS-Betrieb synchron (`setCombatAsync(false)`), damit das
  `ready`-Kommando den Kampf **und** den Rundenwechsel vollständig im
  Consit enthält – sonst ginge beim Primärwechsel der Zustand des laufenden
  Kampfes verloren.
* **Primärwechsel:** Die Primärrolle folgt dem Zug (Runde r: Spieler
  `r % 2`); der Schreibende baut den Consit, der andere wendet nur an
  (`PRIMÄR`/`SEKUNDÄR` in der Statuszeile).
* **Leave im laufenden Spiel:** Der `leave`-Consit enthält
  `gameOver=true` → beide Replikas zeigen denselben Gewinner.
