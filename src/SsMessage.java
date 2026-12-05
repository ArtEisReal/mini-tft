/**
 * Nachrichten-Wrapper fuer den S-S-Contract (Server <-> Server ueber JMS).
 *
 * Analog zu {@link JmsMessage} (C-S), aber ohne Spieler-Bezug: Es gibt nur zwei
 * Nachrichtentypen. Der eigentliche Inhalt steckt immer im {@link ConsitDTO}.
 *
 * Der Datentyp ist im Gegensatz zu JmsMessage ein reines Record - die
 * Serialisierung uebernimmt {@link JsonMapper#toJson(SsMessage)} /
 * {@link JsonMapper#toSsMessage(String)}.
 *
 * @param kind         "update" (Zustandsupdate) oder "requestState" (Stand anfordern)
 * @param fromServerId absendender Server
 * @param consit       der Consit bei "update", null bei "requestState"
 */
public record SsMessage(String kind, String fromServerId, ConsitDTO consit) {

    public static final String KIND_UPDATE = "update";
    public static final String KIND_REQUEST_STATE = "requestState";

    public static SsMessage update(String fromServerId, ConsitDTO consit) {
        return new SsMessage(KIND_UPDATE, fromServerId, consit);
    }

    public static SsMessage requestState(String fromServerId) {
        return new SsMessage(KIND_REQUEST_STATE, fromServerId, null);
    }
}
