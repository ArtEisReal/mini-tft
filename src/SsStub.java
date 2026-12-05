import jakarta.jms.*;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Stub des Server-Server-Contracts (S-S) auf der sendenden Seite.
 *
 * Uebersetzt {@link ServerServerService}-Aufrufe in JMS-Nachrichten auf der
 * Queue des PEER-Servers ({@code mini-tft/s2s/<peerServerId>}) - analog zum
 * C-S-Stub (JmsGameServiceStub), nur zwischen Servern.
 *
 * WAN-Simulation: Jede Nachricht bekommt eine zufaellige Verzoegerung ueber
 * den ActiveMQ-Scheduler ({@code AMQ_SCHEDULED_DELAY}, 0..SS_DELAY_MAX_MS ms).
 * Dadurch kann eine spaetere Seq vor einer frueheren ankommen - genau der
 * Fall "falsche Nachrichtenreihenfolge", den die ReplicationManager behandelt.
 * Fuer die Demo kann die Verzoegerung per {@link #setDelayOverride(long)}
 * erzwungen werden (z.B. 3000 ms auf den NAECHSTEN Consit).
 */
public final class SsStub implements ServerServerService {

    private final String myServerId;
    private final String peerServerId;

    private Connection connection;
    private Session session;
    private MessageProducer producer;

    /** Einmaliger Demo-Eingriff: Verzoegerung fuer die naechste Nachricht (-1 = aus). */
    private final AtomicLong forcedDelayMs = new AtomicLong(-1);

    public SsStub(String myServerId, String peerServerId) {
        this.myServerId = myServerId;
        this.peerServerId = peerServerId;
    }

    /** Verbindet zum Broker und richtet den Producer auf die Peer-Queue. */
    public void connect() throws JMSException {
        String brokerUrl = JmsConfig.brokerUrl();
        ConnectionFactory factory = new org.apache.activemq.ActiveMQConnectionFactory(brokerUrl);
        connection = factory.createConnection();
        session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
        producer = session.createProducer(session.createQueue(JmsConfig.s2sQueue(peerServerId)));
        System.out.println("SsStub " + myServerId + " sendet nach " + JmsConfig.s2sQueue(peerServerId));
    }

    /** Erzwingt eine Verzoegerung fuer die naechste Nachricht (Demo der Reihenfolge-Inversion). */
    public void setDelayOverride(long delayMs) {
        forcedDelayMs.set(delayMs);
        System.out.println("[S-S] Naechste Nachricht wird um " + delayMs + " ms verzögert.");
    }

    @Override
    public void update(ConsitDTO consit) {
        send(SsMessage.update(myServerId, consit));
    }

    @Override
    public void requestState(String requesterServerId) {
        send(SsMessage.requestState(requesterServerId));
    }

    private void send(SsMessage message) {
        if (producer == null) {
            System.err.println("SsStub nicht verbunden - Nachricht nicht gesendet: " + message.kind());
            return;
        }
        long delay = nextDelay();
        try {
            TextMessage textMessage = session.createTextMessage(JsonMapper.toJsonString(message));
            textMessage.setStringProperty("kind", message.kind());
            textMessage.setStringProperty("fromServerId", message.fromServerId());
            textMessage.setStringProperty("action", message.kind());
            if (message.consit() != null) {
                textMessage.setStringProperty("vc", message.consit().vc().toJson());
                textMessage.setIntProperty("seq", message.consit().seq());
                textMessage.setStringProperty("op", message.consit().op());
            }
            textMessage.setJMSCorrelationID(UUID.randomUUID().toString());
            if (delay > 0) {
                // ActiveMQ-Scheduler: Zustellung erst nach delayMs.
                textMessage.setLongProperty("AMQ_SCHEDULED_DELAY", delay);
            }
            synchronized (session) {
                producer.send(textMessage);
            }
            if (message.consit() != null) {
                System.out.println("  [S-S " + myServerId + "] SEND " + message.consit().describe()
                        + (delay > 0 ? " (Delay " + delay + " ms)" : ""));
            } else {
                System.out.println("  [S-S " + myServerId + "] SEND requestState an "
                        + message.fromServerId() + (delay > 0 ? " (Delay " + delay + " ms)" : ""));
            }
        } catch (JMSException e) {
            System.err.println("S-S-Sendefehler: " + e.getMessage());
        }
    }

    /** Zufaellige Verzoegerung 0..SS_DELAY_MAX_MS, oder der einmalige Demo-Wert. */
    private long nextDelay() {
        long forced = forcedDelayMs.getAndSet(-1);
        if (forced >= 0) return forced;
        return ThreadLocalRandom.current().nextLong(JmsConfig.SS_DELAY_MAX_MS + 1);
    }

    public void close() {
        try {
            if (connection != null) connection.close();
        } catch (JMSException e) {
            System.err.println("Fehler beim Schliessen des SsStub: " + e.getMessage());
        }
    }
}
