// AI-GENERATED-START: Bestandscode aus Basis-Commit d7ee115 (vor Branch client-server) - 2026-10-29
import java.io.Serializable;

/**
 * DTO: Einheit (wird in beide Richtungen uebertragen). row/col = Position auf dem Brett, -1 = keine.
 *
 * hp/attack sind die EFFEKTIVEN Werte (Basis x Stern-Skala), baseHp/baseAttack die
 * Werte bei 1 Stern. Beides wird uebertragen, damit die Replikation auf dem anderen
 * Server exakt identische Einheiten erzeugt: Erst wenn eine Einheit spaeter auf
 * die naechste Sternstufe aufgewertet wird (applyStar), braucht man die Basiswerte
 * zurueck - aus den effektiven Werten liesen sie sich nur rundenbehaftet ableiten.
 */
public record UnitDto(int id, String name, int cost, int hp, int attack, int range,
                      int star, int row, int col,
                      int baseHp, int baseAttack) implements Serializable {

    /** Verkaufswert: 2-Sterne zahlt 3x, 3-Sterne 9x die Kosten zurueck. */
    public int sellValue() {
        return cost * Unit.starMultiplier(star);
    }

    /** Anzeigename mit Sternen, z.B. "★ Ritter" fuer einen 2-Sterne-Ritter. */
    public static String starLabel(String name, int star) {
        return star > 1 ? "★".repeat(star - 1) + " " + name : name;
    }
}
