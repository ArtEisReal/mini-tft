# Klassendiagramm – C-S-Contract und S-S-Contract (mit ConsitDTO)

> Stand: Praktikum 3 (`task-3`). Die Stub-/Skeleton-Klassen sind von den
> Anwendungsklassen getrennt und implementieren dieselben Interfaces wie die
> Anwendung (C-S: `GameService`, S-S: `ServerServerService`).

```mermaid
classDiagram
    direction BT

    %% ================= C-S-Contract =================
    class GameService {
        <<interface>>
        +join(clientId, name) int
        +leave(playerId) void
        +getState(playerId) GameStateDto
        +buy(playerId, slot) PlayerDto
        +ready(playerId) PlayerDto
        +reroll(playerId) PlayerDto
        +...
    }

    class JmsGameServiceStub {
        -JmsClient client
        +join(clientId, name) int
        +leave(playerId) void
        +getState(playerId) GameStateDto
        +buy(...)
        ...
    }

    class JmsGameSkeleton {
        -GameEngine engine
        +dispatch(action, playerId, args) PlayerDto
        +join(clientId, name) int
        +leave(playerId) void
        +getState(playerId) GameStateDto
    }

    class GameEngine {
        -Player~2~ players
        -boolean joined~2~
        -int seatPreference
        -boolean rematchAllowed
        -boolean combatAsync
        +join(clientId, name) int
        +leave(playerId) void
        +canStart() boolean
        +start() boolean
        +exportState() ReplicaStateDto
        +applyState(ReplicaStateDto)
        +setCombatAsync(boolean)
    }

    class LocalServer {
        -String serverId
        -GameEngine engine
        -JmsGameSkeleton skeleton
        -ReplicationManager replication
        -SsStub ssStub
        -SsSkeleton ssSkeleton
        -String clientReplyQueue
        -int mySeat
        +start() void
        +update(ConsitDTO)          «ServerServerService»
        +requestState(String)       «ServerServerService»
        +applyState(ReplicaStateDto) «ConsitApplier»
        +deliverEvents(List~CallbackEventDto~)
        -handleJoin(...)
        -handleLeave(...)
        -handleCommand(...)
        -publishConsit(op, events)
        -maybeStart()
    }

    GameService <|.. JmsGameServiceStub : clientseitiger Stub
    GameService <|.. JmsGameSkeleton : serverseitiges Skeleton
    GameService <|.. GameEngine : Anwendung
    GameService <|.. RmiGameService : RMI-Adapter (Alt)
    JmsGameServiceStub --> JmsClient : C-S-Queue mini-tft/c2s/serverId
    JmsGameSkeleton --> GameEngine : delegiert
    LocalServer *-- GameEngine : eine Engine je lokalem Server
    LocalServer *-- JmsGameSkeleton

    %% ================= S-S-Contract =================
    class ServerServerService {
        <<interface>>
        +update(ConsitDTO) void
        +requestState(requesterServerId) void
    }

    class SsStub {
        -String myServerId
        -String peerServerId
        -AtomicLong forcedDelayMs
        +connect()
        +update(ConsitDTO)
        +requestState(String)
        +setDelayOverride(long)
    }

    class SsSkeleton {
        -String serverId
        -ServerServerService handler
        +connect()
        -dispatch(SsMessage)
    }

    class ReplicationManager {
        -VectorClock localClock
        -Map~String,Integer~ appliedSeq
        -Map~String,TreeMap~ pending
        -Map~String,Long~ gapSince
        +apply(ConsitDTO) Outcome
        +oldestGapAgeMs() long
        -decide(ConsitDTO) Outcome
        -mergeJoinState(ConsitDTO) ReplicaStateDto
        -drainPending()
    }

    class ReplicationManager_ConsitApplier {
        <<interface ConsitApplier>>
        +applyState(ReplicaStateDto)
        +exportState() ReplicaStateDto
        +deliverEvents(List~CallbackEventDto~)
        +localRound() int
        +onStateSyncApplied()
        +onStateSyncStale()
    }

    ServerServerService <|.. SsStub : sendende Seite
    ServerServerService <|.. SsSkeleton : empfangende Seite
    ServerServerService <|.. LocalServer : Anwendungs-Handler
    SsStub --> SsMessage : mini-tft/s2s/peerId
    SsSkeleton --> LocalServer : delegiert update/requestState
    LocalServer *-- SsStub
    LocalServer *-- SsSkeleton
    ReplicationManager_ConsitApplier <|.. LocalServer
    LocalServer *-- ReplicationManager
    ReplicationManager ..> ReplicationManager_ConsitApplier : Rueckkanal

    %% ================= DTOs =================
    class ConsitDTO {
        <<record, Consistency Unit>>
        +String originServerId
        +int originIndex
        +VectorClock vc
        +int seq
        +String op
        +ReplicaStateDto state
        +List~CallbackEventDto~ events
        +OP_STATE_SYNC$ String
        +describe() String
    }

    class ReplicaStateDto {
        <<record, Zustandsnutzlast>>
        +int round
        +int turn
        +boolean gameOver
        +String winnerName
        +boolean p0Joined
        +boolean p1Joined
        +PlayerDto p0
        +PlayerDto p1
        +long rngState
        +int nextUnitId
    }

    class CallbackEventDto {
        <<record, Client-Callback>>
        +String action
        +int playerId
        +int[] args
        +String payload
    }

    class SsMessage {
        <<record, S-S-Transport>>
        +String KIND_UPDATE$
        +String KIND_REQUEST_STATE$
        +String kind
        +String fromServerId
        +ConsitDTO consit
        +update(id, consit)$
        +requestState(id)$
    }

    class VectorClock {
        <<SIZE = 2>>
        -int~2~ ticks
        +increment(index)
        +compare(other) CausalRelation
        +clone() VectorClock
        +toJson() String
    }

    ConsitDTO *-- ReplicaStateDto : state
    ConsitDTO *-- CallbackEventDto : events
    ConsitDTO o-- VectorClock : vc
    SsMessage o-- ConsitDTO : consit
    SsStub ..> ConsitDTO : sendet
    SsSkeleton ..> ConsitDTO : empfaengt
    LocalServer ..> ConsitDTO : baut / wendet an
    GameEngine ..> ReplicaStateDto : exportState / applyState
```

## Hinweise zur Abgrenzung

| Schicht | Klassen | Aufgabe |
|---|---|---|
| **C-S-Contract** | `GameService`, `JmsGameServiceStub` (Stub), `JmsGameSkeleton` (Skeleton), `LocalServer` (Transport-Abwicklung) | GUI → lokaler Server: join, leave, getState (Request/Reply), Spielbefehle (asynchron) |
| **Anwendung** | `GameEngine`, `Player`, `Unit`, `UnitFactory` | Spiellogik, kennt weder JMS noch Vektoruhren |
| **S-S-Contract** | `ServerServerService`, `SsStub` (Stub), `SsSkeleton` (Skeleton), `ConsitDTO`/`ReplicaStateDto`/`CallbackEventDto`/`SsMessage` | Server ↔ Server: `update(consit)`, `requestState` |
| **Replikations-Logik** | `ReplicationManager`, `VectorClock` | Reihenfolge, Lücken, Vektoruhr, Merge, Tie-Break |

**Trennungsprinzip:** Stub und Skeleton implementieren *dasselbe Interface*
wie die Anwendung (`GameService` bzw. `ServerServerService`) – die
Kommunikationsschicht ist damit austauschbar (JMS oder RMI) und die
Spiellogik bleibt technologieunabhängig.
