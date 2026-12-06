# System-Sequenzdiagramm – Start, Join und Leave

> Zeigt die Interaktionen **von außen** (Spieler ↔ System) für den Start des
> Spiels, den Beitritt beider Spieler und das Verlassen. Jeder Spieler startet
> seinen eigenen `LocalServer` + Client im selben Prozess; der Broker (ActiveMQ)
> vermittelt.

## 1. Systemstart (ein Prozess je Spieler)

```mermaid
sequenceDiagram
    autonumber
    actor P0 as Spieler 0
    participant S0 as LocalServer "server-0"<br/>(mit GameEngine)
    actor P1 as Spieler 1
    participant S1 as LocalServer "server-1"<br/>(mit GameEngine)
    participant BM as ActiveMQ-Broker

    Note over P0,BM: Prozess 0 (java SwingJmsMain 0)
    P0->>S0: new LocalServer("server-0") + start()
    S0->>BM: Consumer c2s/server-0 + s2s/server-0<br/>Producer s2s/server-1
    BM-->>S0: verbunden (C-S + S-S Queue aktiv)

    Note over P0,BM: Prozess 1 (java SwingJmsMain 1)
    P1->>S1: new LocalServer("server-1") + start()
    S1->>BM: Consumer c2s/server-1 + s2s/server-1<br/>Producer s2s/server-0
    BM-->>S1: verbunden

    Note over S0,S1: Beide Engines sind LEER (round=0, keine Spieler beigetreten)
```

## 2. Join (Beitritt) beider Spieler – inkl. Spielstart

```mermaid
sequenceDiagram
    autonumber
    actor P0 as Spieler 0
    participant C0 as Client 0<br/>(JmsClient/Stub)
    participant S0 as server-0<br/>(LocalServer + Engine)
    participant S1 as server-1<br/>(LocalServer + Engine)
    participant P1 as Spieler 1 + Client 1

    rect rgb(235, 245, 255)
    Note over P0,S0: Join Spieler 0 (Request/Reply)
    P0->>C0: Name eingeben ("Alice")
    C0->>S0: join(clientId, name)  [c2s/server-0, JMSReplyTo]
    S0->>S0: seatPreference=0 -> Sitz 0,<br/>onPlayerJoined(0,"Alice")
    S0-->>C0: joinReply (seat=0)
    S0->>S1: Consit op="join" vc=[1,0] seq=1<br/>(state: p0Joined=true)
    S1->>S1: ReplicationManager.apply()<br/>APPLY -> p0Joined=true
    S1->>P1: onPlayerJoined(0,"Alice")  [Callback]
    Note over S0,S1: server-0 hat jetzt mySeat=0,<br/>aber noch kein Gegner -> kein Start
    end

    rect rgb(255, 245, 235)
    Note over P1,S1: Join Spieler 1 (Request/Reply)
    P1->>C1: Name eingeben ("Bob")
    C1->>S1: join(clientId, name)  [c2s/server-1, JMSReplyTo]
    S1->>S1: seatPreference=1 -> Sitz 1,<br/>onPlayerJoined(1,"Bob")
    S1-->>C1: joinReply (seat=1)
    S1->>S0: Consit op="join" vc=[1,1] seq=1<br/>(state: p1Joined=true)
    S0->>S0: ReplicationManager.apply()<br/>APPLY -> p1Joined=true
    S0->>P0: onPlayerJoined(1,"Bob")  [Callback]
    end

    rect rgb(235, 255, 235)
    Note over S0,S1: Automatischer Spielstart (nur server-0!)
    S0->>S0: maybeStart(): mySeat==0 && canStart()<br/>-> engine.start() -> Runde 1
    S0->>C0: onRoundStarted(1), onTurnChanged(1)
    S0->>S1: Consit op="start" vc=[2,1]<br/>(state: round=1, turn=1, RNG-Stand)
    S1->>S1: APPLY -> round=1, RNG-Stand identisch
    S1->>C1: onRoundStarted(1), onTurnChanged(1)
    Note over S0,S1: Den Start-Consit schreibt server-0 (PRIMÄR).<br/>Danach folgt die Primärrolle dem Zug:<br/>Turn 1 -> Spieler 1 -> server-1 ist PRIMÄR.
    end
```

**Warum nur server-0 startet:** Beide Engines erzeugen den Shop-RNG unabhängig.
Würden beide gleichzeitig starten, hätten sie unterschiedliche
`rngState`-Verläufe und die Replikate würden nie konvergieren. Die Regel
`mySeat == 0 && engine.canStart()` macht den Start eindeutig; server-1
übernimmt den gestarteten Zustand per Consit.

## 3. Leave (Verlassen) – inkl. Spielende

```mermaid
sequenceDiagram
    autonumber
    actor P0 as Spieler 0
    participant S0 as server-0
    participant S1 as server-1
    actor P1 as Spieler 1 + Client 1

    Note over P0,S0: Spieler 0 schließt sein Fenster (windowClosing)
    P0->>S0: leave(0)  [asynchron, c2s/server-0]
    S0->>S0: Engine.leave(0): Sitz frei,<br/>laufendes Spiel -> gameOver<br/>(Gewinner: Spieler 1), rematchAllowed=true
    S0-->>P0: onPlayerLeft(0) + onGameOver("Bob")
    S0->>S1: Consit op="leave" vc=[3,1]<br/>(state: p0Joined=false, gameOver=true)
    S1->>S1: APPLY -> Sitz 0 frei, gameOver
    S1->>P1: onPlayerLeft(0) + onGameOver("Bob")

    Note over P1,S1: Rematch: beide treten erneut an
    P1->>S1: leave(1)  [Fenster schließen/neu starten]
    S1->>S1: Engine.leave(1), rematchAllowed=true
    S1->>S0: Consit op="leave"
    S0->>S0: APPLY
    Note over S0,S1: Danach join, join -> maybeStart()<br/>startet das REMATCH (round>0 erlaubt,<br/>weil rematchAllowed durch leave gesetzt)
```

## 4. Zusammenfassung der C-S- und S-S-Operationen

| Phase | C-S (Client ↔ LocalServer) | S-S (Server ↔ Server) |
|---|---|---|
| Start | `new LocalServer(id)` + `connect()` (kein C-S-Verkehr) | Queue-Verbindungen aufbauen |
| Join | `join(clientId, name)` – Request/Reply mit Sitzplatz | `update(Consit op="join")` |
| Spielstart | – (serverseitig via `maybeStart`) | `update(Consit op="start")` |
| Zug | Befehl (`buy`, `ready`, …) asynchron + Callbacks | `update(Consit op=<Befehl>)` |
| Leave | `leave(playerId)` asynchron | `update(Consit op="leave")` |
| Lücke | – | `requestState` → `update(Consit op="state-sync")` |
