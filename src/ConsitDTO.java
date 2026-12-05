import java.io.Serializable;
import java.util.List;

/**
 * Consistency Unit (Consit) fuer den Server-Server-Contract.
 *
 * Definition (van Steen, Distributed Systems ed. 4, S. 411): die Einheit, die
 * zwischen Replikas ausgetauscht wird, um einen Zustandsupdate zu transportieren.
 *
 * Unser Consit ist STATE-BASIERT: Er traegt den kompletten Spielstand NACH dem
 * ausgefuehrten Kommando (siehe {@link ReplicaStateDto}), nicht das Kommando selbst.
 * Dadurch braucht der Sekundaerversor keine deterministische Neu-Ausfuehrung und
 * die "falsche Nachrichtenreihenfolge" laesst sich ueber die Vektoruhr loesen:
 * ein kausal AELTERER Consit wird verworfen statt einen Zustand zurueckzudrehen.
 *
 * @param originServerId Server, der den Consit erzeugt hat ("server-0"/"server-1")
 * @param originIndex    Vektoruhr-Index dieses Servers (0 bzw. 1)
 * @param vc             Vektoruhr des Zustands NACH dem Update
 * @param seq            Fortlaufnummer je Herkunftsserver (= vc.get(originIndex)),
 *                       ermoeglicht Luecken-Erkennung ohne Vektoruhrvergleich
 * @param op             ausloesendes Kommando ("buy", "ready", "join", "leave", "start", ...)
 *                       oder "state-sync" fuer eine Zustandsuebertragung auf Nachfrage
 * @param state          vollstaendiger Spielstand nach dem Update
 * @param events         Client-Callbacks, die der empfangende Server an seinen Client spielt
 */
public record ConsitDTO(
        String originServerId,
        int originIndex,
        VectorClock vc,
        int seq,
        String op,
        ReplicaStateDto state,
        List<CallbackEventDto> events
) implements Serializable {

    /** Op-Wert fuer eine Zustandsuebertragung auf Anfrage (Catch-up nach einer Luecke). */
    public static final String OP_STATE_SYNC = "state-sync";

    public ConsitDTO {
        events = events != null ? List.copyOf(events) : List.of();
    }

    /** Kurzbeschreibung fuer Logs und Demo-Anzeige. */
    public String describe() {
        return "[" + originServerId + " seq=" + seq + " vc=" + vc + " op=" + op
                + " round=" + state.round() + " turn=" + state.turn() + "]";
    }
}
