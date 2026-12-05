# Einordnung nach van Steen, Distributed Systems, Kap. 7 (Consistency & Replication)

> Bezug: van Steen & Tanenbaum, *Distributed Systems*, ed. 4, Kap. 7
> (Konsistenz & Replikation); Consit-Definition S. 411.
> Umsetzung: Mini-TFT auf `task-3` (Praktikum 3 der AI-VSP).

## 1. Ausgangslage: Warum überhaupt Konsistenz?

Mini-TFT hat **zwei Replikas** des Spieles – jeder Spieler betreibt seinen
eigenen `LocalServer` mit eigener `GameEngine`. Beide Engine-Instanzen müssen
nach jedem Zug **identische Zustände** haben, sonst sehen die Spieler
unterschiedliche Spiele (z.B. unterschiedliche HP, Shop, RNG-Stand).

Ohne Replikations-Protokoll gelten aus Kap. 7 die Probleme direkt:

| Problem (Kap. 7.1) | Bei Mini-TFT ohne Protokoll |
|---|---|
| Inconsistent copies | Spieler A kauft, Spieler B sieht den Kauf nie |
| Unreliable copies | Server-Server-Nachricht geht verloren → Divergenz |
| Falsche Reihenfolge (delayed updates) | Consit `n+1` kommt vor `n` an → alter Zustand überschreibt neuen |

## 2. Consistency Unit (van Steen ed. 4, S. 411)

> *„A consistency unit (also called consistency group) is a set of objects
> that must be accessed atomically."*

**Unsere Consistency Unit ist das gesamte Spiel** (`ReplicaStateDto`):

* Der `ConsitDTO` transportiert **einen kompletten Spielstand** inkl.
  beider Spieler (auch Shops), RNG-Zustand der `UnitFactory`, Sitz-Markierungen
  (`joined`) und der nächstfreie Unit-ID.
* Es gibt **eine** Unit pro Zustandsübergang – nicht etwa Unit-Objekte einzeln.
  Begründung: Der RNG-Zustand koppelt alle Spieler aneinander; ein Teil-Update
  (nur Gold von Spieler A) würde den RNG-Stand der anderen Replika veralten
  lassen. Alles oder nichts.
* **State-basiert** (Kap. 7.4.2): Es wird der Zustand *nach* dem Kommando
  übertragen, nicht das Kommando selbst. Der Empfänger muss nichts
  deterministisch nachrechnen und kann bei Reihenfolge-Fehlern einen
  kausal älteren Consit einfach **verwerfen** statt zurückzudrehen
  (Rewind/Compensation aus Praktikum 2 entfällt damit ersatzlos).

## 3. Klassifikation der verwendeten Modelle

### 3.1 Server↔Server: kausale Konsistenz mit deterministischer Konfliktlösung

* **Kausal Delivery** (Kap. 7.1.2): Die `ReplicationManager` stellt über
  Hold-back-Queue + Vektoruhr sicher, dass Consits in kausaler Reihenfolge
  angewendet werden. Die Seq-Folge je Herkunft wird lückenlos überwacht
  (`seq > erwartet` → zurückhalten).
* **Vektoruhren** (Kap. 4.3 / 7.1): `VectorClock` mit Größe 2
  (`[server-0, server-1]`) vergleicht kausale Relationen
  (`BEFORE/AFTER/CONCURRENT`).
* **Konflikte** (CONCURRENT): deterministischer lexikographischer Tie-Break
  bzw. beim Beitritt Zeilen-Merge der Sitze – **beide Replikas entscheiden
  identisch**, daraus folgt **konvergente Konsistenz** (Kap. 7.1.2,
  *convergent consistency*), auch als Basis für Eventual Consistency.
* **Primär-Rolle folgt dem Spielzug** (Kap. 7.4.1, *primary-based
  replication*): Der Server des Spielers, der am Zug ist, schreibt
  (`PRIMÄR`/`SEKUNDÄR`-Anzeige in der GUI). Es gibt keinen festen
  Koordinator – die Rolle wechselt rundenweise (*moving primary*). Der
  Sekundaerversor schreibt nie, er wendet nur an.

→ **Einordnung: primärbasierte Replikation mit kausaler Konsistenz und
konvergenter Konfliktlösung** – schwächer als Sequential Consistency
(keine globale Total-Order paralleler Schreibungen), stärker als reine
Eventual Consistency (kausale Ordnung ist garantiert, Lücken werden
nicht endlos toleriert).

### 3.2 Client↔Server: Session-Konsistenz (client-centric, Kap. 7.2)

* Jeder Client spricht **nur seinen lokalen Server** (Queue
  `mini-tft/c2s/<serverId>`), nie den fremden.
* **Read-your-writes** (Kap. 7.2.2): Jedes Kommando wird auf dem lokalen
  Server ausgeführt; `getState` (Request/Reply) liefert immer den eigenen
  Schreibstand. Übertragene Consits des Peers werden erst *nach* der lokalen
  Anwendung sichtbar.
* **Monotonic reads** (Kap. 7.2.2): `ReplicationManager` verwirft veraltete
  Consits (`DROP STALE`) – der Client sieht nie einen älteren Stand als
  zuvor.
* **Writes-follow-reads**: Der Client liest via `getState` und schreibt sein
  nächstes Kommando auf denselben Server; die Vektoruhr des lokalen
  `ReplicationManager` ordnet beides kausal.

→ **Einordnung: session-basierte Konsistenz (read-your-writes + monotonic
reads) auf C-S, kausale + konvergente Konsistenz auf S-S.**

### 3.3 Was NICHT garantiert wird (ehrliche Abgrenzung)

* **Linearizability / Strict Consistency** (Kap. 7.1.1): nein – zwischen
  zwei Clients kann es bis zu `SS_DELAY_MAX_MS` (2 s) dauern, bis ein Zug
  beim anderen sichtbar wird.
* **Sequential Consistency** (Kap. 7.1.1): keine globale Total-Order –
  zwei *parallele* Schreibungen werden nur deterministisch, nicht
  „program-order-korrekt" geordnet.
* **Fehlerfälle**: Der Broker ist ein Single Point of Failure; bei
  Ausfall des Peer-Servers holt sich die eigene Replika per
  `requestState` den Stand nach (Fault-Tolerance-Thema aus Kap. 8,
  hier nur als Lücken-Catch-up umgesetzt).

## 4. Zusammenfassung als Tabelle

| Ebene | Modell (Kap. 7) | Mechanismus in Code | Garantierte Eigenschaft |
|---|---|---|---|
| S-S Reihenfolge | Causal delivery | `ReplicationManager` Hold-back + Seq-Lücken-Regel | kausale Ordnung |
| S-S Konflikte | Convergent consistency | Vektoruhr-Vergleich, lexikographischer Tie-Break, Join-Merge | beide Replikas konvergieren |
| S-S Rollen | Primary-based replication | Primär = Spieler am Zug (`maybeStart`, `publishConsit`) | ein Schreiber pro Runde |
| S-S Aktualisierung | State-based replication (7.4.2) | `ConsitDTO` + `ReplicaStateDto` vollständig | kein Zurückdrehen nötig |
| Catch-up | Eventual consistency + requestState | Lücken-Timeout → `OP_STATE_SYNC` | Reparatur nach Verzögerung/Ausfall |
| C-S | Session consistency (7.2) | eigene Queue je Client, lokale Engine | read-your-writes, monotonic reads |
| Consistency Unit | Consistency unit (S. 411) | ein `ConsitDTO` = kompletter Spielstand | atomare Übertragung aller Abhängigkeiten (RNG!) |
