package openphotex.mtm;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;
import openphotex.OpenPhotexException;
import openphotex.internal.Bytes;
import openphotex.internal.Js;

/**
 * {@code WORLD\<stem>.CPX}, the MTM2 race-rules sidecar ("MCPX" v1.0): the checkpoint map of a new-style drag, a Parallel
 * race or a race with split checkpoints, with walls and lead-in courses. Ports {@code src/mtm/cpx.ts}, which documents the
 * layout. The byte codec only: whether a map is valid for its mode is not checked.
 *
 * <p>Positions, lengths and heights are in 1/256 ft. Numbers a caller may write are doubles; read ones are whole.
 */
public final class CpxFile {
    private CpxFile() {}

    public static final String CPX_MAGIC = "MCPX";
    public static final int CPX_HEADER = 32;
    public static final int CPX_DIRENTRY = 16;
    public static final int CPX_RULE_SIZE = 32;
    /** The record header every chunk but RULE starts with. */
    public static final int CPX_CHUNKHEAD = 8;
    public static final int CPX_BOX_STRIDE = 24;
    public static final int CPX_WALL_STRIDE = 48;
    public static final int CPX_POINT_STRIDE = 24;
    public static final int CPX_COURSE_STRIDE = 8;
    /** 100 slots of 8 copies. */
    public static final int CPX_MAX_BOXES = 800;
    public static final int CPX_MAX_WALLS = 64;
    public static final int CPX_MAX_POINTS = 8192;
    public static final int CPX_MAX_COURSES = 5;
    public static final int CPX_WALL_NAME_LEN = 32;
    public static final int CPX_UNITS_PER_FT = 256;
    /** psi is in 1/65536 of a turn. */
    public static final int CPX_PSI_UNITS = 65536;

    public static final int CPX_MODE_DRAG = 1;
    public static final int CPX_MODE_PARALLEL = 2;
    public static final int CPX_MODE_RACE = 3;
    public static final int CPX_ROLE_PRESTAGE = 1;
    public static final int CPX_ROLE_STAGE = 2;
    public static final int CPX_ROLE_LAUNCH = 3;
    public static final int CPX_ROLE_FINISH = 4;
    public static final int CPX_ROLE_GATE = 5;
    public static final int CPX_SPLIT_NONE = 0;
    public static final int CPX_SPLIT_ANY = 1;
    public static final int CPX_SPLIT_LANE = 2;
    public static final int CPX_WALL_CLOSED = 1;
    public static final int CPX_WALL_NOLINE = 2;
    public static final int CPX_COURSE_FIRST_PASS = 1;

    public record CpxRule(double mode, double laps, double timeoutMs, double penaltyMs, double rearmMs) {}

    /** A checkpoint box; {@code groundLine} is the byte as stored (bit 0 is the line) and {@code y} the height. */
    public record CpxBox(
            double slot, double role, double split, double lane, double groundLine, double psi, double x, double y, double z) {}

    /**
     * A wall as read.
     *
     * @param first its first point in the point list
     * @param side 0 none, 1 inside, 2 outside
     */
    public record CpxWall(
            String name, double first, double count, double side, double flags, double thickness, double height, boolean closed, boolean noline) {}

    /** A wall to write: a name of at most 31 characters, and {@code flags} of {@link #CPX_WALL_CLOSED} and {@link #CPX_WALL_NOLINE}. */
    public record CpxWriteWall(String name, double first, double count, double side, double flags, double thickness, double height) {
        /** A wall as read. */
        public static CpxWriteWall of(CpxWall w) {
            return new CpxWriteWall(w.name(), w.first(), w.count(), w.side(), w.flags(), w.thickness(), w.height());
        }
    }

    /** A wall's point; {@code gap} is the byte as stored (bit 0 opens the stretch after it). */
    public record CpxWallPoint(double x, double z, double baseY, double bend, double above, double gap) {}

    public record CpxCourse(double course, double flags, double thenCourse, boolean firstPassOnly) {}

    public record CpxWriteCourse(double course, double flags, double thenCourse) {
        /** A course as read. */
        public static CpxWriteCourse of(CpxCourse c) {
            return new CpxWriteCourse(c.course(), c.flags(), c.thenCourse());
        }
    }

    public record CpxChunkEntry(String id, long version, long offset, long size) {}

    /**
     * Why part of a .CPX could not be read. The first three leave nothing decoded; a chunk's code leaves its field null.
     */
    public enum CpxErrorCode {
        NOT_CPX, NEWER_MAJOR, DIRECTORY_CUT,
        NO_RULE, NO_CPBX,
        /** A chunk of an unknown version, which is the defect's value. */
        RULE_VERSION, CPBX_VERSION, WALL_VERSION, WPNT_VERSION, COUR_VERSION,
        /** A chunk that runs past the end of the file or is smaller than its fixed part. */
        RULE_CUT, CPBX_CUT, WALL_CUT, WPNT_CUT, COUR_CUT,
        WALL_WITHOUT_WPNT,
        /** A record count over the format's cap, which is the defect's value. */
        BOXES_OVER_CAP, WALLS_OVER_CAP, POINTS_OVER_CAP, COURSES_OVER_CAP,
        /** A record size below the format's, or more records than the chunk holds. */
        BOX_LIST_CUT, WALL_LIST_CUT, POINT_LIST_CUT, COURSE_LIST_CUT
    }

    /** A defect; {@code chunk} is null for the header and directory, {@code value} where the code has no number. */
    public record CpxDefect(CpxErrorCode code, String chunk, Long value, String message) {}

    /**
     * A parsed .CPX. A part that is absent or unusable is null, its stride 0.
     *
     * @param directory every entry in file order, unknown ids and duplicates included
     */
    public record Cpx(
            int major, int minor, long headerSize, List<CpxChunkEntry> directory, CpxRule rule, List<CpxBox> boxes, int boxStride,
            List<CpxWall> walls, int wallStride, List<CpxWallPoint> points, int pointStride, List<CpxCourse> courses, int courseStride,
            List<CpxDefect> errors) {}

    /** What {@link #writeCpx} writes. {@code walls}, {@code points} and {@code courses} may be null; points need a wall. */
    public record CpxWriteInput(
            CpxRule rule, List<CpxBox> boxes, List<CpxWriteWall> walls, List<CpxWallPoint> points, List<CpxWriteCourse> courses) {}

    public static boolean isCpx(byte[] bytes) {
        return WtrFile.startsWith(bytes, 0, CPX_MAGIC);
    }

    // ---- reader

    /**
     * Read a .CPX. What cannot be read is listed in {@code errors} and its part is null; a defect in one chunk does not stop the
     * others being read. The first entry of an id is that chunk, and record sizes come from the file.
     */
    public static Cpx readCpx(byte[] bytes) {
        return new Reader(bytes).read();
    }

    private record Records<T>(List<T> list, int stride) {}

    private static final class Reader {
        private final byte[] b;
        private final List<CpxChunkEntry> directory = new ArrayList<>();
        private final Map<String, CpxChunkEntry> first = new HashMap<>();
        private final List<CpxDefect> errors = new ArrayList<>();

        Reader(byte[] bytes) {
            this.b = bytes;
        }

        private void fail(CpxErrorCode code, String chunk, Long value, String message) {
            errors.add(new CpxDefect(code, chunk, value, "CPX: " + message));
        }

        private String id(long at) {
            return "" + (char) Bytes.u8(b, at) + (char) Bytes.u8(b, at + 1) + (char) Bytes.u8(b, at + 2) + (char) Bytes.u8(b, at + 3);
        }

        private Cpx nothing(int major, int minor, long headerSize) {
            return new Cpx(major, minor, headerSize, directory, null, null, 0, null, 0, null, 0, null, 0, errors);
        }

        Cpx read() {
            if (b.length < CPX_HEADER || !isCpx(b)) {
                fail(CpxErrorCode.NOT_CPX, null, null, "not an MCPX file");
                return nothing(0, 0, 0);
            }
            int major = Bytes.u16(b, 4);
            int minor = Bytes.u16(b, 6);
            if (major > 1) {
                fail(CpxErrorCode.NEWER_MAJOR, null, (long) major, "major version " + major + " needs a newer reader");
                return nothing(major, minor, 0);
            }
            long headerSize = Bytes.u32(b, 8);
            long count = Bytes.u32(b, 12);
            if (headerSize < CPX_HEADER || headerSize > b.length || count > (b.length - headerSize) / CPX_DIRENTRY) {
                fail(CpxErrorCode.DIRECTORY_CUT, null, null, "the chunk directory does not fit the file");
                return nothing(major, minor, headerSize);
            }
            for (int i = 0; i < count; i++) {
                long e = headerSize + (long) i * CPX_DIRENTRY;
                CpxChunkEntry entry = new CpxChunkEntry(id(e), Bytes.u32(b, e + 4), Bytes.u32(b, e + 8), Bytes.u32(b, e + 12));
                directory.add(entry);
                first.putIfAbsent(entry.id(), entry);
            }
            if (!first.containsKey("RULE")) fail(CpxErrorCode.NO_RULE, null, null, "no RULE chunk");
            if (!first.containsKey("CPBX")) fail(CpxErrorCode.NO_CPBX, null, null, "no CPBX chunk");

            CpxChunkEntry ruleChunk = usable("RULE", CPX_RULE_SIZE);
            CpxRule rule = ruleChunk == null ? null : rule(ruleChunk.offset());
            Records<CpxBox> boxes = records(usable("CPBX", CPX_CHUNKHEAD), CPX_MAX_BOXES, CPX_BOX_STRIDE, CpxErrorCode.BOXES_OVER_CAP,
                    CpxErrorCode.BOX_LIST_CUT, "checkpoint boxes", this::box);
            if (first.containsKey("WALL") && !first.containsKey("WPNT")) {
                fail(CpxErrorCode.WALL_WITHOUT_WPNT, "WALL", null, "a WALL chunk without a WPNT chunk");
            }
            CpxChunkEntry wallChunk = usable("WALL", CPX_CHUNKHEAD);
            CpxChunkEntry pointChunk = usable("WPNT", CPX_CHUNKHEAD);
            Records<CpxWall> walls = records(wallChunk, CPX_MAX_WALLS, CPX_WALL_STRIDE, CpxErrorCode.WALLS_OVER_CAP,
                    CpxErrorCode.WALL_LIST_CUT, "walls", this::wall);
            Records<CpxWallPoint> points = records(pointChunk, CPX_MAX_POINTS, CPX_POINT_STRIDE, CpxErrorCode.POINTS_OVER_CAP,
                    CpxErrorCode.POINT_LIST_CUT, "wall points", this::point);
            Records<CpxCourse> courses = records(usable("COUR", CPX_CHUNKHEAD), CPX_MAX_COURSES, CPX_COURSE_STRIDE,
                    CpxErrorCode.COURSES_OVER_CAP, CpxErrorCode.COURSE_LIST_CUT, "lead-in courses", this::course);
            return new Cpx(major, minor, headerSize, directory, rule, boxes.list(), boxes.stride(), walls.list(), walls.stride(),
                    points.list(), points.stride(), courses.list(), courses.stride(), errors);
        }

        /** The chunk when it is version 1 and lies inside the file, at least {@code min} bytes long; else null. */
        private CpxChunkEntry usable(String id, int min) {
            CpxChunkEntry e = first.get(id);
            if (e == null) return null;
            if (e.version() != 1) {
                fail(CpxErrorCode.valueOf(id + "_VERSION"), id, e.version(), id + " chunk version " + e.version() + " is not readable");
                return null;
            }
            if (e.offset() > b.length || e.size() > b.length - e.offset() || e.size() < min) {
                fail(CpxErrorCode.valueOf(id + "_CUT"), id, null, "the " + id + " chunk runs past the end of the file or is too small");
                return null;
            }
            return e;
        }

        /** A chunk's records, or a null list. */
        private <T> Records<T> records(
                CpxChunkEntry e, int cap, int minStride, CpxErrorCode over, CpxErrorCode cut, String what, IntFunction<T> read) {
            if (e == null) return new Records<>(null, 0);
            long n = Bytes.u32(b, e.offset());
            int stride = Bytes.u16(b, e.offset() + 4);
            if (n > cap) {
                fail(over, e.id(), n, n + " " + what + ", more than the " + cap + " the format allows");
                return new Records<>(null, 0);
            }
            if (stride < minStride || n > (e.size() - CPX_CHUNKHEAD) / stride) {
                fail(cut, e.id(), null, "the " + e.id() + " records do not fit their chunk");
                return new Records<>(null, 0);
            }
            List<T> list = new ArrayList<>();
            for (int i = 0; i < n; i++) list.add(read.apply((int) e.offset() + CPX_CHUNKHEAD + i * stride));
            return new Records<>(list, stride);
        }

        private CpxRule rule(long o) {
            return new CpxRule(Bytes.u16(b, o), Bytes.u16(b, o + 2), Bytes.u32(b, o + 4), Bytes.u32(b, o + 8), Bytes.u32(b, o + 12));
        }

        private CpxBox box(int r) {
            return new CpxBox(Bytes.u16(b, r), Bytes.u8(b, r + 2), Bytes.u8(b, r + 3), Bytes.u8(b, r + 4), Bytes.u8(b, r + 5),
                    Bytes.u16(b, r + 6), Bytes.i32(b, r + 8), Bytes.i32(b, r + 12), Bytes.i32(b, r + 16));
        }

        private CpxWall wall(int r) {
            StringBuilder name = new StringBuilder();
            // 31 bytes: the 32nd is always the terminator.
            for (int k = 0; k < CPX_WALL_NAME_LEN - 1 && b[r + k] != 0; k++) name.append((char) Bytes.u8(b, r + k));
            int flags = Bytes.u8(b, r + 39);
            return new CpxWall(name.toString(), Bytes.u32(b, r + 32), Bytes.u16(b, r + 36), Bytes.u8(b, r + 38), flags, Bytes.i32(b, r + 40),
                    Bytes.i32(b, r + 44), (flags & CPX_WALL_CLOSED) != 0, (flags & CPX_WALL_NOLINE) != 0);
        }

        private CpxWallPoint point(int r) {
            return new CpxWallPoint(Bytes.i32(b, r), Bytes.i32(b, r + 4), Bytes.i32(b, r + 8), Bytes.i32(b, r + 12), Bytes.i32(b, r + 16),
                    Bytes.u8(b, r + 20));
        }

        private CpxCourse course(int r) {
            int flags = Bytes.u8(b, r + 1);
            return new CpxCourse(Bytes.u8(b, r), flags, Bytes.u8(b, r + 2), (flags & CPX_COURSE_FIRST_PASS) != 0);
        }
    }

    // ---- writer

    private static OpenPhotexException bad(String what) {
        return OpenPhotexException.range("CPX: " + what);
    }

    private static void checkCount(int count, int max, String what) {
        if (count > max) throw bad(count + " " + what + " (at most " + max + ")");
    }

    /**
     * Write a .CPX exactly as Traxx 1.8.2 lays one out: RULE, CPBX, then WALL and WPNT when there are walls, then COUR when there
     * are courses. The records are written as given: the caller sorts, ranks and validates them.
     *
     * @throws OpenPhotexException (code {@code RangeError}) for what the file cannot hold
     */
    public static byte[] writeCpx(CpxWriteInput input) {
        List<CpxBox> boxes = input.boxes();
        List<CpxWriteWall> walls = input.walls() == null ? List.of() : input.walls();
        List<CpxWallPoint> points = walls.isEmpty() || input.points() == null ? List.of() : input.points();
        List<CpxWriteCourse> courses = input.courses() == null ? List.of() : input.courses();
        checkCount(boxes.size(), CPX_MAX_BOXES, "checkpoint boxes");
        checkCount(walls.size(), CPX_MAX_WALLS, "walls");
        checkCount(points.size(), CPX_MAX_POINTS, "wall points");
        checkCount(courses.size(), CPX_MAX_COURSES, "lead-in courses");

        int chunks = (walls.isEmpty() ? 2 : 4) + (courses.isEmpty() ? 0 : 1);
        int ruleAt = CPX_HEADER + chunks * CPX_DIRENTRY;
        int boxesAt = ruleAt + CPX_RULE_SIZE;
        int wallsAt = boxesAt + CPX_CHUNKHEAD + boxes.size() * CPX_BOX_STRIDE;
        int pointsAt = wallsAt + CPX_CHUNKHEAD + walls.size() * CPX_WALL_STRIDE;
        int coursesAt = walls.isEmpty() ? wallsAt : pointsAt + CPX_CHUNKHEAD + points.size() * CPX_POINT_STRIDE;
        int total = courses.isEmpty() ? coursesAt : coursesAt + CPX_CHUNKHEAD + courses.size() * CPX_COURSE_STRIDE;

        Writer out = new Writer(new byte[total]);
        WtrFile.putText(out.b, 0, CPX_MAGIC);
        Bytes.putU16(out.b, 4, 1);
        Bytes.putI32(out.b, 8, CPX_HEADER);
        Bytes.putI32(out.b, 12, chunks);
        WtrFile.putChunk(out.b, CPX_HEADER, "RULE", ruleAt, CPX_RULE_SIZE);
        CpxRule r = input.rule();
        out.u16(ruleAt, r.mode(), "mode");
        out.u16(ruleAt + 2, r.laps(), "laps");
        out.w32(ruleAt + 4, r.timeoutMs(), "time-out");
        out.w32(ruleAt + 8, r.penaltyMs(), "wall penalty");
        out.w32(ruleAt + 12, r.rearmMs(), "re-arm time");

        out.head(1, "CPBX", boxesAt, boxes.size(), CPX_BOX_STRIDE);
        for (int i = 0; i < boxes.size(); i++) {
            CpxBox c = boxes.get(i);
            int o = boxesAt + CPX_CHUNKHEAD + i * CPX_BOX_STRIDE;
            String what = "checkpoint box " + (i + 1);
            out.u16(o, c.slot(), what + " slot");
            out.u8(o + 2, c.role(), what + " role");
            out.u8(o + 3, c.split(), what + " split");
            out.u8(o + 4, c.lane(), what + " lane");
            out.u8(o + 5, c.groundLine(), what + " ground line");
            out.u16(o + 6, c.psi(), what + " psi");
            out.w32(o + 8, c.x(), what + " x");
            out.w32(o + 12, c.y(), what + " y");
            out.w32(o + 16, c.z(), what + " z");
        }
        if (!walls.isEmpty()) {
            out.head(2, "WALL", wallsAt, walls.size(), CPX_WALL_STRIDE);
            for (int i = 0; i < walls.size(); i++) out.wall(wallsAt + CPX_CHUNKHEAD + i * CPX_WALL_STRIDE, walls.get(i), "wall " + (i + 1));
            out.head(3, "WPNT", pointsAt, points.size(), CPX_POINT_STRIDE);
            for (int i = 0; i < points.size(); i++) {
                CpxWallPoint p = points.get(i);
                int o = pointsAt + CPX_CHUNKHEAD + i * CPX_POINT_STRIDE;
                String what = "wall point " + (i + 1);
                out.w32(o, p.x(), what + " x");
                out.w32(o + 4, p.z(), what + " z");
                out.w32(o + 8, p.baseY(), what + " base y");
                out.w32(o + 12, p.bend(), what + " bend");
                out.w32(o + 16, p.above(), what + " above");
                out.u8(o + 20, p.gap(), what + " gap");
            }
        }
        if (!courses.isEmpty()) {
            out.head(chunks - 1, "COUR", coursesAt, courses.size(), CPX_COURSE_STRIDE);
            for (int i = 0; i < courses.size(); i++) {
                CpxWriteCourse c = courses.get(i);
                int o = coursesAt + CPX_CHUNKHEAD + i * CPX_COURSE_STRIDE;
                String what = "lead-in " + (i + 1);
                out.u8(o, c.course(), what + " course");
                out.u8(o + 1, c.flags(), what + " flags");
                out.u8(o + 2, c.thenCourse(), what + " then course");
            }
        }
        return out.b;
    }

    private record Writer(byte[] b) {
        void u8(int at, double v, String what) {
            if (!Values.isWhole(v, 0, 255)) throw bad(what + " " + Js.string(v) + " is not 0..255");
            b[at] = (byte) (int) v;
        }

        void u16(int at, double v, String what) {
            if (!Values.isWhole(v, 0, 65535)) throw bad(what + " " + Js.string(v) + " is not 0..65535");
            Bytes.putU16(b, at, (int) v);
        }

        /** A signed or an unsigned value, stored as its 32 bits. */
        void w32(int at, double v, String what) {
            if (!Values.isWhole(v, Integer.MIN_VALUE, 0xFFFFFFFFL)) throw bad(what + " " + Js.string(v) + " does not fit 32 bits");
            Bytes.putI32(b, at, Js.toInt32(v));
        }

        /** Directory entry {@code index} and the record header of a chunk. */
        void head(int index, String id, int at, int count, int stride) {
            WtrFile.putChunk(b, CPX_HEADER + index * CPX_DIRENTRY, id, at, CPX_CHUNKHEAD + count * stride);
            Bytes.putI32(b, at, count);
            Bytes.putU16(b, at + 4, stride);
        }

        void wall(int at, CpxWriteWall w, String what) {
            String name = w.name();
            if (name.length() > CPX_WALL_NAME_LEN - 1) throw bad(what + " name \"" + name + "\" is longer than 31 characters");
            for (int k = 0; k < name.length(); k++) {
                char c = name.charAt(k);
                if (c == 0 || c > 255) throw bad(what + " name \"" + name + "\" has a character the file cannot hold");
                b[at + k] = (byte) c;
            }
            w32(at + 32, w.first(), what + " first point");
            if (w.first() < 0) throw bad(what + " first point " + Js.string(w.first()) + " is negative");
            u16(at + 36, w.count(), what + " point count");
            u8(at + 38, w.side(), what + " side");
            u8(at + 39, w.flags(), what + " flags");
            w32(at + 40, w.thickness(), what + " thickness");
            w32(at + 44, w.height(), what + " height");
        }
    }
}
