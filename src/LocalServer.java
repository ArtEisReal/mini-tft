import jakarta.jms.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lokaler Server EINES Clients (Praktikum 3).
 *
 * Jeder Spieler startet seinen eigenen Server im selben Prozess wie seine GUI:
 *
 *   GUI (SwingJmsMain) --GameService--> JmsGameServiceStub --JmsClient--\
 *                                                                        | C-S: mini-tft/c2s/<serverId>
 *   LocalServer --JmsGameSkeleton--> GameEngine <------------------------/
 *        |  |
 *        |  +-- ReplicationManager (Vektoruhr, Hold-back-Queue, Seq-Regeln)
 *        +----- SsStub/SsSkeleton ---- S-S: mini-tft/s2s/<peerId> (mit Delay)
 *
 * Aufgaben:
 *  - C-S-Nachrichten des eigenen Clients abwickeln (join/leave/getState als
 *    Request/Reply, uebrige Befehle ueber das Skeleton)
 *  - nach EINEM abgeschlossenen Kommando einen {@link ConsitDTO} bauen
 *    (Vollzustand + gesammelte Client-Callbacks + Vektoruhr/Seq) und an den
 *    Peer senden - die Consit-Einheit pro van Steen ed. 4, S. 411
 *  - empfangene Consits ueber die ReplicationManager anwenden und die
 *    mitgelieferten Events an den EIGENEN Client abspielen
 *  - den Spielstart koordinieren: NUR der Server, dessen eigener Client
 *    Sitz 0 hat, startet das Spiel (sonst starteten beide Replikas mit
 *    unterschiedlichem RNG-Zustand)
 *
 * Zwei JMS-Sessions/Threads: C-S-Consumer und S-S-Consumer laufen getrennt,
 * damit ein synchroner Kampf auf dem C-S-Thread den Empfang nicht lahmlegt.
 */
public final class LocalServer
        implements ServerServerService, ReplicationManager.ConsitApplier, GameListener {

    private final String serverId;
    private final int serverIndex;
    private final String peerServerId;

    private final GameEngine engine;
    private final JmsGameSkeleton skeleton;
    private final ReplicationManager replication;
    private final SsStub ssStub;
    private final SsSkeleton ssSkeleton;

    private Connection connection;
    private Session c2sSession;   // C-S-Consumer + Reply/Callback-Producer
    private MessageConsumer c2sConsumer;
    private final ScheduledExecutorService timer =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "replication-timer");
                t.setDaemon(true);
                return t;
            });
    private final AtomicBoolean closed = new AtomicBoolean(false);

    /** Session-eigene Reply-Queue des EIGENEN Clients (null, solange niemand beigetreten). */
    private volatile String clientReplyQueue;
    /** Client-ID des EIGENEN Clients. */
    private volatile String ownClientId;
    /** Sitzplatz des EIGENEN Clients (-1 = noch nicht beigetreten). */
    private volatile int mySeat = -1;
    /** Ist gerade ein state-sync aufgrund einer zu fruehen Antwort ausstehend? */
    private volatile boolean resyncRequested = false;

    /**
     * Waehrend eines Kommandos werden hier die ausgeloesten Client-Callbacks
     * gesammelt - sie werden in den naechsten Consit gelegt, damit der Peer
     * dieselbe Ereignisfolge an seinen Client abspielt.
     * Nur vom Lock-haltenden Thread zugreifbar.
     */
    private List<CallbackEventDto> collecting;

    public LocalServer(String serverId) {
        this.serverId = serverId;
        this.serverIndex = serverId.endsWith("1") ? 1 : 0;
        this.peerServerId = serverIndex == 0 ? "server-1" : "server-0";

        this.engine = new GameEngine(serverIndex);
        this.engine.setCombatAsync(false); // ein Kommando = ein abgeschlossener Consit
        this.engine.addListener(this);
        this.skeleton = new JmsGameSkeleton(engine);
        this.replication = new ReplicationManager(serverId, this);
        this.ssStub = new SsStub(serverId, peerServerId);
        this.ssSkeleton = new SsSkeleton(serverId, this);

        System.out.println("LocalServer " + serverId + " erstellt (Sitz-Präferenz: " + serverIndex
                + ", Peer: " + peerServerId + ")");
    }

    /** Startet den Server: Broker-Verbindung, C-S- und S-S-Consumers, Timer. */
    public void start() throws JMSException {
        String brokerUrl = JmsConfig.brokerUrl();
        System.out.println("LocalServer " + serverId + " verbindet zu: " + brokerUrl);

        ConnectionFactory factory = new org.apache.activemq.ActiveMQConnectionFactory(brokerUrl);
        connection = factory.createConnection();

        // Session 1: C-S-Consumer + Producer fuer Replies/Callbacks
        c2sSession = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
        c2sConsumer = c2sSession.createConsumer(c2sSession.createQueue(JmsConfig.c2sQueue(serverId)));
        c2sConsumer.setMessageListener(msg -> {
            if (msg instanceof TextMessage txtMsg) handleC2sMessage(txtMsg);
        });

        // S-S-Seite (eigene Sessions/Threads)
        ssStub.connect();
        ssSkeleton.connect();

        // Luecken-Timeout: zu lange offene Luecke -> vollstaendigen Stand anfordern
        timer.scheduleWithFixedDelay(this::checkReplicationTimeouts, 2, 2, TimeUnit.SECONDS);

        connection.start();
        System.out.println("LocalServer " + serverId + " laeuft. C-S: "
                + JmsConfig.c2sQueue(serverId) + " | S-S: " + JmsConfig.s2sQueue(serverId));
    }

    /** Schliesst alle Ressourcen. */
    public void close() {
        if (closed.compareAndSet(false, true)) {
            timer.shutdownNow();
            try { if (connection != null) connection.close(); }
            catch (JMSException e) { System.err.println("Fehler beim Stoppen: " + e.getMessage()); }
            ssStub.close();
            ssSkeleton.close();
            System.out.println("LocalServer " + serverId + " gestoppt.");
        }
    }

    /** Zugriff auf den S-S-Stub (Demo-Verzoegerung aus der GUI). */
    public SsStub ssStub() {
        return ssStub;
    }

    /** Zugriff auf die Engine (nur fuer Anzeige/Diagnose). */
    public GameEngine engine() {
        return engine;
    }

    /** Der EIGENE Sitzplatz (-1 = noch nicht beigetreten). */
    public int mySeat() {
        return mySeat;
    }

    // ---------- C-S-Nachrichten (vom eigenen Client) ----------

    private void handleC2sMessage(TextMessage txtMsg) {
        try {
            JmsMessage msg = JmsMessage.fromJson(txtMsg.getText());
            String action = msg.action();
            String correlationId = txtMsg.getJMSCorrelationID();
            Destination replyTo = txtMsg.getJMSReplyTo();

            switch (action) {
                case "getState" -> handleGetState(msg, replyTo, correlationId);
                case "join" -> handleJoin(msg, txtMsg, replyTo, correlationId);
                case "leave" -> handleLeave(msg);
                default -> handleCommand(msg);
            }
        } catch (GameRuleException e) {
            sendError(txtMsg, e.getMessage());
        } catch (Exception e) {
            System.err.println("Fehler beim Verarbeiten des C-S-Befehls: " + e.getMessage());
            e.printStackTrace();
            try {
                sendError(txtMsg, "Interner Fehler: " + e.getMessage());
            } catch (Exception ignored) { }
        }
    }

    /** Lesebefehl: aktuellen Spielstand ueber Request/Reply zurueckgeben. */
    private synchronized void handleGetState(JmsMessage msg, Destination replyTo,
                                             String correlationId) throws Exception {
        GameStateDto state = skeleton.getState(msg.playerId());
        String json = JsonMapper.write(JsonMapper.toJson(state), false);
        sendReply("getStateReply", json, replyTo, correlationId);
    }

    /**
     * Spieler tritt bei: Client-Queue merken, Platz vergeben, Reply mit der
     * Spieler-ID, Consit an den Peer, ggf. Spielstart.
     */
    private synchronized void handleJoin(JmsMessage msg, TextMessage txtMsg,
                                         Destination replyTo, String correlationId) throws Exception {
        String sessionId = txtMsg.getStringProperty("sessionId");
        // Reply-queue VOR dem Join merken: der onPlayerJoined-Callback geht
        // sofort an den eigenen Client.
        clientReplyQueue = JmsConfig.replyQueue(msg.clientId(), sessionId);
        ownClientId = msg.clientId();

        List<CallbackEventDto> events = new ArrayList<>();
        int seat;
        collecting = events;
        try {
            seat = skeleton.join(msg.clientId(), msg.payload());
        } finally {
            collecting = null;
        }
        mySeat = seat;

        sendReply("joinReply", String.valueOf(seat), replyTo, correlationId);
        publishConsit("join", events);
        maybeStart();
        System.out.println("  [C-S " + serverId + "] " + msg.clientId() + " ist Spieler " + seat);
    }

    /** Spieler verlaesst das Spiel: Platz freigeben, Consit an den Peer. */
    private synchronized void handleLeave(JmsMessage msg) throws Exception {
        List<CallbackEventDto> events = new ArrayList<>();
        collecting = events;
        try {
            skeleton.leave(msg.playerId());
        } finally {
            collecting = null;
        }
        if (msg.playerId() == mySeat) mySeat = -1;
        publishConsit("leave", events);
        // Kein maybeStart(): nach leave ist ein Platz frei.
    }

    /** Normaler Spielbefehl: ueber das Skeleton ausfuehren, dann den Consit senden. */
    private synchronized void handleCommand(JmsMessage msg) throws Exception {
        List<CallbackEventDto> events = new ArrayList<>();
        collecting = events;
        try {
            skeleton.dispatch(msg.action(), msg.playerId(), msg.args());
        } finally {
            collecting = null;
        }
        publishConsit(msg.action(), events);
    }

    // ---------- Consit bauen und senden ----------

    /**
     * Baut nach einem abgeschlossenen Zustandsuebergang den Consit
     * (Vollzustand + Events + Vektoruhr/Seq) und sendet ihn an den Peer.
     * Darf nur aufgefuehrt werden, wenn ALLE Effekte des Kommandos fertig sind
     * (deshalb combatAsync=false in der Engine).
     */
    private void publishConsit(String op, List<CallbackEventDto> events) {
        VectorClock clock = replication.localClock();
        clock.increment(serverIndex);               // eigenen Tick hochzaehlen
        int seq = clock.get(serverIndex);           // Seq = eigener Vektoruhr-Tick
        ConsitDTO consit = new ConsitDTO(serverId, serverIndex, clock.clone(), seq,
                op, engine.exportState(), events);
        ssStub.update(consit);
    }

    /**
     * Spielstart-Koordination: nur der Server, dessen EIGENER Client Sitz 0
     * hat, startet das Spiel. Der andere_server uebernimmt den Zustand per Consit.
     */
    private void maybeStart() {
        if (mySeat != 0 || !engine.canStart()) return;
        List<CallbackEventDto> events = new ArrayList<>();
        collecting = events;
        boolean started;
        try {
            started = engine.start();
        } finally {
            collecting = null;
        }
        if (started) {
            System.out.println("  [C-S " + serverId + "] Spiel gestartet (Sitz 0 ist beigetreten)");
            publishConsit("start", events);
        }
    }

    // ---------- S-S-Nachrichten (vom Peer) ----------

    /** Peer hat einen Zustandsupdate gesendet: anwenden (Reihenfolge/VC pruefen). */
    @Override
    public synchronized void update(ConsitDTO consit) {
        ReplicationManager.Outcome outcome = replication.apply(consit);
        if (outcome == ReplicationManager.Outcome.APPLIED
                || outcome == ReplicationManager.Outcome.MERGED) {
            maybeStart(); // z.B. wenn der Peer den zweiten Spieler beigetreten ist
        }
    }

    /** Der Peer wunscht sich den vollstaendigen Spielstand (Catch-up). */
    @Override
    public synchronized void requestState(String requesterServerId) {
        System.out.println("  [S-S " + serverId + "] State-Anfrage von " + requesterServerId
                + " -> schicke state-sync");
        VectorClock clock = replication.localClock();
        clock.increment(serverIndex);
        ConsitDTO consit = new ConsitDTO(serverId, serverIndex, clock.clone(),
                clock.get(serverIndex), ConsitDTO.OP_STATE_SYNC,
                engine.exportState(), List.of());
        ssStub.update(consit);
    }

    // ---------- ConsitApplier (von der ReplicationManager aufgerufen) ----------

    @Override
    public void applyState(ReplicaStateDto state) {
        engine.applyState(state);
    }

    @Override
    public ReplicaStateDto exportState() {
        return engine.exportState();
    }

    @Override
    public void deliverEvents(List<CallbackEventDto> events) {
        for (CallbackEventDto e : events) sendToClient(e);
    }

    @Override
    public int localRound() {
        return engine.currentRound();
    }

    @Override
    public void onStateSyncApplied() {
        // Vollstaendiger Stand uebernommen: Clients sollen neu laden.
        sendToClient(new CallbackEventDto("onStateRefresh", -1, new int[0], null));
    }

    @Override
    public void onStateSyncStale() {
        resyncRequested = true; // Timer fordert den Stand spaeter erneut an
    }

    /** Luecken-Timeout pruefen: zu lange offene Luecke -> requestState. */
    private void checkReplicationTimeouts() {
        try {
            long age = replication.oldestGapAgeMs();
            if (age >= JmsConfig.SS_GAP_TIMEOUT_MS) {
                System.out.println("  [REPL " + serverId + "] Luecke seit " + age
                        + " ms offen -> vollstaendigen Stand anfordern");
                ssStub.requestState(serverId);
            }
            if (resyncRequested) {
                resyncRequested = false;
                System.out.println("  [REPL " + serverId + "] state-sync zu frueh -> erneut anfordern");
                ssStub.requestState(serverId);
            }
        } catch (Exception e) {
            System.err.println("Fehler im Replikations-Timer: " + e.getMessage());
        }
    }

    // ---------- GameListener: eigene Callbacks an den eigenen Client + Consit-Sammlung ----------

    @Override
    public void onRoundStarted(int round) {
        forward(new CallbackEventDto("onRoundStarted", -1, new int[]{round}, null));
    }

    @Override
    public void onCombatFrames(int round, List<CombatFrameDto> frames) {
        forward(new CallbackEventDto("onCombatFrames", round, new int[]{round},
                JsonMapper.combatFrames(frames)));
    }

    @Override
    public void onUnitCombined(int playerId, String unitName, int star) {
        forward(new CallbackEventDto("onUnitCombined", playerId, new int[]{playerId},
                unitName + "," + star));
    }

    @Override
    public void onCombatFinished(CombatResultDto result) {
        forward(new CallbackEventDto("onCombatFinished", -1, new int[0],
                JsonMapper.write(JsonMapper.toJson(result), false)));
    }

    @Override
    public void onTurnChanged(int turn) {
        forward(new CallbackEventDto("onTurnChanged", -1, new int[]{turn}, null));
    }

    @Override
    public void onGameOver(String winnerName) {
        forward(new CallbackEventDto("onGameOver", -1, new int[0], winnerName));
    }

    @Override
    public void onPlayerJoined(int playerId, String name) {
        forward(new CallbackEventDto("onPlayerJoined", playerId, new int[]{playerId}, name));
    }

    @Override
    public void onPlayerLeft(int playerId) {
        forward(new CallbackEventDto("onPlayerLeft", playerId, new int[]{playerId}, null));
    }

    /**
     * Callback an den eigenen Client UND (waehrend eines Kommandos) in den
     * naechsten Consit sammeln.
     */
    private void forward(CallbackEventDto event) {
        sendToClient(event);
        if (collecting != null) collecting.add(event);
    }

    /** Schickt einen Callback an die Reply-Queue des eigenen Clients. */
    private void sendToClient(CallbackEventDto event) {
        String replyQueue = clientReplyQueue;
        if (replyQueue == null) return; // noch kein eigener Client beigetreten
        try {
            JmsMessage callback = JmsMessage.callback(ownClientId, event.playerId(),
                    event.action(), event.args(), event.payload());
            sendToQueue(replyQueue, callback);
        } catch (Exception e) {
            System.err.println("Fehler beim Senden von " + event.action() + ": " + e.getMessage());
        }
    }

    /** Sendet eine Request/Reply-Antwort (getState/join) an die Temp-Queue des Clients. */
    private void sendReply(String action, String payload, Destination replyTo,
                           String correlationId) throws JMSException {
        Destination dest = replyTo;
        if (dest == null) {
            System.err.println(action + " ohne JMSReplyTo empfangen");
            return;
        }
        JmsMessage reply = new JmsMessage(ownClientId, action, payload);
        synchronized (c2sSession) {
            TextMessage textMessage = c2sSession.createTextMessage(reply.toJson());
            String corr = correlationId != null ? correlationId : UUID.randomUUID().toString();
            textMessage.setJMSCorrelationID(corr);
            textMessage.setStringProperty("action", action);
            textMessage.setStringProperty("clientId", ownClientId != null ? ownClientId : "");
            textMessage.setStringProperty("correlationId", corr);
            MessageProducer producer = c2sSession.createProducer(dest);
            try {
                producer.send(textMessage);
            } finally {
                producer.close();
            }
        }
    }

    /** Sendet eine Nachricht an eine benannte Queue (z.B. Reply-Queue des Clients). */
    private void sendToQueue(String queueName, JmsMessage message) throws JMSException {
        synchronized (c2sSession) {
            TextMessage textMessage = c2sSession.createTextMessage(message.toJson());
            textMessage.setJMSCorrelationID(UUID.randomUUID().toString());
            textMessage.setStringProperty("action", message.action());
            textMessage.setStringProperty("clientId", ownClientId != null ? ownClientId : "");
            MessageProducer producer = c2sSession.createProducer(c2sSession.createQueue(queueName));
            try {
                producer.send(textMessage);
            } finally {
                producer.close();
            }
        }
    }

    /**
     * Sendet einen Fehler an den Client. Bei Request/Reply-Aktionen (join,
     * getState) geht die Fehlermeldung ueber die Reply-Queue zurueck, sonst
     * als Callback an den Spieler.
     */
    private void sendError(TextMessage txtMsg, String message) {
        System.out.println("  [C-S " + serverId + "] ABGELEHNT: " + message);
        try {
            Destination replyTo = txtMsg.getJMSReplyTo();
            if (replyTo != null) {
                sendReply("error", message, replyTo, txtMsg.getJMSCorrelationID());
            } else {
                sendToClient(new CallbackEventDto("error", -1, new int[0], message));
            }
        } catch (Exception e) {
            System.err.println("Fehler beim Senden der Fehlermeldung: " + e.getMessage());
        }
    }
}
