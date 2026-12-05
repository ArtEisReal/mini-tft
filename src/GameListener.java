// AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
import java.util.List;
// AI-GENERATED-END

/**
 * Server -> Client Schnittstelle (Callbacks, Richtung 2).
 * Design Pattern: Observer.
 * 
 * Dieses Interface ist technologieunabhaengig (kein RMI, kein RemoteException).
 * Es wird sowohl von der lokalen Variante, dem RMI-Proxy als auch vom JMS-Client verwendet.
 */
public interface GameListener {
    void onRoundStarted(int round);

    // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
    /** Frames des positionsbasierten Kampfes – der Client kann sie als Animation abspielen. */
    // AI-GENERATED-END
    void onCombatFrames(int round, List<CombatFrameDto> frames);

    // AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
    /** Drei gleiche Einheiten wurden zur naechsten Sternstufe vereinigt. */
    // AI-GENERATED-END
    void onUnitCombined(int playerId, String unitName, int star);

    void onCombatFinished(CombatResultDto result);

    /** Der Zug ist an einem anderen Spieler. */
    void onTurnChanged(int turn);

    void onGameOver(String winnerName);

    /**
     * Ein Spieler ist dem Spiel beigetreten.
     * Default-Methode, damit bestehende Listener (RMI/lokal) unveraendert bleiben.
     */
    default void onPlayerJoined(int playerId, String name) {}

    /**
     * Ein Spieler hat das Spiel verlassen. Der Platz ist frei.
     * Default-Methode, damit bestehende Listener (RMI/lokal) unveraendert bleiben.
     */
    default void onPlayerLeft(int playerId) {}

    /**
     * Der Server hat den Spielzustand von einem anderen Server uebernommen
     * (Consit mit op = "state-sync", z.B. nach einer Luecke in der Seq-Folge).
     * Clients sollen ihren Zustand neu laden.
     * Default-Methode, damit bestehende Listener (RMI/lokal) unveraendert bleiben.
     */
    default void onStateRefresh() {}
}
