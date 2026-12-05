/**
 * Zentrale JMS-Konfiguration fuer die ActiveMQ-basierte Kommunikation.
 *
 * Einstellungen als System-Property (-D...) oder Env-Variable:
 *
 *   minitft.brokerUrl   JMS-Broker-URL.  Standard: tcp://10.8.3.3:61616
 *                        Env-Alternative: MINITFT_BROKER_URL
 *
 * Queue-Namen (Praktikum 3 - jeder Server hat eigene Queues):
 *   mini-tft/c2s/<serverId>   Client -> lokaler Server (C-S-Contract)
 *   mini-tft/reply/<clientId>/<sessionId>  Server -> Client (Callbacks)
 *   mini-tft/s2s/<serverId>   Server -> Server (S-S-Contract, mit Delay)
 *
 * ActiveMQ Web-Console: http://localhost:8161/admin/
 *   Standard-Login: admin / admin
 */
public final class JmsConfig {

    // AI-GENERATED-START: Broker-IP analog zu SwingMain.DEFAULT_SERVER_HOST (VPN) - 2026-11-16 CET
    /** IP-Adresse des Rechners, auf dem der ActiveMQ-Broker laeuft (wie im SwingMain-Client). */
    public static final String DEFAULT_SERVER_HOST = "10.8.3.3";

    /** Broker-URL (Default: ActiveMQ auf dem Server-Rechner, Port 61616). */
    public static final String DEFAULT_BROKER_URL = "tcp://" + DEFAULT_SERVER_HOST + ":61616";
    // AI-GENERATED-END

    /** Reply-Queue-Prefix fuer einzelne Clients (jeder Client bekommt eine eigene Reply-Queue). */
    public static final String REPLY_QUEUE_PREFIX = "mini-tft/reply/";

    // AI-GENERATED-START: S-S-Queues und Delay-Parameter (Praktikum 3) - 2026-12-05 CET
    /**
     * Maximale Netz-Verzoegerung fuer Server-Server-Nachrichten (WAN-Simulation
     * ueber AMQ_SCHEDULED_DELAY). 0..2000 ms zufaellig pro Nachricht - dadurch
     * kann eine spaetere Seq vor einer frueheren ankommen (falsche Reihenfolge),
     * was der ReplicationManager ueber Hold-back-Queue + Vektoruhr behandelt.
     */
    public static final long SS_DELAY_MAX_MS = 2000L;

    /**
     * Wie lange eine Luecke in der Seq-Folge hinausgehalten werden darf, bevor
     * der eigene Server den vollstaendigen Spielstand anfordert (requestState).
     */
    public static final long SS_GAP_TIMEOUT_MS = 4000L;
    // AI-GENERATED-END

    private JmsConfig() {}

    /**
     * Liest die Broker-URL aus System-Property oder Env-Variable.
     */
    public static String brokerUrl() {
        String url = System.getProperty("minitft.brokerUrl");
        if (url == null || url.isBlank()) url = System.getenv("MINITFT_BROKER_URL");
        return (url == null || url.isBlank()) ? DEFAULT_BROKER_URL : url.trim();
    }

    /**
     * Queue fuer Client -> lokaler Server (C-S-Contract), z.B. "server-0".
     */
    public static String c2sQueue(String serverId) {
        return "mini-tft/c2s/" + serverId;
    }

    /**
     * Queue fuer Server -> Server (S-S-Contract), z.B. "server-1".
     * Jeder Server liest auf SEINER Queue, die der Peer dorthin sendet.
     */
    public static String s2sQueue(String serverId) {
        return "mini-tft/s2s/" + serverId;
    }

    /**
     * Bildet den Namen der Reply-Queue fuer einen Client
     * (session-eigene Queue, damit alte Callbacks nicht neu zugestellt werden).
     */
    public static String replyQueue(String clientId, String sessionId) {
        return (sessionId == null || sessionId.isBlank())
                ? REPLY_QUEUE_PREFIX + clientId
                : REPLY_QUEUE_PREFIX + clientId + "/" + sessionId;
    }
}
