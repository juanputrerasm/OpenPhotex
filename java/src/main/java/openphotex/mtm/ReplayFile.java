package openphotex.mtm;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * MTM2 instant replays and demos ({@code .rpl}): the engine's record of a race at 4 Hz, as text. Ports
 * {@code src/mtm/replay.ts}, which describes the layout and the blocks OpenMTM2 and Community Patch 4 add after the records.
 * Times are in 1/65536 s, distances feet, angles radians.
 */
public final class ReplayFile {
    private ReplayFile() {}

    /** Community Patch 4's penalty block: its heading line, and the most events it holds. */
    public static final String REPLAY_PENALTIES_HEADING = "penalties";
    public static final int REPLAY_PENALTIES_MAX = 4096;
    /** The most records the game's ring holds. */
    public static final int REPLAY_RING_RECORDS = 2240;
    /** The record interval: 0.25 s. */
    public static final int REPLAY_FRAME_TICKS = 0x4000;
    public static final int REPLAY_TICKS_PER_SECOND = 65536;
    /** The headings and versions of OpenMTM2's blocks. */
    public static final String REPLAY_SAMPLES_HEADING = "OpenMTM2 samples";
    public static final int REPLAY_SAMPLES_VERSION = 1;
    public static final String REPLAY_CRUSH_HEADING = "OpenMTM2 crush";
    public static final int REPLAY_CRUSH_VERSION = 1;
    public static final String REPLAY_PARTS_HEADING = "OpenMTM2 parts";
    public static final int REPLAY_PARTS_VERSION = 1;

    private static final Set<String> BLOCK_HEADINGS =
            Set.of(REPLAY_SAMPLES_HEADING, REPLAY_CRUSH_HEADING, REPLAY_PARTS_HEADING, REPLAY_PENALTIES_HEADING);

    /** A Parallel race's wall penalty: at {@code time} vehicle {@code slot}'s total became {@code totalMs}. */
    public record MtmReplayPenalty(double time, double slot, double totalMs) {}

    /** A truck's destructible parts from a moment on: bit n of each mask is its .TR2's part n. */
    public record MtmReplayParts(double time, double number, double off, double hanging) {}

    /** A top-crush car's crush from a moment on: {@code share} is 0 intact to 1 flat. */
    public record MtmReplayCrush(double time, double car, double share) {}

    /** A vehicle's pose between two records; {@code speed} is ft/s. */
    public record MtmReplaySample(
            double time, double number, double[] ipos, double[] angles, double[] steering, double[] tires, double throttle, double speed) {}

    public record MtmReplayVehicle(String truck, String driver) {}

    /**
     * A record. The fields from {@code steering} on are a vehicle's; null where the record has none.
     *
     * @param type 0 a vehicle, 1 a moving object, 2 a top-crush object
     * @param bvel velocity in body axes
     * @param angles theta (pitch), phi (roll), psi (yaw)
     * @param rates p, q, r in body axes
     * @param number the vehicle's number (0 is the player), or the object's index in the SIT's boxes
     */
    public record MtmReplayRecord(
            int type, double time, double[] ipos, double[] bvel, double[] angles, double[] rates, double number, double[] steering,
            double[] tires, Double throttle, Double brakeFront, Double brakeRear, Double course, Double damageCode, Double gear) {}

    /**
     * A replay. The last four lists, oldest first, are null when the file has none.
     *
     * @param objects where each SIT object started: x, y, z, theta, phi, psi
     */
    public record MtmReplay(
            String level, double weather, double detailLevel, List<MtmReplayVehicle> vehicles, List<double[]> objects,
            List<MtmReplayRecord> records, List<MtmReplaySample> samples, List<MtmReplayCrush> crush, List<MtmReplayParts> parts,
            List<MtmReplayPenalty> penalties) {}

    /** Each vehicle slot's penalty total in ms at {@code time}: the last event at or before it. */
    public static Map<Double, Double> replayPenaltiesAt(List<MtmReplayPenalty> penalties, double time) {
        Map<Double, Double> out = new LinkedHashMap<>();
        if (penalties != null) {
            // -0 and 0 are different Double keys.
            for (MtmReplayPenalty p : penalties) if (p.time() <= time) out.put(p.slot() + 0.0, p.totalMs());
        }
        return out;
    }

    public static MtmReplay parseMtmReplay(byte[] input) {
        return parseMtmReplay(Windows1252.decode(input));
    }

    /** Read a replay; null when it is not one (no {@code demoLevel} header). */
    public static MtmReplay parseMtmReplay(String input) {
        List<String> lines = SitFile.toLines(input).stream().map(Js::trim).toList();
        return lines.get(0).equals("demoLevel") ? new Parser(lines).parse() : null;
    }

    private static final class Parser {
        private final List<String> lines;
        private int i = 1;

        Parser(List<String> lines) {
            this.lines = lines;
        }

        private String line(int at) {
            return at < lines.size() ? lines.get(at) : "";
        }

        private String next() {
            return line(i++);
        }

        /** The value under a label line. */
        private double labelled() {
            i++;
            return Values.intOrZero(next());
        }

        private boolean more() {
            return i < lines.size();
        }

        MtmReplay parse() {
            String level = next();
            double weather = labelled();
            double vehicleCount = labelled();
            List<MtmReplayVehicle> vehicles = new ArrayList<>();
            // Both lists end with the file, whatever a damaged one counts.
            for (int v = 0; v < vehicleCount && more(); v++) vehicles.add(new MtmReplayVehicle(next(), next()));
            double detailLevel = labelled();
            i += 3; // "demoRecordPtr", its value, "demoRecordCount"
            // As the games do, exactly this many records are read; a file without a usable count is read to its end.
            double counted = Js.parseInt(next());
            double recordLimit = Js.isFinite(counted) && counted >= 0 ? counted : Double.POSITIVE_INFINITY;
            double objectCount = labelled();
            List<double[]> objects = new ArrayList<>();
            for (int o = 0; o < objectCount && more(); o++) objects.add(Values.first(Values.numbers(next()), 6, 0));

            List<MtmReplayRecord> records = new ArrayList<>();
            while (more() && records.size() < recordLimit && !BLOCK_HEADINGS.contains(line(i))) {
                if (line(i).equals("type,time")) records.add(record());
                else i++;
            }

            List<MtmReplaySample> samples = new ArrayList<>();
            List<MtmReplayCrush> crush = new ArrayList<>();
            List<MtmReplayParts> parts = new ArrayList<>();
            List<MtmReplayPenalty> penalties = new ArrayList<>();
            // The blocks, wherever they start after the records, in any order.
            while (more()) {
                String heading = next();
                if (!BLOCK_HEADINGS.contains(heading)) continue;
                if (heading.equals(REPLAY_PENALTIES_HEADING)) {
                    for (double[] v : rows(Math.min(REPLAY_PENALTIES_MAX, Values.intOrZero(next())), 3, true)) {
                        penalties.add(new MtmReplayPenalty(v[0], v[1], v[2]));
                    }
                    continue;
                }
                double version = Js.parseInt(next());
                double count = Values.intOrZero(next());
                if (heading.equals(REPLAY_SAMPLES_HEADING) && version == REPLAY_SAMPLES_VERSION) {
                    for (double[] v : rows(count, 16, false)) {
                        samples.add(new MtmReplaySample(v[0], v[1], new double[] {v[2], v[3], v[4]}, new double[] {v[5], v[6], v[7]},
                                new double[] {v[8], v[9]}, new double[] {v[10], v[11], v[12], v[13]}, v[14], v[15]));
                    }
                } else if (heading.equals(REPLAY_CRUSH_HEADING) && version == REPLAY_CRUSH_VERSION) {
                    for (double[] v : rows(count, 3, true)) crush.add(new MtmReplayCrush(v[0], v[1], Math.max(0, Math.min(1, v[2]))));
                } else if (heading.equals(REPLAY_PARTS_HEADING) && version == REPLAY_PARTS_VERSION) {
                    for (double[] v : rows(count, 4, true)) parts.add(new MtmReplayParts(v[0], v[1], Values.u16(v[2]), Values.u16(v[3])));
                }
            }
            return new MtmReplay(level, weather, detailLevel, vehicles, objects, records, orNull(samples), orNull(crush), orNull(parts),
                    orNull(penalties));
        }

        private static <T> List<T> orNull(List<T> list) {
            return list.isEmpty() ? null : list;
        }

        /** The next {@code count} lines' numbers, without the lines that hold fewer than {@code width} (or, if so asked, a bad one). */
        private List<double[]> rows(double count, int width, boolean finite) {
            List<double[]> out = new ArrayList<>();
            for (int n = 0; n < count && more(); n++) {
                double[] v = Values.numbers(next());
                if (v.length >= width && (!finite || Values.allFinite(v))) out.add(v);
            }
            return out;
        }

        private MtmReplayRecord record() {
            double[] head = Values.numbers(line(i + 1));
            i += 2;
            double type = Values.at(head, 0, Double.NaN);
            double[] ipos = new double[3];
            double[] bvel = new double[3];
            double[] angles = new double[3];
            double[] rates = new double[3];
            double number = 0;
            double[] steering = null;
            double[] tires = null;
            double[] controls = null;
            double[] state = null;
            // Fields run until the next record, so a record's length is never assumed.
            while (more() && !line(i).equals("type,time") && !BLOCK_HEADINGS.contains(line(i))) {
                String label = next();
                double[] v = Values.numbers(next());
                switch (label) {
                    case "ipos" -> ipos = Values.first(v, 3, 0);
                    case "bvel" -> bvel = Values.first(v, 3, 0);
                    case "theta,phi,psi" -> angles = Values.first(v, 3, 0);
                    case "p,q,r" -> rates = Values.first(v, 3, 0);
                    case "number" -> number = Values.at(v, 0, 0);
                    case "fsteering_angle,rsteering_angle" -> steering = Values.first(v, 2, 0);
                    case "frtire_theta,fltire_theta,rrtire_theta,rltire_theta" -> tires = Values.first(v, 4, 0);
                    case "eng_throttle,faxle_brake_pct,raxle_brake_pct,ap_cnumber" -> controls = Values.first(v, 4, 0);
                    case "damageCode,gear" -> state = Values.first(v, 2, 0);
                    default -> { }
                }
            }
            // A top-crush object (2) is kept as one: read as a vehicle it would add a truck that was never in the race.
            return new MtmReplayRecord(type == 1 || type == 2 ? (int) type : 0, Values.at(head, 1, 0), ipos, bvel, angles, rates, number,
                    steering, tires, value(controls, 0), value(controls, 1), value(controls, 2), value(controls, 3), value(state, 0), value(state, 1));
        }

        private static Double value(double[] v, int i) {
            return v == null ? null : (Double) v[i];
        }
    }

    // ---- writer

    private static String fixed(double n, int places) {
        return Js.toFixed(Js.isFinite(n) ? n : 0, places);
    }

    private static String row(double[] n, int places) {
        List<String> out = new ArrayList<>();
        for (double v : n) out.add(fixed(v, places));
        return String.join(",", out);
    }

    private static String whole(double n) {
        return Js.string(Js.round(n));
    }

    private static double orZero(Double v) {
        return v == null ? 0 : v;
    }

    private static <T> List<T> orEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }

    /** The file's text for a replay, CRLF lines as the game writes. What a vehicle's record leaves null is written as 0. */
    public static String writeMtmReplay(MtmReplay replay) {
        String recordCount = String.valueOf(replay.records().size());
        List<String> out = new ArrayList<>(List.of("demoLevel", replay.level(), "weather", Js.string(replay.weather()), "vehicleCount",
                String.valueOf(replay.vehicles().size())));
        for (MtmReplayVehicle v : replay.vehicles()) out.addAll(List.of(v.truck(), v.driver()));
        out.addAll(List.of("detailLevel", Js.string(replay.detailLevel()), "demoRecordPtr", recordCount, "demoRecordCount", recordCount,
                "Original object locations", String.valueOf(replay.objects().size())));
        for (double[] o : replay.objects()) out.add(row(o, 6));
        for (MtmReplayRecord r : replay.records()) {
            out.addAll(List.of("type,time", r.type() + "," + whole(r.time()), "ipos", row(r.ipos(), 6), "bvel", row(r.bvel(), 6),
                    "theta,phi,psi", row(r.angles(), 6), "p,q,r", row(r.rates(), 6), "number", Js.string(r.number())));
            if (r.type() != 0) continue;
            double[] pedals = {orZero(r.throttle()), orZero(r.brakeFront()), orZero(r.brakeRear())};
            out.addAll(List.of(
                    "fsteering_angle,rsteering_angle", row(r.steering() == null ? new double[2] : r.steering(), 6),
                    "frtire_theta,fltire_theta,rrtire_theta,rltire_theta", row(r.tires() == null ? new double[4] : r.tires(), 6),
                    "eng_throttle,faxle_brake_pct,raxle_brake_pct,ap_cnumber", row(pedals, 6) + "," + whole(orZero(r.course())),
                    "damageCode,gear", whole(orZero(r.damageCode())) + "," + whole(orZero(r.gear()))));
        }
        List<MtmReplayPenalty> penalties = orEmpty(replay.penalties());
        penalties = penalties.subList(0, Math.min(REPLAY_PENALTIES_MAX, penalties.size()));
        if (!penalties.isEmpty()) {
            out.addAll(List.of(REPLAY_PENALTIES_HEADING, String.valueOf(penalties.size())));
            for (MtmReplayPenalty p : penalties) out.add(whole(p.time()) + "," + whole(p.slot()) + "," + whole(p.totalMs()));
        }
        block(out, REPLAY_SAMPLES_HEADING, REPLAY_SAMPLES_VERSION, orEmpty(replay.samples()));
        for (MtmReplaySample p : orEmpty(replay.samples())) {
            out.add(String.join(",", whole(p.time()), whole(p.number()), row(p.ipos(), 3), row(p.angles(), 4), row(p.steering(), 3),
                    row(p.tires(), 3), fixed(p.throttle(), 2), fixed(p.speed(), 2)));
        }
        block(out, REPLAY_CRUSH_HEADING, REPLAY_CRUSH_VERSION, orEmpty(replay.crush()));
        for (MtmReplayCrush c : orEmpty(replay.crush())) out.add(whole(c.time()) + "," + whole(c.car()) + "," + fixed(c.share(), 4));
        block(out, REPLAY_PARTS_HEADING, REPLAY_PARTS_VERSION, orEmpty(replay.parts()));
        for (MtmReplayParts p : orEmpty(replay.parts())) {
            out.add(whole(p.time()) + "," + whole(p.number()) + "," + Values.u16(p.off()) + "," + Values.u16(p.hanging()));
        }
        return String.join("\r\n", out) + "\r\n";
    }

    private static void block(List<String> out, String heading, int version, List<?> lines) {
        if (!lines.isEmpty()) out.addAll(List.of(heading, String.valueOf(version), String.valueOf(lines.size())));
    }
}
