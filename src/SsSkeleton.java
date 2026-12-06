import jakarta.jms.*;

/**
 * Skeleton des Server-Server-Contracts (S-S) auf der empfangenden Seite.
 *
 * Liest die Queue des EIGENEN Servers ({@code mini-tft/s2s/<serverId>}),
 * deserialisiert die {@link SsMessage} und ruft den {@link ServerServerService}-
 * Handler auf (die LocalServer-Instanz) - analog zum C-S-Skeleton
 * (JmsGameSkeleton), nur zwischen Servern.
 *
 * Der Consumer laeuft in EIGENER JMS-Session/Thread, damit die S-S-Verarbeitung
 * nie auf dem C-S-Consumer-Thread blockiert (und umgekehrt): ein synchroner
 * Kampf auf dem C-S-Thread darf den Empfang von Replikations-Nachrichten nicht
 * lahmlegen.
 */
public final class SsSkeleton implements ServerServerService {

    private final String serverId;
    private final ServerServerService handler;

    private Connection connection;
    private Session session;
    private MessageConsumer consumer;

    public SsSkeleton(String serverId, ServerServerService handler) {
        this.serverId = serverId;
        this.handler = handler;
    }

    /** Verbindet zum Broker und beginnt, die eigene S-S-Queue zu lesen. */
    public void connect() throws JMSException {
        String brokerUrl = JmsConfig.brokerUrl();
        ConnectionFactory factory = new org.apache.activemq.ActiveMQConnectionFactory(brokerUrl);
        connection = factory.createConnection();
        session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
        consumer = session.createConsumer(session.createQueue(JmsConfig.s2sQueue(serverId)));

        consumer.setMessageListener(msg -> {
            if (msg instanceof TextMessage txtMsg) {
                try {
                    SsMessage ssMsg = JsonMapper.toSsMessage(txtMsg.getText());
                    dispatch(ssMsg);
                } catch (Exception e) {
                    System.err.println("Fehler beim Verarbeiten der S-S-Nachricht: " + e.getMessage());
                    e.printStackTrace();
                }
            }
        });

        connection.start();
        System.out.println("SsSkeleton " + serverId + " liest " + JmsConfig.s2sQueue(serverId));
    }

    /**
     * Skeleton-Seite des Contracts: leitet einen deserialisierten Consit an
     * den Anwendungs-Handler weiter (LocalServer). Dadurch implementieren
     * Stub und Skeleton dasselbe Interface wie die Anwendung.
     */
    @Override
    public void update(ConsitDTO consit) {
        handler.update(consit);
    }

    @Override
    public void requestState(String requesterServerId) {
        handler.requestState(requesterServerId);
    }

    private void dispatch(SsMessage msg) {
        switch (msg.kind()) {
            case SsMessage.KIND_UPDATE -> {
                if (msg.consit() != null) update(msg.consit());
            }
            case SsMessage.KIND_REQUEST_STATE -> requestState(msg.fromServerId());
            default -> System.err.println("Unbekannte S-S-Nachricht: " + msg.kind());
        }
    }

    public void close() {
        try {
            if (connection != null) connection.close();
        } catch (JMSException e) {
            System.err.println("Fehler beim Schliessen des SsSkeleton: " + e.getMessage());
        }
    }
}
