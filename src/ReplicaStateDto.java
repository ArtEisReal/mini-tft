import java.io.Serializable;

/**
 * Vollstaendiger, spieler-unabhaengiger Spielstand fuer die Server-Server-Replikation.
 *
 * Das ist die Nutzlast des {@link ConsitDTO}: Der Primärserver schickt nach jedem
 * Zustandsupdate den kompletten Stand an den Sekundaerverserver, dieser wendet ihn
 * an (State-basierte Replikation).
 *
 * Anders als {@link GameStateDto} (Sicht EINES Spielers, Shop des Gegners ausgeblendet)
 * enthaelt dieser DTO ALLES, was fuer identische Zustande noetig ist:
 *   - beide Spieler inklusive Shop (sonst waeren die Staende nicht identisch)
 *   - die RNG-Zustaende der UnitFactory (sonst waeren die naechsten Shop-Fuellungen
 *     nach einem Primärwechsel nicht mehr identisch)
 *   - die Sitzplatz-Markierung (joined), weil ein Spieler auch beitreten/verlassen kann
 */
public record ReplicaStateDto(
        int round,
        int turn,
        boolean gameOver,
        String winnerName,
        boolean p0Joined,
        boolean p1Joined,
        PlayerDto p0,
        PlayerDto p1,
        long rngState,
        int nextUnitId
) implements Serializable {
}
