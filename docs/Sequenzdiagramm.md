# Sequenzdiagramme – C-S- und S-S-Contract (Praktikum 3)

> Ergänzt `SystemSequenzdiagramm.md` (Start/Join/Leave) und
> `Prozessdiagramm_Spielzug.md` (ein vollständiger Spielzug).
> Die alten RMI-/Praktikum-2-Diagramme liegen unverändert in
> `Archiv_Praktikum2_Sequenzdiagramm.md`.

## 1. Client → lokaler Server: `join` (Request/Reply)

`join` und `getState` sind die einzigen synchronen C-S-Aufrufe. Alle
Spielbefehle sind asynchron und werden über Callbacks/erneutes `getState`
sichtbar.

```mermaid
sequenceDiagram
    autonumber
    actor P as Spieler
    participant ST as JmsGameServiceStub<br/>(GameService)
    participant C as JmsClient
    participant Q as c2s/server-X
    participant LS as LocalServer
    participant SK as JmsGameSkeleton<br/>(GameService)
    participant E as GameEngine

    P->>ST: join(clientId, "Alice")
    ST->>C: join(clientId, "Alice")
    C->>Q: COMMAND join<br/>JMSReplyTo=TempQueue, CorrelationID=k
    Q->>LS: handleJoin(msg)
    LS->>SK: join(clientId, "Alice")
    SK->>E: join(clientId, "Alice")
    E->>E: Sitz wählen, joined=true,<br/>onPlayerJoined feuern
    E-->>SK: seat (0/1)
    SK-->>LS: seat
    LS->>C: joinReply(seat) auf TempQueue (CorrelationID=k)
    LS->>LS: publishConsit("join", events)
    LS-->>Q: S-S-Update an Peer (separate Queue)
    C-->>ST: seat
    ST-->>P: seat
```

**Konsistenz:** Der Client spricht nur seinen lokalen Server an
(`c2s/<serverId>`). Damit gilt **Read-your-writes** für alle folgenden
`getState`-Aufrufe; der Join wird als Consit an den Peer repliziert.

## 2. Server → Server: Zustandsupdate mit Verzögerung (S-S-Contract)

```mermaid
sequenceDiagram
    autonumber
    participant E as GameEngine<br/>(Primär)
    participant LS as LocalServer<br/>(Primär)
    participant R as ReplicationManager
    participant SS as SsStub
    participant Q as s2s/peer<br/>(AMQ_SCHEDULED_DELAY)
    participant SK as SsSkeleton<br/>(Sekundär)
    participant R2 as ReplicationManager
    participant LS2 as LocalServer<br/>(Sekundär)
    participant E2 as GameEngine
    participant C2 as Client des Peers

    E->>LS: Kommando abgeschlossen<br/>(z.B. buy)
    LS->>R: localClock.increment(eigenerIndex)
    LS->>LS: ConsitDTO bauen:<br/>vc, seq, op, Vollzustand, Events
    LS->>SS: update(consit)
    SS->>Q: SsMessage.update<br/>AMQ_SCHEDULED_DELAY=0..2000 ms
    Q-->>SK: kann vor/nach einer<br/>früheren Seq eintreffen
    SK->>R2: apply(consit)
    alt Seq-Lücke
        R2-->>R2: HOLD GAP (Hold-back-Queue)
        Note over R2: Lücke > 4 s → requestState
    else kausal neuer Stand
        R2->>E2: applyState(Vollzustand)
        R2->>R2: localClock := max(local, consit.vc)
        R2->>C2: deliverEvents(events)
    else veraltet / Duplikat
        R2-->>R2: DROP STALE / DUP
    end
```

**Konsistenz:** State-based Replication (Consit = kompletter Spielstand),
kausale Reihenfolge über Vektoruhr + Seq, konvergente Konfliktlösung.
Die Zustellung kann durch die Verzögerung invertiert werden; die
Hold-back-Queue stellt die kausale Reihenfolge wieder her.

## 3. S-S-Catch-up: `requestState` → `state-sync`

```mermaid
sequenceDiagram
    autonumber
    participant R as ReplicationManager<br/>(Lücke erkannt)
    participant LS as LocalServer
    participant SS as SsStub
    participant SK as SsSkeleton<br/>(Peer)
    participant PLS as LocalServer<br/>(Peer)

    R->>LS: oldestGapAgeMs() ≥ 4000 ms
    LS->>SS: requestState(serverId)
    SS->>SK: SsMessage.requestState
    SK->>PLS: requestState(requesterId)
    PLS->>PLS: ConsitDTO(op="state-sync",<br/>Vollzustand, vc inkrementiert)
    PLS->>SS: update(consit)
    SS->>SK: SsMessage.update
    SK->>R: apply(consit)
    alt state-sync ist kausal neuer
        R->>LS: applyState + onStateRefresh
        Note over LS: Client lädt neu
    else concurrent (Peer sieht eigene Schreibung noch nicht)
        R->>LS: onStateSyncStale()
        LS->>SS: später erneut requestState
    end
```

**Konsistenz:** Eventual Consistency als Reparaturmechanismus. Der
`state-sync` umgeht bewusst die Seq-Lückenregel, wird aber nur angewendet,
wenn er kausal **nach** dem eigenen Stand liegt; sonst würde er eigene
Schreibungen zurückdrehen.

## 4. Zuordnung der Diagramme zu den Liefergegenständen

| Diagramm | Liefergegenstand | Datei |
|---|---|---|
| Systemstart + Join + Leave | 3 | `SystemSequenzdiagramm.md` |
| Ein Spielzug inkl. Delay/Hold-back/state-sync | 4 | `Prozessdiagramm_Spielzug.md` |
| C-S- und S-S-Contract im Detail | 1/2 | diese Datei |
| Klassenstruktur | 2 | `Klassendiagramm.md` |
