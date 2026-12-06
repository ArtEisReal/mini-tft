# Liefergegenstände – Abhakliste Praktikum 3

Stand: `task-3` (Dezember 2026). Bezug: van Steen & Tanenbaum,
*Distributed Systems*, ed. 4, Kap. 7; Consit-Definition S. 411.

## Überblick

| # | Liefergegenstand | Status | Nachweis |
|---|---|---|---|
| 1 | Einordnung der Lösung nach Kap. 7 (Konsistenzmodelle + Replikationsverfahren) inkl. Klassen-, Sequenz- und Prozessdiagramm | **erledigt** | `Einordnung_Chap7.md`, `Klassendiagramm.md`, `Sequenzdiagramm.md`, `Prozessdiagramm_Spielzug.md` |
| 2 | Klassendiagramm der Serverklassen: C-S-Contract auf der einen, S-S-Contract mit `ConsitDTO` auf der anderen Seite | **erledigt** | `Klassendiagramm.md` |
| 3 | System-Sequenzdiagramm für Start sowie An- und Abmelden | **erledigt** | `SystemSequenzdiagramm.md` |
| 4 | Prozessdiagramm für einen Spielzug inkl. falscher Nachrichtenreihenfolge | **erledigt** | `Prozessdiagramm_Spielzug.md` |
| 5 | Spielen/Demo: Messageübermittlung, Serverzustände, Vergleich mit dem Prozessdiagramm | **erledigt** (Demo-Skript + Tests) | `DemoAblauf.md`, `TftSmokeTest`, `TftGapTest` |

Zusätzlich: `README.md` (Build/Run), `TftSmokeTest.java`, `TftGapTest.java`.

## 1. Einordnung nach van Steen, Kap. 7

### Unterstützte Konsistenzmodelle

| Ebene | Modell | Mechanismus im Code |
|---|---|---|
| S-S Reihenfolge | **Causal delivery** (kausale Ordnung) | `ReplicationManager`: Vektoruhr-Vergleich + Seq-Lückenregel + Hold-back-Queue |
| S-S Konflikte | **Convergent consistency** (konvergente Konfliktlösung) | deterministischer lexikographischer Vektoruhr-Tie-Break; Join-Merge in Runde 0 |
| S-S Rollen | **Primary-based replication** (wanderndes Primär) | der Server des Spielers am Zug führt das Kommando aus und baut den Consit (`LocalServer.publishConsit`) |
| S-S Aktualisierung | **State-based replication** | `ConsitDTO` trägt den vollständigen `ReplicaStateDto` (inkl. RNG, Shops, Sitze) |
| S-S Reparatur | **Eventual consistency** | Lücken-Timeout (4 s) → `requestState` → `state-sync` |
| C-S | **Session consistency**: Read-your-writes, Monotonic reads | Client spricht nur seinen lokalen Server; Befehle und `getState` laufen über dieselbe `c2s`-Queue; veraltete Consits werden verworfen |
| Consistency Unit | **Consit** (S. 411) | ein `ConsitDTO` = kompletter Spielstand; alles-oder-nichts, weil der RNG-Zustand alle Spieler koppelt |

**Bewusste Abgrenzung:** keine Linearizability/Strict Consistency, keine
globale Total-Order (Sequential Consistency). Zwischen zwei Clients kann ein
Update bis zur S-S-Verzögerung (0..2 s, Demo bis 12 s) unsichtbar sein.

### Klassenstruktur

- C-S: `GameService` ← `JmsGameServiceStub` (Stub) / `JmsGameSkeleton`
  (Skeleton) / `GameEngine` (Anwendung).
- S-S: `ServerServerService` ← `SsStub` (sendend) / `SsSkeleton` (empfangend)
  / `LocalServer` (Handler).
- Replikation: `ReplicationManager`, `VectorClock`, `ConsitDTO`,
  `ReplicaStateDto`, `CallbackEventDto`, `SsMessage`.
- Details: `Klassendiagramm.md`.

### Sequenz- und Prozessdiagramme

- Systemstart/Join/Leave: `SystemSequenzdiagramm.md`.
- C-S-Request/Reply und S-S-Update im Detail: `Sequenzdiagramm.md`.
- Ein Spielzug mit Delay, Hold-back und state-sync:
  `Prozessdiagramm_Spielzug.md`.

## 2. Klassendiagramm (C-S / S-S)

`Klassendiagramm.md` enthält ein Mermaid-Klassendiagramm mit:

- **C-S-Seite:** `GameService`, `JmsGameServiceStub`, `JmsGameSkeleton`,
  `GameEngine`, `LocalServer`.
- **S-S-Seite:** `ServerServerService`, `SsStub`, `SsSkeleton`,
  `ReplicationManager`, `ConsitDTO`, `ReplicaStateDto`, `CallbackEventDto`,
  `SsMessage`, `VectorClock`.

Die Kommunikationsschicht ist von der Anwendung getrennt: Stub und Skeleton
implementieren dieselben Interfaces wie die Anwendung und sind austauschbar
(JMS heute, RMI als Alt-Adapter).

## 3. System-Sequenzdiagramm (Start, Join, Leave)

`SystemSequenzdiagramm.md` zeigt:

1. **Start:** beide Prozesse starten je einen `LocalServer`; Queues
   `c2s/<id>` und `s2s/<id>` werden angelegt.
2. **Join:** Request/Reply mit Sitzvergabe; Consit `op=join` an den Peer;
   nur `server-0` startet das Spiel (`maybeStart`), damit beide Replikas
   denselben RNG-Stand haben.
3. **Leave:** Consit `op=leave`; laufendes Spiel endet auf beiden Replikas
   mit demselben Gewinner; `rematchAllowed` ermöglicht ein neues Spiel.

## 4. Prozessdiagramm (ein Spielzug)

`Prozessdiagramm_Spielzug.md` zeigt den vollständigen Pfad:

1. Client sendet Befehl an seinen lokalen Server (kein Delay).
2. Client liest per `getState` seinen eigenen Schreibstand
   (**Read-your-writes**).
3. Server baut `ConsitDTO` (Vollzustand + Events + Vektoruhr/Seq) und sendet
   ihn mit zufälligem `AMQ_SCHEDULED_DELAY` (0..2 s).
4. Empfänger erkennt ggf. eine Seq-Lücke und hält die Nachricht zurück
   (**Hold-back-Queue**); nach 4 s Lücke fordert er den Stand an
   (**state-sync**).
5. Kausal neue Consits werden angewendet, veraltete/duplikate verworfen,
   konkurrente deterministisch aufgelöst; Events gehen an den eigenen Client.
6. Beide Replikas haben denselben Zustand (inkl. RNG → gleicher nächster Shop).

## 5. Demo und Verifikation

`DemoAblauf.md` beschreibt die Vorstellung mit zwei Prozessen, inkl.:

- normaler Zug (Primär → Sekundär),
- verzögerter Consit → falsche Reihenfolge → Hold-back,
- Lücken-Timeout → state-sync,
- Join/Leave/Rematch,
- ActiveMQ-Konsole (`c2s`, `s2s`, Reply-Queues, Scheduled Messages).

Automatisierte, kopflose Nachweise (Broker muss laufen):

```bash
java -Dminitft.brokerUrl=tcp://localhost:61616 -Djava.awt.headless=true \
     -cp "out:$CP" TftSmokeTest
# 11 Prüfungen: Join/Sitze, Start, identischer Zustand, Replikation,
# Ready/Kampf/Rundenwechsel, Leave/Gewinner

java -Dminitft.brokerUrl=tcp://localhost:61616 -Djava.awt.headless=true \
     -cp "out:$CP" TftGapTest
# Phase A: 3-s-Delay -> HOLD GAP -> kausale Anwendung
# Phase B: 12-s-Delay -> state-sync nach Timeout -> verspätete Nachricht verworfen
```

Beide Tests wurden auf dem Stand dieses Dokuments erfolgreich ausgeführt.

## Offene Punkte / ehrliche Grenzen

- **Broker ist Single Point of Failure** (nicht Teil von Kap. 7, eher Kap. 8).
- **Keine globale Total-Order** paralleler Schreibungen; nur deterministische
  Konvergenz.
- **Nur zwei Replikas** (`VectorClock.SIZE = 2`, feste Server-IDs).
- Die GUI zeigt den Gegner-Shop nicht (Spielregel), die Replikation überträgt
  ihn aber vollständig.
- Die Demo-Verzögerung ist ein Debug-/Demo-Eingriff (`SsStub.setDelayOverride`);
  im Normalbetrieb 0..2 s zufällig.
