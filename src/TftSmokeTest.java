import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Kopfloser End-to-End-Smoke-Test fuer Praktikum 3 (ohne GUI).
 *
 * Prueft den kompletten Pfad aus dem Demo-Skript:
 *   Join (Sitzvergabe) -> Spielstart auf beiden Replikas -> identischer Zustand
 *   -> Spielbefehl (Replikation) -> Ready/Kampf/Rundenwechsel -> Leave/Spielende.
 *
 * Voraussetzung: ActiveMQ laeuft (Standard tcp://localhost:61616).
 *
 * Aufruf:
 *   javac -cp "$CP" -d out src/*.java
 *   java -Dminitft.brokerUrl=tcp://localhost:61616 -Djava.awt.headless=true \
 *        -cp "out:$CP" TftSmokeTest
 */
public final class TftSmokeTest {

    private static int checks = 0;

    public static void main(String[] args) throws Exception {
        LocalServer server0 = null;
        LocalServer server1 = null;
        JmsClient client0 = null;
        JmsClient client1 = null;

        try {
            System.out.println("=== TftSmokeTest (Broker: " + JmsConfig.brokerUrl() + ") ===");

            server0 = new LocalServer("server-0");
            server1 = new LocalServer("server-1");
            server0.start();
            server1.start();
            final LocalServer replica0 = server0;
            final LocalServer replica1 = server1;

            client0 = new JmsClient("smoke-0", "server-0");
            client1 = new JmsClient("smoke-1", "server-1");
            client0.connect();
            client1.connect();

            JmsGameServiceStub service0 = new JmsGameServiceStub(client0);
            JmsGameServiceStub service1 = new JmsGameServiceStub(client1);

            // 1) Join und Sitzvergabe
            int seat0 = service0.join("smoke-0", "Alice");
            int seat1 = service1.join("smoke-1", "Bob");
            check(seat0 == 0, "Join Spieler 0 bekommt Sitz 0 (war " + seat0 + ")");
            check(seat1 == 1, "Join Spieler 1 bekommt Sitz 1 (war " + seat1 + ")");

            // 2) Spielstart auf beiden Replikas
            check(waitFor(() -> replica0.engine().currentRound() == 1
                            && replica1.engine().currentRound() == 1, 10_000),
                    "beide Replikas starten Runde 1");
            check(sameState(replica0, replica1),
                    "Zustand nach Start identisch (inkl. RNG/Shop)");

            // 3) Replikation eines normalen Zuges (Spieler 1 ist in Runde 1 am Zug)
            int turn = replica0.engine().exportState().turn();
            check(turn == 1, "Runde 1 beginnt mit Spieler 1 (turn=" + turn + ")");

            client1.reroll(1);
            client1.buy(1, 1);
            check(waitFor(() -> sameState(replica0, replica1)
                            && !replica0.engine().exportState().p1().bench().isEmpty(), 10_000),
                    "Reroll+Kauf wird auf beide Replikas identisch angewendet");

            // 4) Ready -> Kampf -> Rundenwechsel (synchron im JMS-Pfad)
            client1.ready(1);
            check(waitFor(() -> replica0.engine().exportState().turn() == 0, 5_000),
                    "Ready von Spieler 1 wechselt den Zug zu Spieler 0");

            client0.ready(0);
            check(waitFor(() -> replica0.engine().currentRound() == 2
                            && replica1.engine().currentRound() == 2, 10_000),
                    "beide Ready loesen Kampf und Runde 2 aus");
            check(sameState(replica0, replica1),
                    "Zustand nach Kampf/Rundenwechsel identisch");

            // 5) Leave beendet das laufende Spiel auf beiden Replikas
            client0.leave(0);
            check(waitFor(() -> replica0.engine().exportState().gameOver()
                            && replica1.engine().exportState().gameOver(), 10_000),
                    "Leave beendet das Spiel auf beiden Replikas");
            check("Bob".equals(replica0.engine().exportState().winnerName())
                            && "Bob".equals(replica1.engine().exportState().winnerName()),
                    "beide Replikas kennen denselben Gewinner (Bob)");

            System.out.println("=== TftSmokeTest: " + checks + " Pruefungen bestanden ===");
        } finally {
            closeQuietly(client0);
            closeQuietly(client1);
            closeQuietly(server1);
            closeQuietly(server0);
        }
    }

    private static boolean sameState(LocalServer a, LocalServer b) {
        return a.engine().exportState().equals(b.engine().exportState());
    }

    private static boolean waitFor(BooleanSupplier condition, long timeoutMs)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) return true;
            Thread.sleep(50);
        }
        return condition.getAsBoolean();
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            System.err.println("  FAIL: " + message);
            throw new AssertionError(message);
        }
        checks++;
        System.out.println("  OK: " + message);
    }

    private static void closeQuietly(JmsClient client) {
        if (client != null) client.close();
    }

    private static void closeQuietly(LocalServer server) {
        if (server != null) server.close();
    }
}
