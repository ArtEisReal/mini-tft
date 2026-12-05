import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;

/**
 * Swing-GUI fuer Mini-TFT im JMS-Modus (Praktikum 3).
 *
 * Jeder Spieler startet SEINEN lokalen Server (LocalServer) im selben Prozess
 * und verbindet sich als Client ueber ActiveMQ damit (C-S-Contract). Die beiden
 * Server replizieren ihren Zustand untereinander (S-S-Contract mit ConsitDTO).
 *
 * Startbefehl (ein Prozess pro Spieler):
 *   java -cp ... SwingJmsMain [ServerIndex]
 *
 * ServerIndex: 0 oder 1 (Standard: 0) - bestimmt serverId ("server-0"/"server-1")
 * und die Sitzwahl des eigenen Clients.
 * Broker-URL: -Dminitft.brokerUrl=tcp://10.8.3.3:61616 (Standard, wie SwingMain).
 */
public class SwingJmsMain extends JFrame implements GameListener {

    /** Name des Spielers nach Sitzplatz. */
    private static final String[] NAMES = {"Spieler 0", "Spieler 1"};

    private final LocalServer server;
    private final JmsClient client;
    // AI-GENERATED-START: Client-Stub statt GUI-internem Proxy - 2026-11-15 CET
    private final JmsGameServiceStub service;
    // AI-GENERATED-END
    /** Spieler-ID (Sitzplatz) dieses Clients (0 oder 1) - von join() vergeben. */
    private final int playerId;

    private static final Color[] COST_COLORS = {
            new Color(120, 124, 135),  // Kosten 1
            new Color(54, 150, 92),    // Kosten 2
            new Color(52, 104, 196),   // Kosten 3
            new Color(142, 70, 184)};  // Kosten 4+

    private interface Action {
        void run() throws GameRuleException;
    }

    private List<CombatFrameDto> lastFrames;
    private boolean combatPlayback = false;

    private final JLabel statusLabel = new JLabel(" ");
    private final JLabel msgLabel = new JLabel(" ");
    private final BoardPanel boardPanel = new BoardPanel();
    private final JPanel shopPanel = new JPanel(new GridLayout(1, GameEngine.SHOP_SIZE, 10, 10));
    private final JTextArea logArea = new JTextArea();
    private final JButton rerollBtn = new JButton("Reroll (" + GameEngine.REROLL_COST + " Gold)");
    // AI-GENERATED-START: Button fuer die S-S-Verzoegerungs-Demo (Praktikum 3) - 2026-12-05 CET
    private final JButton ssDelayBtn = new JButton("Nächsten Consit um 3 s verzögern");
    // AI-GENERATED-END
    private final JButton readyBtn = new JButton("Fertig / Kampf starten");

    /**
     * Erstellt die JMS-GUI fuer einen Spieler.
     *
     * @param server   der eigene LocalServer (fuer die Replikations-Demo)
     * @param client   der verbundene JmsClient
     * @param service  das GameService-Proxy-Objekt (muss JMS-Befehle weiterleiten)
     * @param playerId die von join() vergebene Spieler-ID (Sitzplatz)
     */
    // AI-GENERATED-START: GUI nutzt JmsGameServiceStub - 2026-11-15 CET
    public SwingJmsMain(LocalServer server, JmsClient client, JmsGameServiceStub service, int playerId) {
        // AI-GENERATED-END
        super("Mini-TFT (JMS) - Spieler " + playerId);
        this.server = server;
        this.client = client;
        this.service = service;
        this.playerId = playerId;
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setLayout(new BorderLayout(10, 10));
        ((JComponent) getContentPane()).setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        // Statusleiste
        statusLabel.setFont(statusLabel.getFont().deriveFont(Font.BOLD, 15f));
        msgLabel.setForeground(new Color(190, 40, 40));
        JPanel north = new JPanel(new GridLayout(2, 1));
        north.add(statusLabel);
        north.add(msgLabel);
        add(north, BorderLayout.NORTH);

        // Spielfeld
        boardPanel.setBorder(BorderFactory.createTitledBorder(
                "Spielfeld + Bench (Klick = verschieben, Bench = aufs Feld, Rechtsklick = verkaufen)"));
        boardPanel.setActions(new BoardPanel.Actions() {
            @Override
            public void onMove(int index, int row, int col) {
                act(() -> service.move(playerId, index, row, col));
            }

            @Override
            public void onToField(int benchSlot, int row, int col) {
                act(() -> service.toField(playerId, benchSlot, row, col));
            }

            @Override
            public void onToBench(int index) {
                act(() -> service.toBench(playerId, index));
            }

            @Override
            public void onSellField(int index) {
                act(() -> service.sell(playerId, index));
            }

            @Override
            public void onSellBench(int benchSlot) {
                act(() -> service.sellBench(playerId, benchSlot));
            }
        });
        shopPanel.setBorder(BorderFactory.createTitledBorder("Shop (Klick = kaufen)"));
        JPanel areas = new JPanel(new BorderLayout(0, 10));
        areas.add(boardPanel, BorderLayout.CENTER);
        areas.add(shopPanel, BorderLayout.SOUTH);

        rerollBtn.addActionListener(e -> act(() -> service.reroll(playerId)));
        // AI-GENERATED-START: S-S-Verzoegerung erzwingen -> Reihenfolge-Inversion (Praktikum 3) - 2026-12-05 CET
        ssDelayBtn.setToolTipText("Verzoegert die naechste Server-Server-Nachricht um 3 s: "
                + "die spaetere Seq kommt zuerst an und wird von der ReplicationManager "
                + "in der Hold-back-Queue zurueckgehalten.");
        ssDelayBtn.addActionListener(e -> {
            server.ssStub().setDelayOverride(3000L);
            logArea.append(">>> S-S: naechster Consit wird um 3 s verzögert (Reihenfolge-Inversion erwartet).\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
        });
        // AI-GENERATED-END
        JButton levelBtn = new JButton("Level up (" + GameEngine.LEVEL_COST + " Gold)");
        levelBtn.setToolTipText("Gibt +1 Platz auf dem Feld (max. Level " + GameEngine.MAX_LEVEL + ")");
        levelBtn.addActionListener(e -> act(() -> service.levelUp(playerId)));
        readyBtn.addActionListener(e -> onReady());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(ssDelayBtn);
        buttons.add(rerollBtn);
        buttons.add(levelBtn);
        buttons.add(readyBtn);

        JPanel game = new JPanel(new BorderLayout(10, 10));
        game.add(areas, BorderLayout.CENTER);
        game.add(buttons, BorderLayout.SOUTH);
        add(game, BorderLayout.CENTER);

        // Kampflog
        logArea.setEditable(false);
        logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane scroll = new JScrollPane(logArea);
        scroll.setBorder(BorderFactory.createTitledBorder("Kampflog"));
        scroll.setPreferredSize(new Dimension(380, 0));
        add(scroll, BorderLayout.EAST);

        setSize(1250, 780);
        setLocationRelativeTo(null);
        setMyHalf();
    }

    // ---------- Ablauf ----------

    private void act(Action action) {
        if (combatPlayback) return;
        msgLabel.setText(" ");
        try {
            action.run();
        } catch (GameRuleException e) {
            msgLabel.setText(e.getMessage());
        } catch (RuntimeException e) {
            msgLabel.setText("Fehler: " + e.getMessage());
        }
        refresh();
    }

    private void onReady() {        msgLabel.setText(" ");
        try {
            service.ready(playerId);
        } catch (GameRuleException e) {
            msgLabel.setText(e.getMessage());
            return;
        } catch (RuntimeException e) {
            msgLabel.setText("Fehler: " + e.getMessage());
            return;
        }
        if (combatPlayback) return;
        GameStateDto st = state();
        if (st.gameOver()) {
            refresh();
            rerollBtn.setEnabled(false);
            readyBtn.setEnabled(false);
            JOptionPane.showMessageDialog(this, "Gewinner: " + st.winnerName(), "Spiel vorbei",
                    JOptionPane.INFORMATION_MESSAGE);
        }
    }

    private void afterCombat() {
        combatPlayback = false;
        GameStateDto st = state();
        refresh();
        if (st.gameOver()) {
            rerollBtn.setEnabled(false);
            readyBtn.setEnabled(false);
            JOptionPane.showMessageDialog(this, "Gewinner: " + st.winnerName(), "Spiel vorbei",
                    JOptionPane.INFORMATION_MESSAGE);
        }
    }

    private void setMyHalf() {
        GameStateDto s = state();
        boolean notStarted = s.round() == 0;
        boolean myTurn = !notStarted && s.turn() == playerId && !s.gameOver();
        String turnMsg;
        if (notStarted) {
            turnMsg = "(wartet auf den zweiten Spieler)";
        } else if (s.gameOver()) {
            turnMsg = "(Spiel vorbei)";
        } else {
            turnMsg = myTurn ? "(du bist dran)" : ("(warte auf " + s.opponent().name() + ")");
        }
        statusLabel.setText(String.format("Runde %d   |   %s: %d HP, %d Gold   |   %s",
                s.round(), s.self().name(), s.self().hp(), s.self().gold(), turnMsg));
        rerollBtn.setEnabled(myTurn && !s.self().ready());
        ssDelayBtn.setEnabled(true);
        readyBtn.setEnabled(myTurn && !s.self().ready());
        boardPanel.setEnabled(myTurn && !s.self().ready());
        shopPanel.setEnabled(myTurn && !s.self().ready());
    }

    private GameStateDto state() {
        try {
            return service.getState(playerId);
        } catch (GameRuleException e) {
            throw new IllegalStateException(e);
        }
    }

    private void refresh() {
        if (combatPlayback) return;
        GameStateDto s = state();
        PlayerDto me = s.self(), op = s.opponent();
        boolean myTurn = s.round() > 0 && !s.gameOver() && s.turn() == playerId;
        String turnMsg = s.round() == 0 ? "(wartet auf den zweiten Spieler)"
                : (myTurn ? "(du bist dran)" : ("(warte auf " + op.name() + ")"));
        // AI-GENERATED-START: Primär/Sekundär-Anzeige (Praktikum 3) - 2026-12-05 CET
        String role = s.gameOver() ? "keiner"
                : (myTurn ? "PRIMÄR (dein Server schreibt)" : "SEKUNDÄR (repliziert)");
        // AI-GENERATED-END
        statusLabel.setText(String.format("Runde %d   |   %s: %d HP, %d Gold, Level %d   |   Feld %d/%d, Bench %d/%d   |   Gegner %s: %d HP, %d aufm Feld   |   %s   |   %s",
                s.round(), me.name(), me.hp(), me.gold(), me.level(),
                me.board().size(), me.level(), me.bench().size(), GameEngine.BENCH_SIZE,
                op.name(), op.hp(), op.board().size(),
                turnMsg, role));

        boardPanel.setSetup(playerId, me.board(), me.bench(), op.board());
        shopPanel.removeAll();
        for (int i = 0; i < GameEngine.SHOP_SIZE; i++) {
            UnitDto u = i < me.shop().size() ? me.shop().get(i) : null;
            final int slot = i + 1;
            boolean tooExpensive = u != null && me.gold() < u.cost();
            shopPanel.add(new Slot(u, tooExpensive, "Klick: kaufen",
                    () -> act(() -> service.buy(playerId, slot))));
        }
        shopPanel.revalidate();
        shopPanel.repaint();
        setMyHalf();
    }

    // ---------- GameListener (Callbacks vom Server via JMS) ----------

    @Override
    public void onRoundStarted(int round) {
        SwingUtilities.invokeLater(() -> logArea.append("--- Runde " + round + " beginnt ---\n"));
    }

    @Override
    public void onCombatFrames(int round, List<CombatFrameDto> frames) {
        SwingUtilities.invokeLater(() -> {
            lastFrames = frames;
            combatPlayback = true;
            statusLabel.setText("Kampf wird ausgetragen ...");
            boardPanel.playFrames(frames, this::afterCombat);
        });
    }

    @Override
    public void onCombatFinished(CombatResultDto r) {
        SwingUtilities.invokeLater(() -> {
            logArea.append("\n##### KAMPF Runde " + r.round() + " #####\n");
            r.log().forEach(line -> logArea.append(line + "\n"));
            GameStateDto st = state();
            String winnerName = r.winnerId() < 0 ? "Unentschieden" :
                    (r.winnerId() == playerId ? st.self().name() : st.opponent().name());
            logArea.append(winnerName + "\n\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
        });
    }

    @Override
    public void onUnitCombined(int combinedPlayerId, String unitName, int star) {
        SwingUtilities.invokeLater(() -> {
            String playerName = combinedPlayerId == playerId ? state().self().name() : state().opponent().name();
            logArea.append("*** " + playerName + ": 3x " + unitName + " vereinigt -> "
                    + UnitDto.starLabel(unitName, star) + " ***\n");
        });
    }

    @Override
    public void onTurnChanged(int turn) {
        SwingUtilities.invokeLater(() -> refresh());
    }

    @Override
    public void onGameOver(String winnerName) {
        SwingUtilities.invokeLater(() -> logArea.append("*** SPIEL VORBEI - Gewinner: " + winnerName + " ***\n"));
    }

    // AI-GENERATED-START: Beitritts-/Verlassen-Callbacks (Praktikum 3) - 2026-12-05 CET
    @Override
    public void onPlayerJoined(int playerId, String name) {
        SwingUtilities.invokeLater(() -> {
            logArea.append("*** " + name + " ist beigetreten (Sitz " + playerId + ") ***\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
            refresh();
        });
    }

    @Override
    public void onPlayerLeft(int playerId) {
        SwingUtilities.invokeLater(() -> {
            logArea.append("*** Spieler " + playerId + " hat das Spiel verlassen - Platz frei ***\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
            refresh();
        });
    }
    // AI-GENERATED-END

    @Override
    public void onStateRefresh() {
        SwingUtilities.invokeLater(() -> {
            logArea.append("*** [Server] Zustand vom Peer-Server uebernommen (state-sync). ***\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
            refresh();
        });
    }

    // ---------- Einheiten-Karte (aus SwingMain uebernommen) ----------

    private static class Slot extends JPanel {
        private final UnitDto unit;
        private final boolean dim;

        Slot(UnitDto unit, boolean dim, String tip, Runnable onClick) {
            this.unit = unit;
            this.dim = dim;
            setOpaque(false);
            setPreferredSize(new Dimension(150, 185));
            if (unit != null) {
                setToolTipText(tip);
                setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                addMouseListener(new MouseAdapter() {
                    @Override
                    public void mouseClicked(MouseEvent e) {
                        onClick.run();
                    }
                });
            }
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w = getWidth() - 4, h = getHeight() - 4;

            if (unit == null) {
                g.setColor(new Color(128, 128, 128, 40));
                g.fillRoundRect(2, 2, w, h, 20, 20);
                g.setColor(new Color(128, 128, 128, 160));
                g.setStroke(new BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f,
                        new float[] {6f, 6f}, 0f));
                g.drawRoundRect(2, 2, w, h, 20, 20);
                g.setFont(getFont().deriveFont(Font.PLAIN, 14f));
                centered(g, "leer", getWidth() / 2, getHeight() / 2);
                g.dispose();
                return;
            }

            if (dim) g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.45f));
            Color base = COST_COLORS[Math.min(unit.cost(), COST_COLORS.length) - 1];
            g.setPaint(new GradientPaint(0, 0, base.brighter(), 0, h, base.darker()));
            g.fillRoundRect(2, 2, w, h, 20, 20);
            g.setColor(base.darker().darker());
            g.setStroke(new BasicStroke(2f));
            g.drawRoundRect(2, 2, w, h, 20, 20);

            g.setColor(new Color(255, 215, 80));
            g.fillOval(10, 10, 28, 28);
            g.setColor(Color.BLACK);
            g.setFont(getFont().deriveFont(Font.BOLD, 15f));
            centered(g, String.valueOf(unit.cost()), 24, 24);

            g.setColor(Color.WHITE);
            g.setFont(getFont().deriveFont(Font.BOLD, 16f));
            centered(g, unit.name(), getWidth() / 2, 70);
            g.setFont(getFont().deriveFont(Font.BOLD, 18f));
            centered(g, "HP  " + unit.hp(), getWidth() / 2, 108);
            centered(g, "ATK " + unit.attack(), getWidth() / 2, 132);
            centered(g, "RNG " + unit.range(), getWidth() / 2, 156);
            g.dispose();
        }

        private static void centered(Graphics2D g, String text, int cx, int cy) {
            FontMetrics fm = g.getFontMetrics();
            g.drawString(text, cx - fm.stringWidth(text) / 2, cy + (fm.getAscent() - fm.getDescent()) / 2);
        }
    }

    // ---------- Main ----------

    public static void main(String[] args) {
        // Server-Index: erstes Argument (0 oder 1), Standard 0
        int serverIndex = 0;
        if (args.length > 0) {
            try {
                serverIndex = Integer.parseInt(args[0]);
            } catch (NumberFormatException e) {
                System.err.println("Ungueltiger Server-Index: " + args[0] + " - verwende Standard 0");
            }
        }
        if (serverIndex != 0 && serverIndex != 1) serverIndex = 0;
        final int idx = serverIndex;
        final String serverId = "server-" + idx;
        final String clientId = "swing-player-" + idx;

        SwingUtilities.invokeLater(() -> {
            LocalServer server = null;
            JmsClient client = null;
            try {
                // 1) Eigenen lokalen Server starten (C-S-Queue + S-S-Replikation)
                server = new LocalServer(serverId);
                server.start();

                // 2) Client-Verbindung zum lokalen Server aufbauen
                client = new JmsClient(clientId, serverId);
                client.connect();

                // 3) Spiel beitreten: der Server vergibt den Sitzplatz
                JmsGameServiceStub service = new JmsGameServiceStub(client);
                String defaultName = "Spieler " + idx;
                String input = JOptionPane.showInputDialog(null,
                        "Wie heisst du? (Default: " + defaultName + ")",
                        "Beitritt - " + serverId, JOptionPane.QUESTION_MESSAGE);
                String name = (input == null || input.isBlank()) ? defaultName : input.trim();
                int seat = service.join(clientId, name);
                System.out.println("Beigetreten als Spieler " + seat + " auf " + serverId);

                // 4) GUI erstellen (Stub kapselt die JMS-Kommunikationsschicht)
                final LocalServer fs = server;
                final JmsClient fc = client;
                SwingJmsMain ui = new SwingJmsMain(server, client, service, seat);

                // Listener fuer Callbacks registrieren
                client.registerListener(ui);

                // Spielstand vom Server holen und GUI aktualisieren
                ui.refresh();
                ui.setVisible(true);

                // Bei Fenster-Schliessung: Platz freigeben, dann Verbindungen trennen
                ui.addWindowListener(new java.awt.event.WindowAdapter() {
                    @Override
                    public void windowClosing(java.awt.event.WindowEvent e) {
                        try { service.leave(seat); }
                        catch (Exception ex) {
                            System.err.println("leave fehlgeschlagen: " + ex.getMessage());
                        }
                        fc.close();
                        fs.close();
                    }
                });

            } catch (Exception e) {
                if (client != null) client.close();
                if (server != null) server.close();
                JOptionPane.showMessageDialog(null,
                        "Fehler beim Starten:\n" + e.getMessage() + "\n\n"
                        + "Stelle sicher, dass ActiveMQ laeuft:\n"
                        + "apache-activemq-6.4.0/bin/activemq start\n"
                        + "(Web-Konsole: http://localhost:8161/admin/)",
                        "Startfehler", JOptionPane.ERROR_MESSAGE);
                e.printStackTrace();
            }
        });
    }
}
