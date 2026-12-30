package openphotex.tv;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Powerup placements (.PUP): a count, then {@code x,y,z,type} per line. Ports {@code src/tv/pup.ts}. */
public final class TvPup {
    private TvPup() {}

    /**
     * One powerup.
     *
     * @param position editor space, {@code [x, y, altitude]}
     * @param name empty for a type the game's table does not have, as are the next two
     * @param furyName Fury3's name; empty for Hellbender
     * @param modelName its .BIN
     */
    public record Powerup(int index, double[] position, double type, String name, String furyName, String modelName) {}

    /**
     * The powerups read before anything malformed; empty for null.
     *
     * @param origin {@code "HB"} for Hellbender's scale and names, else Terminal Velocity's
     */
    public static List<Powerup> parsePowerups(byte[] bytes, double gridSize, String origin) {
        List<Powerup> powerups = new ArrayList<>();
        if (bytes == null) return powerups;
        List<String> lines = TvCoords.toDataLines(bytes);
        int i = TvText.firstLine(lines);
        double count = TvText.intAt(lines, i++);
        if (!(count >= 0 && count <= 8192)) return powerups;
        for (int n = 0; n < count && i < lines.size(); n++, i++) {
            double[] v = TvText.ints(lines.get(i));
            if (v.length < 4 || !TvText.allFinite(Arrays.copyOf(v, 4))) break;
            String name = "";
            String furyName = "";
            String model = "";
            if ("HB".equals(origin)) {
                TvTables.HbPowerup known = TvTables.hbPowerup(v[3]);
                if (known != null) {
                    name = known.name();
                    model = known.model();
                }
            } else {
                TvTables.TvPowerup known = TvTables.tvPowerup(v[3]);
                if (known != null) {
                    name = known.name();
                    furyName = known.furyName();
                    model = known.model();
                }
            }
            powerups.add(new Powerup(n, TvCoords.placementToEditor(v[0], v[1], v[2], gridSize, origin), v[3], name, furyName, model));
        }
        return powerups;
    }
}
