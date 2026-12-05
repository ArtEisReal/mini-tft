import java.util.Arrays;

/**
 * Vektoruhr fuer die Server-Server-Kommunikation (S-S-Contract).
 *
 * Die Uhr hat die Struktur: [Server_0, Server_1]
 *   - Index 0: Server, der hinter "server-0" steht (Vektoruhr-Index = Spieler/Server-ID 0)
 *   - Index 1: Server, der hinter "server-1" steht
 *
 * Jeder Server inkrementiert EINEN Eintrag: seinen eigenen. Beim Empfang eines
 * Consit wird elementweise das Maximum gebildet (merge). Damit laesst sich
 * feststellen, ob eine eingehende Nachricht
 *   - kausal VOR dem eigenen Stand liegt (veraltet -> verwerfen),
 *   - kausal NACH dem eigenen Stand liegt (neu -> anwenden),
 *   - oder konkurrent ist (parallele Schreibzugriffe - im Primary-Copy-Modell
 *     der Fall "beide Server glauben, Primär zu sein").
 *
 * Die C-S-Vektoruhr aus Praktikum 2 (Client-Uhren, Gap-/Duplikat-Regeln,
 * Rewind/Replay) entfaellt: Der Client spricht nur noch mit seinem lokalen
 * Server, dort gibt es keine Netzwerkverzoegerung mehr.
 */
public class VectorClock {

    /** Anzahl der Teilnehmer: die beiden Server. */
    public static final int SIZE = 2;

    /** Index des Server "server-0" in der Vektoruhr. */
    public static final int SERVER_0_INDEX = 0;

    /** Index des Server "server-1" in der Vektoruhr. */
    public static final int SERVER_1_INDEX = 1;

    /** Die Uhr-Werte: [Server_0, Server_1]. */
    private final int[] ticks;

    /** Erstellt eine neue Vektoruhr mit allen Werten auf 0. */
    public VectorClock() {
        this.ticks = new int[SIZE];
    }

    /** Erstellt eine Vektoruhr aus einem Array (Laenge SIZE). */
    public VectorClock(int[] ticks) {
        if (ticks == null || ticks.length != SIZE) {
            throw new IllegalArgumentException("VectorClock muss genau " + SIZE + " Elemente haben");
        }
        this.ticks = ticks.clone();
    }

    /** Liefert den Tick-Wert an der gegebenen Position. */
    public int get(int index) {
        if (index < 0 || index >= SIZE) {
            throw new IndexOutOfBoundsException("Index " + index + " ist ungueltig (0.." + (SIZE - 1) + ")");
        }
        return ticks[index];
    }

    /** Setzt den Tick-Wert an der gegebenen Position (nur fuer den eigenen Eintrag sinnvoll). */
    public void set(int index, int value) {
        if (index < 0 || index >= SIZE) {
            throw new IndexOutOfBoundsException("Index " + index + " ist ungueltig");
        }
        ticks[index] = value;
    }

    /** Inkrementiert den Tick an der gegebenen Position um 1 (beim Senden eines Consit). */
    public void increment(int index) {
        if (index < 0 || index >= SIZE) {
            throw new IndexOutOfBoundsException("Index " + index + " ist ungueltig");
        }
        if (ticks[index] < Integer.MAX_VALUE) {
            ticks[index]++;
        }
    }

    /**
     * Elementweise Maximum dieser und einer anderen Vektoruhr (Verschmelzen
     * zweier Uhren beim Empfang einer Nachricht).
     */
    public VectorClock merge(VectorClock other) {
        if (other == null) return this.clone();
        int[] merged = new int[SIZE];
        for (int i = 0; i < SIZE; i++) {
            merged[i] = Math.max(this.ticks[i], other.ticks[i]);
        }
        return new VectorClock(merged);
    }

    /**
     * Vergleicht diese Vektoruhr mit einer anderen und bestimmt die kausale Beziehung.
     *
     * @return CausalRelation: BEFORE (veraltet), AFTER (neu), CONCURRENT oder EQUAL
     */
    public CausalRelation compare(VectorClock other) {
        if (other == null) return CausalRelation.AFTER;

        boolean atLeastOneLess = false;
        boolean atLeastOneGreater = false;

        for (int i = 0; i < SIZE; i++) {
            if (this.ticks[i] < other.ticks[i]) {
                atLeastOneLess = true;
            }
            if (this.ticks[i] > other.ticks[i]) {
                atLeastOneGreater = true;
            }
        }

        if (!atLeastOneLess && !atLeastOneGreater) {
            return CausalRelation.EQUAL;
        } else if (atLeastOneLess && !atLeastOneGreater) {
            return CausalRelation.BEFORE;
        } else if (!atLeastOneLess && atLeastOneGreater) {
            return CausalRelation.AFTER;
        } else {
            return CausalRelation.CONCURRENT;
        }
    }

    /** Prueft, ob diese Uhr streng vor der anderen liegt. */
    public boolean happensBefore(VectorClock other) {
        return compare(other) == CausalRelation.BEFORE;
    }

    /** Prueft, ob diese Uhr streng nach der anderen liegt. */
    public boolean happensAfter(VectorClock other) {
        return compare(other) == CausalRelation.AFTER;
    }

    /** Prueft, ob diese Uhr konkurrent (unvergleichbar) zur anderen ist. */
    public boolean isConcurrentWith(VectorClock other) {
        return compare(other) == CausalRelation.CONCURRENT;
    }

    /** Tiefe Kopie dieser Vektoruhr. */
    public VectorClock clone() {
        return new VectorClock(ticks);
    }

    /** Serialisiert die Vektoruhr als JSON-Array-String, z.B. "[1,0]". */
    public String toJson() {
        return Arrays.toString(ticks).replace(" ", "");
    }

    /** Deserialisiert eine Vektoruhr aus einem JSON-Array-String wie "[1,0]". */
    public static VectorClock fromJson(String json) {
        if (json == null || json.isBlank()) {
            return new VectorClock();
        }
        String inner = json.trim();
        if (inner.startsWith("[")) inner = inner.substring(1);
        if (inner.endsWith("]")) inner = inner.substring(0, inner.length() - 1);

        String[] parts = inner.split(",");
        if (parts.length != SIZE) {
            throw new IllegalArgumentException("VectorClock JSON muss " + SIZE + " Elemente haben: " + json);
        }
        int[] ticks = new int[SIZE];
        for (int i = 0; i < SIZE; i++) {
            ticks[i] = Integer.parseInt(parts[i].trim());
        }
        return new VectorClock(ticks);
    }

    @Override
    public String toString() {
        return toJson();
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (obj == null || getClass() != obj.getClass()) return false;
        VectorClock other = (VectorClock) obj;
        return Arrays.equals(ticks, other.ticks);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(ticks);
    }

    /** Kausale Beziehung zwischen zwei Vektoruhren. */
    public enum CausalRelation {
        /** Diese Uhr liegt streng vor der anderen (veraltet). */
        BEFORE,
        /** Diese Uhr liegt streng nach der anderen (neu). */
        AFTER,
        /** Die Uhren sind konkurrent (unvergleichbar). */
        CONCURRENT,
        /** Die Uhren sind identisch. */
        EQUAL
    }
}
