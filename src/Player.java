import java.util.ArrayList;
import java.util.List;

/** Domaenenklasse: ein Spieler mit Leben, Gold, Level, Feld, Bench und Shop. */
public class Player {
    public final int id;
    /**
     * Anzeigename. Nicht final, weil der Spieler erst beim join() seinen Namen
     * bekommt (der Platz existiert vorher als "offener" Sitzplatz).
     */
    public String name;
    /** Ist dieser Sitzplatz gerade belegt? Nein = noch niemand beigetreten/abgemeldet. */
    public boolean joined;
    public int hp = 30;
    public int gold = 5;
    /** Wie viele Einheiten gleichzeitig auf dem Feld stehen duerfen. */
    public int level = GameEngine.START_LEVEL;
    public boolean ready;
    /** Feld-Einheiten (platziert, row/col gesetzt). */
    public final List<Unit> board = new ArrayList<>();
    /** Bench (gewartet; row/col = -1). */
    public final List<Unit> bench = new ArrayList<>();
    public final List<Unit> shop = new ArrayList<>();

    public Player(int id, String name) {
        this.id = id;
        // Leere Sitze haben noch keinen Namen - Platzhalter fuer DTO/JSON.
        this.name = (name == null || name.isBlank()) ? ("Spieler " + id) : name;
    }

    /** Der Gegner sieht deinen Shop nicht (hideShop = true). */
    public PlayerDto toDto(boolean hideShop) {
        return new PlayerDto(id, name, hp, gold, level, ready,
                board.stream().map(Unit::toDto).toList(),
                bench.stream().map(Unit::toDto).toList(),
                hideShop ? List.of() : shop.stream().map(Unit::toDto).toList());
    }

    /**
     * Setzt alle Spielwerte auf den Neustart zurueck (Name bleibt erhalten).
     * Wird beim Beitreten des Spielers und beim Start eines neuen Spiels gebraucht.
     */
    public void resetStats(String newName) {
        if (newName != null && !newName.isBlank()) {
            this.name = newName;
        }
        this.hp = 30;
        this.gold = 5;
        this.level = GameEngine.START_LEVEL;
        this.ready = false;
        this.board.clear();
        this.bench.clear();
        this.shop.clear();
    }

    /**
     * Uebertraegt einen uebertragenen Spielerzustand (Replikation) auf dieses Objekt.
     * Vollstaendiger Austausch inklusive Shop, damit beide Replikas identisch sind.
     */
    public void applyDto(PlayerDto dto, boolean joined) {
        this.name = dto.name();
        this.hp = dto.hp();
        this.gold = dto.gold();
        this.level = dto.level();
        this.ready = dto.ready();
        this.joined = joined;
        this.board.clear();
        dto.board().forEach(u -> this.board.add(Unit.fromDto(u)));
        this.bench.clear();
        dto.bench().forEach(u -> this.bench.add(Unit.fromDto(u)));
        this.shop.clear();
        dto.shop().forEach(u -> this.shop.add(Unit.fromDto(u)));
    }
}
