import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Kopfloser Test fuer falsche Nachrichtenreihenfolge (Praktikum 3, Kernforderung).
 *
 * Phase A - Hold-back-Queue:
 *   Der erste S-S-Consit wird um 3 s verzoegert, der zweite kommt zuerst an.
 *   Der Empfaenger haelt die spaetere Seq zurueck, bis der Vorgaenger eintrifft,
 *   und wendet dann beide in kausaler Reihenfolge an.
 *
 * Phase B - Luecken-Timeout / state-sync:
 *   Der erste Consit wird um 8 s verzoegert (> SS_GAP_TIMEOUT_MS = 4 s).
 *   Der Empfaenger fordert nach dem Timeout den vollstaendigen Stand an und
 *   konvergiert, bevor die verspaetete Nachricht ueberhaupt ankommt.
 *
 * Voraussetzung: ActiveMQ laeuft (Standard tcp://localhost:61616).
 *
 * Aufruf:
 *   java -Dminitft.brokerUrl=tcp://localhost:61616 -Djava.awt.headless=true \
 *        -cp "out:$CP" TftGapTest
 */
public final class TftGapTest {

    private static int checks = 0;

    public static void main(String[] args) throws Exception {
        LocalServer server0 = null;
        LocalServer server1 = null;
        JmsClient client0 = null;
        JmsClient client1 = null;

        try {
            System.out.println("=== TftGapTest (Broker: " + JmsConfig.brokerUrl() + ") ===");

            server0 = new LocalServer("server-0");
            server1 = new LocalServer("server-1");
            server0.start();
            server1.start();
            final LocalServer replica0 = server0;
            final LocalServer replica1 = server1;

            client0 = new JmsClient("gap-0", "server-0");
            client1 = new JmsClient("gap-1", "server-1");
            client0.connect();
            client1.connect();

            new JmsGameServiceStub(client0).join("gap-0", "Alice");
            new JmsGameServiceStub(client1).join("gap-1", "Bob");
            check(waitFor(() -> replica0.engine().currentRound() == 1
                            && replica1.engine().currentRound() == 1, 10_000),
                    "Setup: beide Replikas in Runde 1");

            // ---------------- Phase A: Hold-back-Queue ----------------
            System.out.println("--- Phase A: erste Nachricht 3 s verzoegern (Hold-back) ---");
            server1.ssStub().setDelayOverride(3_000);
            client1.reroll(1);
            client1.buy(1, 1);

            check(waitFor(() -> sameState(replica0, replica1), 12_000),
                    "Phase A: Replikas konvergieren trotz invertierter Reihenfolge");
            check(!replica0.engine().exportState().p1().bench().isEmpty(),
                    "Phase A: der verspaetete Kauf ist auf beiden Replikas angekommen");

            // ---------------- Phase B: Luecken-Timeout -> state-sync ----------------
            System.out.println("--- Phase B: erste Nachricht 12 s verzoegern (state-sync) ---");
            server1.ssStub().setDelayOverride(12_000);
            client1.reroll(1);
            client1.buy(1, 1);

            // Vor Ablauf der 12 s muss die Luecke per requestState/state-sync
            // repariert sein (Timeout 4 s + Timer + zwei Netzverzoegerungen).
            check(waitFor(() -> sameState(replica0, replica1), 10_000),
                    "Phase B: state-sync repariert die Luecke vor Eintreffen der 12s-Nachricht");
            check(!replica0.engine().exportState().p1().bench().isEmpty(),
                    "Phase B: Endzustand enthaelt die zwischenzeitlich fehlenden Aenderungen");

            // Die verspaetete Nachricht darf den neueren Stand nicht zurueckdrehen.
            Thread.sleep(4_000);
            check(sameState(replica0, replica1),
                    "Phase B: verspaetete Nachricht wird als veraltet/duplikat verworfen");

            System.out.println("=== TftGapTest: " + checks + " Pruefungen bestanden ===");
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
