import java.io.Serializable;
import java.util.Arrays;

/**
 * Ein Client-Callback als Datenobjekt.
 *
 * Die GameListener-Callbacks (onTurnChanged, onCombatFrames, ...) werden beim
 * Primärserver erzeugt und als Liste von CallbackEventDto in den {@link ConsitDTO}
 * gelegt. Der Sekundaerverserver wendet den Zustand an und spielt die Events
 * anschliessend an SEINEN Client ab - dadurch sehen beide Clients die gleiche
 * Ereignisfolge, auch wenn die Netzverzoegerung die Server trennt.
 *
 * @param action  Callback-Name, z.B. "onTurnChanged"
 * @param playerId betroffene Spieler-ID (-1 wenn nicht zutreffend)
 * @param args    ganzzahlige Argumente (z.B. Runde, Zug)
 * @param payload Freitext-/JSON-Payload (z.B. Kampf-Frames, Gewinnername)
 */
public record CallbackEventDto(String action, int playerId, int[] args, String payload)
        implements Serializable {

    public CallbackEventDto {
        args = args != null ? args.clone() : new int[0];
    }

    @Override
    public int[] args() {
        return args.clone();
    }

    /** Liefert Argument i (laeuft ins IndexOutOfBounds, wenn nicht vorhanden). */
    public int arg(int i) {
        return args[i];
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CallbackEventDto that)) return false;
        return playerId == that.playerId
                && action.equals(that.action)
                && Arrays.equals(args, that.args)
                && java.util.Objects.equals(payload, that.payload);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(action, playerId, Arrays.hashCode(args), payload);
    }

    @Override
    public String toString() {
        return action + "(" + playerId + ", " + Arrays.toString(args) + ")";
    }
}
