import jakarta.jms.*;

import javax.swing.SwingUtilities;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * JMS-Client fuer Mini-TFT (C-S-Contract, Praktikum 3).
 *
 * Ersetzt RmiClient: statt RMI-Stub wird ein JMS-Producer verwendet, um
 * Befehle asynchron an den lokalen Server des Clients zu senden. Callbacks
 * werden ueber eine eigene Reply-Queue empfangen.
 *
 * Architektur (Praktikum 3):
 *   Client --(JmsMessage/COMMAND)--> Queue: mini-tft/c2s/<serverId>
 *   Client <--(JmsMessage/CALLBACK)-- Queue: mini-tft/reply/<clientId>/<sessionId>
 *
 * Der Client hat KEINE Vektoruhr mehr: er spricht ausschliesslich mit seinem
 * lokalen Server (gleicher Prozess, keine Netzverzoegerung). Vektoruhren gibt
 * es nur noch zwischen den Servern (siehe ConsitDTO).
 *
 * Verwendung:
 *   JmsClient client = new JmsClient("swing-player-0", "server-0");
 *   client.connect();
 *   int seat = client.join(client.getClientId(), "Alice");
 *   client.buy(seat, 1);
 *   client.registerListener(myListener);
 *   // ...
 *   client.close();
 */
public class JmsClient {

    private final String clientId;
    /** Server-ID des lokalen Servers ("server-0"/"server-1"); bestimmt die C-S-Queue. */
    private final String serverId;
    private Connection connection;
    private Session session;
    private MessageProducer commandProducer;
    private MessageConsumer callbackConsumer;
    private GameListener listener;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    /**
     * ID dieser Client-Session. Jeder Programmstart bekommt eine neue Session,
     * damit der Server Callbacks einer frueheren Session nicht neu zustellt.
     */
    private final String sessionId = UUID.randomUUID().toString();

    /** Name der session-eigenen Reply-Queue (verhindert das Replay alter Nachrichten). */
    private String sessionReplyQueue() {
        return JmsConfig.replyQueue(clientId, sessionId);
    }

    /**
     * Erstellt einen Client, der mit dem lokalen Server {@code serverId} spricht.
     *
     * @param clientId  die eindeutige Client-ID
     * @param serverId  die ID des lokalen Servers ("server-0"/"server-1")
     */
    public JmsClient(String clientId, String serverId) {
        this.clientId = clientId;
        this.serverId = serverId;
    }

    /**
     * Verbindet sich zum JMS-Broker und richtet Producer/Consumer ein.
     */
    public void connect() throws JMSException {
        String brokerUrl = JmsConfig.brokerUrl();
        System.out.println("JMS-Client verbindet zu: " + brokerUrl);

        ConnectionFactory factory = new org.apache.activemq.ActiveMQConnectionFactory(brokerUrl);
        connection = factory.createConnection();
        session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);

        // Producer fuer Befehle (Client -> lokaler Server)
        Destination commandQueue = session.createQueue(JmsConfig.c2sQueue(serverId));
        commandProducer = session.createProducer(commandQueue);

        // Consumer fuer Callbacks (Server -> Client, session-eigene Reply-Queue)
        Destination replyQueue = session.createQueue(sessionReplyQueue());
        callbackConsumer = session.createConsumer(replyQueue);

        // Callback-Handler: JmsMessage -> GameListener
        callbackConsumer.setMessageListener(msg -> {
            if (msg instanceof TextMessage txtMsg) {
                try {
                    String json = txtMsg.getText();
                    JmsMessage jmsMsg = JmsMessage.fromJson(json);
                    dispatchCallback(jmsMsg);
                } catch (Exception e) {
                    System.err.println("Fehler beim Verarbeiten der Callback-Nachricht: " + e.getMessage());
                }
            }
        });

        connection.start();
        System.out.println("JMS-Client verbunden (ID: " + clientId + ")");
        System.out.println("  Befehle -> " + JmsConfig.c2sQueue(serverId));
        System.out.println("  Callbacks <- " + sessionReplyQueue());
    }

    /**
     * Registriert einen GameListener, der die Callbacks empfaengt.
     */
    public void registerListener(GameListener gameListener) {
        this.listener = gameListener;
        System.out.println("GameListener fuer JMS-Client registriert.");
    }

    /**
     * Liefert die Client-ID (wird an den Server mitgesendet).
     */
    public String getClientId() {
        return clientId;
    }

    // ---------- Spielbefehle (Client -> Server) ----------

    private void sendCommand(String action, int playerId, int... args) throws JMSException {
        if (closed.get()) throw new java.lang.IllegalStateException("Client ist geschlossen");

        JmsMessage msg = new JmsMessage(clientId, playerId, action, args);
        TextMessage textMessage = session.createTextMessage(msg.toJson());
        attachCommandProperties(textMessage, action, playerId);
        commandProducer.send(textMessage);
    }

    // AI-GENERATED-START: JMS-Properties (Correlation-ID, beschreibend fuer die Konsole) - 2026-11-15 CET
    /**
     * Setzt aussagekraeftige JMS-Properties, damit die ActiveMQ-Web-Konsole
     * Aktion, Spieler und Correlation-ID direkt anzeigen kann.
     */
    private void attachCommandProperties(TextMessage textMessage, String action, int playerId)
            throws JMSException {
        String correlationId = UUID.randomUUID().toString();
        textMessage.setJMSCorrelationID(correlationId);
        textMessage.setStringProperty("action", action);
        textMessage.setIntProperty("playerId", playerId);
        textMessage.setStringProperty("clientId", clientId);
        textMessage.setStringProperty("sessionId", sessionId);
        textMessage.setStringProperty("correlationId", correlationId);
    }
    // AI-GENERATED-END

    public void buy(int playerId, int slot) throws JMSException {
        sendCommand("buy", playerId, slot);
    }

    public void sell(int playerId, int index) throws JMSException {
        sendCommand("sell", playerId, index);
    }

    public void sellBench(int playerId, int slot) throws JMSException {
        sendCommand("sellbench", playerId, slot);
    }

    public void move(int playerId, int index, int row, int col) throws JMSException {
        sendCommand("move", playerId, index, row, col);
    }

    public void toField(int playerId, int benchSlot, int row, int col) throws JMSException {
        sendCommand("tofield", playerId, benchSlot, row, col);
    }

    public void toBench(int playerId, int index) throws JMSException {
        sendCommand("tobench", playerId, index);
    }

    public void levelUp(int playerId) throws JMSException {
        sendCommand("levelup", playerId);
    }

    public void reroll(int playerId) throws JMSException {
        sendCommand("reroll", playerId);
    }

    public void ready(int playerId) throws JMSException {
        sendCommand("ready", playerId);
    }

    // AI-GENERATED-START: join/leave - Beitritt/Verlassen des Spiels (Praktikum 3) - 2026-12-05 CET
    /**
     * Tritt dem Spiel bei (synchrones Request/Reply wie getState).
     *
     * Der Server vergibt den ersten freien Sitzplatz und antwortet mit der
     * Spieler-ID ueber eine temporare Reply-Queue (Correlation-ID Selektor).
     *
     * @return die zugewiesene Spieler-ID (0 oder 1)
     */
    public int join(String clientId, String name)
            throws GameRuleException, JMSException, InterruptedException {
        if (closed.get()) throw new java.lang.IllegalStateException("Client ist geschlossen");

        TemporaryQueue tempQueue = session.createTemporaryQueue();
        String correlationId = UUID.randomUUID().toString();
        MessageConsumer tempConsumer = session.createConsumer(tempQueue,
                "JMSCorrelationID = '" + correlationId + "'");

        final String[] result = new String[1];
        final GameRuleException[] error = new GameRuleException[1];
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);

        tempConsumer.setMessageListener(msg -> {
            try {
                if (msg instanceof TextMessage txtMsg) {
                    JmsMessage jmsMsg = JmsMessage.fromJson(txtMsg.getText());
                    if ("joinReply".equals(jmsMsg.action())) {
                        result[0] = jmsMsg.payload();
                    } else if ("error".equals(jmsMsg.action())) {
                        error[0] = new GameRuleException(jmsMsg.payload());
                    }
                    latch.countDown();
                }
            } catch (Exception e) {
                error[0] = new GameRuleException("Antwort konnte nicht gelesen werden: " + e.getMessage());
                latch.countDown();
            }
        });

        JmsMessage msg = JmsMessage.commandWithPayload(clientId, -1, "join", name);
        TextMessage textMessage = session.createTextMessage(msg.toJson());
        textMessage.setJMSReplyTo(tempQueue);
        textMessage.setJMSCorrelationID(correlationId);
        textMessage.setStringProperty("action", "join");
        textMessage.setStringProperty("clientId", clientId);
        textMessage.setStringProperty("sessionId", sessionId);
        textMessage.setStringProperty("correlationId", correlationId);
        commandProducer.send(textMessage);

        boolean received = latch.await(5, java.util.concurrent.TimeUnit.SECONDS);
        tempConsumer.close();
        tempQueue.delete();

        if (!received) throw new GameRuleException("Keine Antwort vom Server (Timeout nach 5s)");
        if (error[0] != null) throw error[0];
        if (result[0] == null) throw new GameRuleException("Ungueltige join-Antwort vom Server");
        return Integer.parseInt(result[0]);
    }

    /**
     * Verlaesst das Spiel (asynchron, fire & forget). Wird beim Schliessen
     * des Fensters gesendet; der Platz wird freigegeben.
     */
    public void leave(int playerId) throws JMSException {
        sendCommand("leave", playerId);
    }
    // AI-GENERATED-END

    /**
     * Fragt den aktuellen Spielstand vom Server ab (synchrones Request/Reply).
     *
     * @return der aktuelle GameStateDto
     */
    public GameStateDto getState(int playerId)
            throws JMSException, InterruptedException, java.lang.IllegalStateException {
        if (closed.get()) throw new java.lang.IllegalStateException("Client ist geschlossen");

        // Request/Reply: temporaere Queue + Correlation-ID (JMS-Standardmuster).
        TemporaryQueue tempQueue = session.createTemporaryQueue();
        String correlationId = UUID.randomUUID().toString();
        MessageConsumer tempConsumer = session.createConsumer(tempQueue,
                "JMSCorrelationID = '" + correlationId + "'");

        // Antwort-Container
        final Object[] result = new Object[1];
        final Exception[] error = new Exception[1];
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);

        // Listener fuer die Antwort
        tempConsumer.setMessageListener(msg -> {
            try {
                if (msg instanceof TextMessage txtMsg) {
                    String json = txtMsg.getText();
                    JmsMessage jmsMsg = JmsMessage.fromJson(json);
                    if ("getStateReply".equals(jmsMsg.action()) && jmsMsg.payload() != null) {
                        result[0] = JsonMapper.toGameState(jmsMsg.payload());
                    } else if ("error".equals(jmsMsg.action())) {
                        error[0] = new RuntimeException(jmsMsg.payload());
                    }
                    latch.countDown();
                }
            } catch (Exception e) {
                error[0] = e;
                latch.countDown();
            }
        });

        // Request mit JMSReplyTo und JMSCorrelationID senden
        JmsMessage msg = new JmsMessage(clientId, playerId, "getState", playerId);
        TextMessage textMessage = session.createTextMessage(msg.toJson());
        textMessage.setJMSReplyTo(tempQueue);
        textMessage.setJMSCorrelationID(correlationId);
        textMessage.setStringProperty("action", "getState");
        textMessage.setIntProperty("playerId", playerId);
        textMessage.setStringProperty("clientId", clientId);
        textMessage.setStringProperty("sessionId", sessionId);
        textMessage.setStringProperty("correlationId", correlationId);
        commandProducer.send(textMessage);

        // Auf Antwort warten (Timeout: 5 Sekunden)
        boolean received = latch.await(5, java.util.concurrent.TimeUnit.SECONDS);
        tempConsumer.close();
        tempQueue.delete();

        if (!received) {
            throw new java.lang.IllegalStateException("Keine Antwort vom Server erhalten (Timeout nach 5s)");
        }
        if (error[0] != null) {
            throw new RuntimeException("Fehler vom Server: " + error[0].getMessage(), error[0]);
        }
        if (result[0] == null) {
            throw new java.lang.IllegalStateException("Ungueltige Antwort vom Server erhalten");
        }
        return (GameStateDto) result[0];
    }

    /**
     * Schliesst die JMS-Verbindung und raeumt alle Ressourcen auf.
     */
    public void close() {
        if (closed.compareAndSet(false, true)) {
            try {
                if (connection != null) connection.close();
                System.out.println("JMS-Client getrennt.");
            } catch (JMSException e) {
                System.err.println("Fehler beim Trennen: " + e.getMessage());
            }
        }
    }

    // ---------- Callback-Dispatch (Server -> Client) ----------

    private void dispatchCallback(JmsMessage msg) {
        if (listener == null) return;

        try {
            switch (msg.action()) {
                case "onRoundStarted" -> {
                    int round = msg.arg(0);
                    SwingUtilities.invokeLater(() -> {
                        try { listener.onRoundStarted(round); }
                        catch (Exception e) { System.err.println("Callback onRoundStarted: " + e.getMessage()); }
                    });
                }
                case "onTurnChanged" -> {
                    int turn = msg.arg(0);
                    SwingUtilities.invokeLater(() -> {
                        try { listener.onTurnChanged(turn); }
                        catch (Exception e) { System.err.println("Callback onTurnChanged: " + e.getMessage()); }
                    });
                }
                // AI-GENERATED-START: onPlayerJoined/onPlayerLeft (Praktikum 3) - 2026-12-05 CET
                case "onPlayerJoined" -> {
                    int pid = msg.arg(0);
                    final String name = msg.payload() != null ? msg.payload() : "";
                    SwingUtilities.invokeLater(() -> {
                        try { listener.onPlayerJoined(pid, name); }
                        catch (Exception e) { System.err.println("Callback onPlayerJoined: " + e.getMessage()); }
                    });
                }
                case "onPlayerLeft" -> {
                    int pid = msg.arg(0);
                    SwingUtilities.invokeLater(() -> {
                        try { listener.onPlayerLeft(pid); }
                        catch (Exception e) { System.err.println("Callback onPlayerLeft: " + e.getMessage()); }
                    });
                }
                // AI-GENERATED-END
                case "onUnitCombined" -> {
                    int pid = msg.arg(0);
                    final String name;
                    final int star;
                    // payload format: "name,star"
                    if (msg.payload() != null) {
                        String[] parts = msg.payload().split(",");
                        name = parts[0];
                        star = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
                    } else {
                        name = "";
                        star = 0;
                    }
                    SwingUtilities.invokeLater(() -> {
                        try { listener.onUnitCombined(pid, name, star); }
                        catch (Exception e) { System.err.println("Callback onUnitCombined: " + e.getMessage()); }
                    });
                }
                case "onCombatFrames" -> {
                    // Payload ist JSON-Array von CombatFrameDto
                    if (msg.payload() != null) {
                        java.util.List<CombatFrameDto> frames = parseCombatFrames(msg.payload());
                        final java.util.List<CombatFrameDto> f = frames;
                        SwingUtilities.invokeLater(() -> {
                            try { listener.onCombatFrames(msg.arg(0), f); }
                            catch (Exception e) { System.err.println("Callback onCombatFrames: " + e.getMessage()); }
                        });
                    }
                }
                case "onCombatFinished" -> {
                    if (msg.payload() != null) {
                        CombatResultDto result = JsonMapper.toCombatResult(msg.payload());
                        SwingUtilities.invokeLater(() -> {
                            try { listener.onCombatFinished(result); }
                            catch (Exception e) { System.err.println("Callback onCombatFinished: " + e.getMessage()); }
                        });
                    }
                }
                case "onGameOver" -> {
                    String winner = msg.payload();
                    SwingUtilities.invokeLater(() -> {
                        try { listener.onGameOver(winner); }
                        catch (Exception e) { System.err.println("Callback onGameOver: " + e.getMessage()); }
                    });
                }
                case "onStateRefresh" -> {
                    SwingUtilities.invokeLater(() -> {
                        try { listener.onStateRefresh(); }
                        catch (Exception e) { System.err.println("Callback onStateRefresh: " + e.getMessage()); }
                    });
                }
                case "error" -> {
                    String errorMessage = msg.payload();
                    SwingUtilities.invokeLater(() -> {
                        try {
                            javax.swing.JOptionPane.showMessageDialog(
                                null, errorMessage, "Fehler", javax.swing.JOptionPane.WARNING_MESSAGE);
                        } catch (Exception e) {
                            System.err.println("Fehler beim Anzeigen der Fehlermeldung: " + e.getMessage());
                        }
                    });
                }
                default -> System.err.println("Unbekannter Callback: " + msg.action());
            }
        } catch (Exception e) {
            System.err.println("Fehler im Callback-Dispatch: " + e.getMessage());
        }
    }

    /**
     * Parst ein JSON-Array von CombatFrameDto aus der Payload.
     */
    private java.util.List<CombatFrameDto> parseCombatFrames(String json) {
        java.util.List<CombatFrameDto> frames = new java.util.ArrayList<>();
        try (javax.json.JsonReader reader = javax.json.Json.createReader(new java.io.StringReader(json))) {
            javax.json.JsonArray array = reader.readArray();
            for (int i = 0; i < array.size(); i++) {
                javax.json.JsonObject obj = array.getJsonObject(i);
                int tick = obj.getInt("tick");
                java.util.List<UnitStateDto> units = new java.util.ArrayList<>();
                java.util.List<CombatEventDto> events = new java.util.ArrayList<>();
                for (javax.json.JsonValue uv : obj.getJsonArray("units")) {
                    javax.json.JsonObject u = (javax.json.JsonObject) uv;
                    units.add(new UnitStateDto(
                            u.getInt("team"), u.getInt("row"), u.getInt("col"), u.getString("name"),
                            u.getInt("star"), u.getInt("hp"), u.getInt("maxHp"), u.getBoolean("alive")));
                }
                for (javax.json.JsonValue ev : obj.getJsonArray("events")) {
                    javax.json.JsonObject e = (javax.json.JsonObject) ev;
                    events.add(new CombatEventDto(
                            e.getInt("team"), e.getInt("fromRow"), e.getInt("fromCol"),
                            e.getInt("toRow"), e.getInt("toCol"), e.getInt("damage"), e.getString("text")));
                }
                frames.add(new CombatFrameDto(tick, units, events));
            }
        }
        return frames;
    }
}
