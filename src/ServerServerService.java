/**
 * Server-Server-Contract (S-S-Contract).
 *
 * Technologieunabhaengig - genau wie {@link GameService} (C-S-Contract) ohne
 * JMS- oder RMI-Abhaengigkeit. Die Uebersetzung uebernimmt auf der sendenden
 * Seite {@link SsStub}, auf der empfangenden Seite {@link SsSkeleton}; beide
 * implementieren DIESES Interface und sind damit austauschbar.
 *
 * Architektur (analog zu C-S: GUI -- GameService --> Stub ... Skeleton -- GameEngine):
 *
 *   Primärserver                                  Sekundaerversor
 *   GameEngine --(Zustand)--> SsStub  --Queue-->  SsSkeleton --(Consit)--> ReplicationManager
 *                                                  |                      |
 *                                                  +-- Events --> eigener Client-Callback
 *
 * Es gibt genau zwei Operationen:
 *   update(consit)      - der Hauptpfad: ein vollstaendiger Zustandsupdate
 *   requestState(id)    - Catch-up: "schick mir deinen aktuellen Stand", wenn eine
 *                         Luecke in der Seq-Folge nicht mehr gefuellt wird
 */
public interface ServerServerService {

    /** Uebertraegt einen Zustandsupdate (Consit) an den anderen Server. */
    void update(ConsitDTO consit);

    /**
     * Fordert den vollstaendigen Spielstand des anderen Servers an.
     *
     * @param requesterServerId der Server, der den Stand braucht (fuer das Logging
     *                          des empfangenden Servers)
     */
    void requestState(String requesterServerId);
}
