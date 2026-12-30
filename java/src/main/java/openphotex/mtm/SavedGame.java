package openphotex.mtm;

import java.util.ArrayList;
import java.util.List;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * Monster Truck Madness 2's saved game ({@code *.mtm}): a race in progress, a few lines of text and then a whole SIT. Ports
 * {@code src/mtm/saved-game.ts}, which lists the lines and what Community Patch 4 adds.
 */
public final class SavedGame {
    private SavedGame() {}

    public static final String MTM2_SAVED_GAME_HEADER = "MonsterTruckMadness 2.00";
    public static final String MTM2_SAVED_GAME_SI3 = "@si3 ";
    public static final String MTM2_SAVED_GAME_CPX = "*** CPX Race State ***";

    /**
     * One truck: its catalogue name and Garage setup.
     *
     * @param tireCut 0, 1, 2: shallow, medium, deep
     * @param suspension 0, 1, 2: soft, medium, hard
     * @param transfer the transfer slider, 0..2000
     */
    public record Mtm2SavedTruck(String file, double tireCut, double suspension, double transfer) {}

    /** A truck's {@code .CPX} race state. */
    public record CpxTruckState(double penaltyMs, double course) {}

    /**
     * A saved game.
     *
     * @param sit the situation, a SIT's text (read it with {@link SitFile#parseMtmSit})
     * @param si3 a .SI3 track's situation file name, or null
     * @param cpxState a truck each in saved vehicle order, or null
     */
    public record Mtm2SavedGame(
            String playerTruck, double raceIndex, double laps, List<Mtm2SavedTruck> trucks, double weather, String sit, String si3,
            List<CpxTruckState> cpxState) {}

    private static String whole(double v) {
        return Js.string(Values.trunc(Js.orZero(v)));
    }

    /**
     * A saved game's bytes, CR LF line ends; {@code sit} is appended as given (its own line ends made CR LF).
     *
     * @throws OpenPhotexException (code {@code RangeError}) for a character windows-1252 cannot hold
     */
    public static byte[] writeMtm2SavedGame(Mtm2SavedGame game) {
        List<String> lines = new ArrayList<>(List.of(MTM2_SAVED_GAME_HEADER, game.playerTruck(), whole(game.raceIndex()), whole(game.laps()),
                String.valueOf(game.trucks().size())));
        for (Mtm2SavedTruck t : game.trucks()) lines.addAll(List.of(t.file(), whole(t.tireCut()), whole(t.suspension()), whole(t.transfer())));
        lines.add(whole(game.weather()));
        if (game.si3() != null && !game.si3().isEmpty()) lines.add(MTM2_SAVED_GAME_SI3 + game.si3());
        String sit = String.join("\n", SitFile.toLines(game.sit()));
        lines.add(sit.endsWith("\n") ? sit.substring(0, sit.length() - 1) : sit);
        if (game.cpxState() != null) {
            lines.add(MTM2_SAVED_GAME_CPX);
            lines.add(String.valueOf(game.cpxState().size()));
            for (CpxTruckState t : game.cpxState()) lines.add(whole(t.penaltyMs()) + "," + whole(t.course()));
        }
        String text = (String.join("\n", lines) + "\n").replace("\n", "\r\n");
        int bad = Windows1252.firstUnencodable(text);
        if (bad >= 0) throw OpenPhotexException.range("\"" + text.charAt(bad) + "\" cannot be written in a saved game.");
        return Windows1252.encode(text);
    }

    public static Mtm2SavedGame parseMtm2SavedGame(byte[] input) {
        return parseMtm2SavedGame(Windows1252.decode(input));
    }

    /**
     * Read a saved game.
     *
     * @throws OpenPhotexException (code {@code Error}) when the first line is not the version line, as the game refuses it
     */
    public static Mtm2SavedGame parseMtm2SavedGame(String input) {
        Reader in = new Reader(SitFile.toLines(input));
        String header = in.lines.get(0);
        if (!Js.trim(header).equals(MTM2_SAVED_GAME_HEADER)) {
            throw OpenPhotexException.error("Invalid saved game version string (" + header + ")");
        }
        String playerTruck = in.text();
        double raceIndex = in.integer();
        double laps = in.integer();
        double count = Math.min(64, in.integer());
        List<Mtm2SavedTruck> trucks = new ArrayList<>();
        for (int i = 0; i < count; i++) trucks.add(new Mtm2SavedTruck(in.text(), in.integer(), in.integer(), in.integer()));
        double weather = in.integer();
        String si3 = in.peek().startsWith(MTM2_SAVED_GAME_SI3) ? in.text() : "";
        si3 = Js.trim(si3.substring(Math.min(MTM2_SAVED_GAME_SI3.length(), si3.length())));
        List<String> rest = in.lines.subList(Math.min(in.at, in.lines.size()), in.lines.size());
        int block = rest.stream().map(Js::trim).toList().indexOf(MTM2_SAVED_GAME_CPX);
        List<CpxTruckState> cpxState = null;
        if (block >= 0) {
            cpxState = new ArrayList<>();
            double n = Math.min(64, block + 1 < rest.size() ? Values.intOrZero(rest.get(block + 1)) : 0);
            for (int k = 0; k < n; k++) {
                String[] v = (block + 2 + k < rest.size() ? rest.get(block + 2 + k) : "").split(",", -1);
                cpxState.add(new CpxTruckState(Values.intOrZero(v[0]), v.length > 1 ? Values.intOrZero(v[1]) : 0));
            }
        }
        String sit = block >= 0 ? String.join("\n", rest.subList(0, block)) + "\n" : String.join("\n", rest);
        return new Mtm2SavedGame(playerTruck, raceIndex, laps, trucks, weather, sit, si3.isEmpty() ? null : si3, cpxState);
    }

    private static final class Reader {
        final List<String> lines;
        int at = 1;

        Reader(List<String> lines) {
            this.lines = lines;
        }

        String peek() {
            return at < lines.size() ? lines.get(at) : "";
        }

        String text() {
            String line = Js.trim(peek());
            at++;
            return line;
        }

        double integer() {
            return Values.intOrZero(text());
        }
    }
}
