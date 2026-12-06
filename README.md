# Mini-TFT – AI-VSP Praktikum 3 (WS 2026/27)

Server-Replikation mit lokalen Servern, Vektoruhren und Consistency Units
(Consit) nach van Steen & Tanenbaum, *Distributed Systems*, Kap. 7.

> Aufgabe: Jeder Client startet einen **eigenen lokalen Server**. Die Server
> replizieren Spielzustände über ActiveMQ/JMS mit **variabler Verzögerung**
> (WAN-Simulation). Die Rolle des Primärservers folgt dem Spieler am Zug.

## Schnellstart

Voraussetzungen: JDK 17+ (getestet mit JDK 25) und der mitgelieferte
ActiveMQ-Broker.

```bash
# 1) Broker starten
apache-activemq-6.4.0/bin/activemq start
# Web-Konsole: http://localhost:8161/admin/ (admin/admin)

# 2) Bauen
CP="lib/javax.json-1.1.4.jar:apache-activemq-6.4.0/lib/activemq-client-6.4.0.jar:apache-activemq-6.4.0/lib/jakarta.jms-api-3.1.0.jar:apache-activemq-6.4.0/lib/slf4j-api-2.0.20.jar:apache-activemq-6.4.0/lib/hawtbuf-1.11.jar:apache-activemq-6.4.0/lib/jakarta.transaction-api-2.0.1.jar"
javac -cp "$CP" -d out src/*.java

# 3) Zwei Prozesse (je Spieler ein lokaler Server + GUI)
java -Dminitft.brokerUrl=tcp://localhost:61616 -cp "out:$CP" SwingJmsMain 0
java -Dminitft.brokerUrl=tcp://localhost:61616 -cp "out:$CP" SwingJmsMain 1
```

Ohne `-Dminitft.brokerUrl` wird `tcp://10.8.3.3:61616` verwendet
(VPN-/Labor-Rechner, siehe `JmsConfig`).

### Kopflose Tests (ohne GUI, Broker muss laufen)

```bash
java -Dminitft.brokerUrl=tcp://localhost:61616 -Djava.awt.headless=true \
     -cp "out:$CP" TftSmokeTest     # 11 Prüfungen: Join, Start, Replikation, Kampf, Leave

java -Dminitft.brokerUrl=tcp://localhost:61616 -Djava.awt.headless=true \
     -cp "out:$CP" TftGapTest       # Hold-back-Queue und state-sync-Catch-up
```

## Liefergegenstände (Praktikum 3)

| # | Liefergegenstand | Datei / Nachweis |
|---|---|---|
| 1 | Einordnung nach van Steen Kap. 7 (Konsistenzmodelle, Replikationsverfahren, Klassen-/Sequenz-/Prozessdiagramm) | `docs/Einordnung_Chap7.md`, `docs/Klassendiagramm.md`, `docs/Sequenzdiagramm.md` |
| 2 | Klassendiagramm der Serverklassen mit C-S-Contract und S-S-Contract inkl. `ConsitDTO` | `docs/Klassendiagramm.md` |
| 3 | System-Sequenzdiagramm für Start, Join (Anmelden) und Leave (Abmelden) | `docs/SystemSequenzdiagramm.md` |
| 4 | Prozessdiagramm für einen Spielzug inkl. falscher Nachrichtenreihenfolge | `docs/Prozessdiagramm_Spielzug.md` |
| 5 | Demo-Skript: Messageübermittlung, Serverzustände, Vergleich mit dem Prozessdiagramm | `docs/DemoAblauf.md` |
| – | Kompakte Übersicht/Abhakliste aller Punkte | `docs/Liefergegenstaende.md` |

## Architektur in einem Bild

```
Client A ── GameService ──> JmsGameServiceStub ── c2s/server-0 ──> LocalServer server-0
                                                                       │  ├─ GameEngine
                                                                       │  ├─ ReplicationManager (Vektoruhr, Hold-back)
                                                                       │  └─ SsStub / SsSkeleton
                                                                       │        │ s2s (Delay 0..2 s)
                                                                       │        ▼
Client B ── GameService ──> JmsGameServiceStub ── c2s/server-1 ──> LocalServer server-1
                                                                       ├─ GameEngine
                                                                       ├─ ReplicationManager
                                                                       └─ SsStub / SsSkeleton
```

- **C-S-Contract:** `GameService` (Stub `JmsGameServiceStub`, Skeleton
  `JmsGameSkeleton`, Anwendung `GameEngine`).
- **S-S-Contract:** `ServerServerService` (Stub `SsStub`, Skeleton
  `SsSkeleton`, Handler `LocalServer`) mit `ConsitDTO` als Consistency Unit.
- **Konsistenz:** kausale Zustellung + konvergente Konfliktlösung,
  primärbasiert mit wanderndem Primär (Spieler am Zug), Client-seitig
  Read-your-writes/Monotonic-reads.

## Dokumentation

- `docs/Liefergegenstaende.md` – Abhakliste mit Status und Codebezug
- `docs/Einordnung_Chap7.md` – ausführliche Einordnung der Konsistenzmodelle
- `docs/DemoAblauf.md` – Schritt-für-Schritt-Demo für die Vorstellung
- `docs/Archiv_Praktikum2_Sequenzdiagramm.md` – alte RMI-/P2-Diagramme
  (nur historisch, nicht mehr Teil der aktuellen Lösung)
