# Demo-Skript – Praktikum 3 (Replikation & Konsistenz)

> Voraussetzung: ActiveMQ-Broker läuft (Scheduler-Support aktiv).
> Build & Tests siehe Abschnitt 0.

## 0. Vorbereitung

```bash
# Broker starten (einmalig)
apache-activemq-6.4.0/bin/activemq start
# Web-Konsole: http://localhost:81616 -> http://localhost:8161/admin/ (admin/admin)

# Bauen
CP="lib/javax.json-1.1.4.jar:apache-activemq-6.4.0/lib/activemq-client-6.4.0.jar:apache-activemq-6.4.0/lib/jakarta.jms-api-3.1.0.jar:apache-activemq-6.4.0/lib/slf4j-api-2.0.20.jar:apache-activemq-6.4.0/lib/hawtbuf-1.11.jar:apache-activemq-6.4.0/lib/jakarta.transaction-api-2.0.1.jar"
javac -cp "$CP" -d out src/*.java
```

**Kopflose Tests (optional, aber empfohlen vor der Demo):**

```bash
java -Dminitft.brokerUrl=tcp://localhost:61616 -Djava.awt.headless=true \
     -cp "out:$CP" TftSmokeTest    # 7 Prüfungen: Join, Merge, Start, Replikation, Kampf, Leave
java -Dminitft.brokerUrl=tcp://localhost:61616 -Djava.awt.headless=true \
     -cp "out:$CP" TftGapTest      # Phase A: Hold-back, Phase B: state-sync nach Timeout
```

## 1. Start der beiden Systeme (zwei Terminals, zwei Prozesse)

```bash
# Terminal 1 – Server + Client von Spieler 0
java -Dminitft.brokerUrl=tcp://localhost:61616 -cp "out:$CP" SwingJmsMain 0

# Terminal 2 – Server + Client von Spieler 1
java -Dminitft.brokerUrl=tcp://localhost:61616 -cp "out:$CP" SwingJmsMain 1
```

**Zu zeigen:**
* Beide Konsolen: `LocalServer server-X erstellt (Sitz-Präferenz: X)` –
  jeder Spieler hat **seinen eigenen Server**.
* Namensdialog → `join` als Request/Reply → `[JOIN] ... belegt Sitz 0/1`.
* **Nur server-0 startet das Spiel** (`maybeStart`), server-1 übernimmt den
  Zustand per Consit → beide GUIs zeigen Runde 1 mit identischem Shop.
* Statuszeile: `PRIMÄR (dein Server schreibt)` vs. `SEKUNDÄR (repliziert)`
  wechselt mit dem Zug.

## 2. Normaler Zug (Primär → Sekundär)

1. Spieler am Zug kauft/rerollt/zieht eine Einheit.
2. **Lokal sofort** sichtbar (read-your-writes, C-S ohne Delay).
3. Konsolen zeigen:
   * `[S-S server-X] SEND [server-X seq=n vc=[..] op=buy ...]`
   * `[REPL server-Y] APPLY [server-X seq=n ...]`
4. Die andere GUI aktualisiert sich per Callback → **identischer Stand**
   (inkl. RNG → die nächste Shop-Füllung ist auf beiden gleich).

## 3. Demo „Falsche Nachrichtenreihenfolge" (Kernforderung)

**Variante A – Hold-back-Queue (Lücke wird gefüllt):**

1. Spieler am Zug (z.B. server-1) klickt **„Nächsten Consit um 3 s verzögern"**.
2. Direkt danach **zwei** Befehle ausführen (z.B. Reroll, dann Kaufen).
   Der erste Consit (n) ist 3 s verzögert, der zweite (n+1) kommt zuerst an.
3. Konsolen von server-0 zeigen:
   * `HOLD GAP [server-1 seq=n+1 ...] (erwartet n, warte auf Vorgaenger)`
   * ~3 s später: `APPLY seq=n`, danach `APPLY seq=n+1` → **Endzustand korrekt**.
4. GUIs zeigen wieder identische Zustaende.

**Variante B – Lücken-Timeout → state-sync (Catch-up):**

1. „Verzögern"-Knopf klicken, dann **zwei** Befehle ausführen (Delay greift
   nur auf den ersten; für die Demo ggf. den Knopf vor Befehl 2 erneut klicken
   oder 12 s warten – der Test `TftGapTest` erzwingt 12 s).
2. Konsolen zeigen nach ~4 s:
   * `Luecke seit ... ms offen -> vollstaendigen Stand anfordern`
   * `[S-S server-1] SEND ... op=state-sync`
   * `[REPL server-0] APPLY ... op=state-sync`
3. GUI von server-0 meldet: `Zustand vom Peer-Server uebernommen (state-sync)`.

## 4. Join/Leave & Rematch

1. Ein Spieler schließt sein Fenster → `leave`:
   * beide GUIs: `Spieler X hat das Spiel verlassen`,
   * laufendes Spiel → `SPIEL VORBEI - Gewinner: ...` auf **beiden** Replikas.
2. Beide Prozesse neu starten → `join` → automatisches Rematch
   (`rematchAllowed` durch leave).
3. **Gleichzeitiger Join** (beide fast gleichzeitig Namen eingeben):
   * Konsolen zeigen `MERGE JOIN ...` auf beiden Servern – die Sitzzuweisungen
     werden zusammengeführt statt dass ein Consit den anderen verdrängt.

## 5. AktiveMQ-Konsole (optional)

`http://localhost:8161/admin/queues.jsp` zeigt live:
* `mini-tft/c2s/server-0`, `c2s/server-1` (C-S),
* `mini-tft/s2s/server-0`, `s2s/server-1` (S-S),
* `mini-tft/reply/<clientId>/<sessionId>` (Callbacks),
* eingestellte `AMQ_SCHEDULED_DELAY`-Nachrichten (Scheduled tab).

## 6. Aufräumen

```bash
apache-activemq-6.4.0/bin/activemq stop
```
