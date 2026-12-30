package openphotex.mtm;

import java.util.ArrayList;
import java.util.List;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * MTM2's drivers ({@code player.pro} in the game folder): text, one value a line. Ports {@code src/mtm/player-pro.ts}, which
 * lists the lines each version has.
 */
public final class PlayerPro {
    private PlayerPro() {}

    /** The version MTM2 2.00.42 writes; the reader takes 100 to this. */
    public static final int PLAYER_PRO_VERSION = 103;

    private static final int TEXTS = 7;

    public record MtmDriverPair(String text, double value) {}

    /**
     * A driver. The fields of a version the file does not have are 0, empty, or seven empty texts.
     *
     * @param extra version 103's integer
     * @param flag version 102's integer, a byte
     * @param texts version 102's seven text lines
     * @param pairs version 101's pairs
     * @param numbers the three integers before the truck
     * @param settings the last four integers: tire cut, suspension, transfer (a hypothesis) and one more
     */
    public record MtmDriver(
            String name, double extra, double flag, List<String> texts, List<MtmDriverPair> pairs, double[] numbers, String truck,
            String track, double[] settings) {}

    /** The file; {@code selected} counts from 1. */
    public record MtmPlayerPro(double version, double selected, List<MtmDriver> drivers) {}

    /** A driver as the game makes a new one. */
    public static MtmDriver newMtmDriver(String name, String truck, String track) {
        return new MtmDriver(name, 0, 0, List.of("", "", "", "", "", "", ""), List.of(), new double[3], truck, track, new double[] {1, 1, 600, 1});
    }

    public static MtmPlayerPro parseMtmPlayerPro(byte[] input) {
        return parseMtmPlayerPro(Windows1252.decode(input));
    }

    /** Read {@code player.pro}; null when the file is not one (no version line, or a version the game would refuse). */
    public static MtmPlayerPro parseMtmPlayerPro(String input) {
        Reader in = new Reader(SitFile.toLines(input));
        double version = in.integer();
        if (version < 100 || version > PLAYER_PRO_VERSION) return null;
        double count = in.integer();
        double selected = in.integer();
        List<MtmDriver> drivers = new ArrayList<>();
        for (int d = 0; d < count && in.more(); d++) {
            String name = in.text();
            double extra = version >= 103 ? in.integer() : 0;
            double flag = version >= 102 ? Js.toUint8(in.integer()) : 0;
            List<String> texts = new ArrayList<>();
            for (int t = 0; t < TEXTS; t++) texts.add(version >= 102 ? in.text() : "");
            List<MtmDriverPair> pairs = new ArrayList<>();
            double pairCount = version >= 101 ? in.integer() : 0;
            for (int p = 0; p < pairCount && in.more(); p++) pairs.add(new MtmDriverPair(in.text(), in.integer()));
            drivers.add(new MtmDriver(name, extra, flag, texts, pairs, in.integers(3), in.text(), in.text(), in.integers(4)));
        }
        return new MtmPlayerPro(version, selected == 0 ? 1 : selected, drivers);
    }

    private static final class Reader {
        private final List<String> lines;
        private int index;

        Reader(List<String> lines) {
            this.lines = lines;
        }

        boolean more() {
            return index < lines.size();
        }

        String text() {
            int i = index++;
            return i < lines.size() ? lines.get(i) : "";
        }

        double integer() {
            return Values.finiteInt(text(), 0);
        }

        double[] integers(int count) {
            double[] out = new double[count];
            for (int i = 0; i < count; i++) out[i] = integer();
            return out;
        }
    }

    /** {@link #writeMtmPlayerPro(double, List)} of a file as read. */
    public static String writeMtmPlayerPro(MtmPlayerPro pro) {
        return writeMtmPlayerPro(pro.selected(), pro.drivers());
    }

    /** The file's text, version 103, as the game writes it (CR LF lines). {@code selected} counts from 1. */
    public static String writeMtmPlayerPro(double selected, List<MtmDriver> drivers) {
        List<String> out = new ArrayList<>(List.of(String.valueOf(PLAYER_PRO_VERSION), String.valueOf(drivers.size()), Js.string(selected)));
        for (MtmDriver d : drivers) {
            out.add(d.name());
            out.add(whole(d.extra()));
            out.add(String.valueOf(Js.toUint8(d.flag())));
            for (int t = 0; t < TEXTS; t++) out.add(t < d.texts().size() ? d.texts().get(t) : "");
            out.add(String.valueOf(d.pairs().size()));
            for (MtmDriverPair p : d.pairs()) {
                out.add(p.text());
                out.add(whole(p.value()));
            }
            for (double v : d.numbers()) out.add(whole(v));
            out.add(d.truck());
            out.add(d.track());
            for (double v : d.settings()) out.add(whole(v));
        }
        return String.join("\r\n", out) + "\r\n";
    }

    private static String whole(double v) {
        return Js.string(Values.trunc(v));
    }
}
