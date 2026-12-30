package openphotex.mtm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import openphotex.Windows1252;
import openphotex.internal.Js;
import openphotex.pod.PodPaths;
import openphotex.terrain.TerrainHeight;

/**
 * The MTM-family scene script ({@code .SIT}, {@code .SI2}, {@code .SI3}), its level file ({@code .LVL}) and texture lists
 * ({@code .TEX}, {@code .TTY}): Monster Truck Madness 1 and 2, and CART Precision Racing. Ports {@code src/mtm/sit.ts}.
 *
 * <p>Numbers read from text are doubles, integers included: the files may hold any value. A nullable component is null
 * where the file has no such line. {@code position}, {@code start} and {@code end} are editor space
 * ({@link #sitWorldTriplet}); components named {@code ...Ft} are feet as the game loader keeps them
 * ({@link #sitFeetTriplet}). Every {@code double[]} of a position, colour or rate has three values.
 */
public final class SitFile {
    private SitFile() {}

    // ---- constants

    /** Community Patch 3 box types: a static light, and a mover with no train sound, horn or light. */
    public static final int BOX_LIGHT = 12;
    public static final int BOX_MOVING = 13;
    /** Community Patch 4: a fog volume. */
    public static final int BOX_FOG = 14;

    private static final int BOXTYPE_CRUSH = 98;
    private static final int BOXTYPE_RAMP = 99;

    /** The {@code L} block's header line with 13 fields, and the older one with 12. */
    public static final String SIT_LIGHT_HEADER = "Llight rad,hgt,r,g,b,glow,glowRad,coneLen,coneRim,coneBase,bright,aimOff,allWx";
    public static final String SIT_LIGHT_HEADER_12 = "Llight rad,hgt,r,g,b,glow,glowRad,coneLen,coneRim,coneBase,bright,aimOff";
    /** The {@code F} block's header line, exactly as Traxx writes it. */
    public static final String SIT_FOG_HEADER = "Ffog w,l,h,base,vis,r,g,b,half,edge,top,maxOp,wmask,round,wisp,wsize,wspd,bot";
    /** The modern ramp block's header line (Community Patch 4), its values' range and what a missing one means. */
    public static final String SIT_MODERN_RAMP_HEADER = "Mramp front,centre,rear";
    public static final int SIT_MODERN_RAMP_MIN = 0;
    public static final int SIT_MODERN_RAMP_MAX = 300;
    public static final int SIT_MODERN_RAMP_DEFAULT = 100;

    /** The situation file extensions: retail, Community Patch 3 and 4, and track format version 6. */
    public static final List<String> MTM2_SITUATION_EXTENSIONS = List.of("SIT", "SI2", "SI3");

    static final String RECORD_DELIMITER = "*********************************************";

    // ---- records

    /** The game a SIT belongs to; see {@link #detectSitOrigin}. */
    public enum SitOrigin { MTM1, MTM2, CPR }

    /**
     * A placement.
     *
     * @param modelName normalized, empty when the record gives a size
     * @param type the box type; 99 for a ramp, 98 for a top-crush part
     * @param checkpointSequence pass order among the checkpoints (type 6) of the Boxes section, else -1
     * @param bvel velocity in ft/s as written
     * @param rates the {@code p,q,r} line
     * @param sizeFt full length, width and height as written, unrounded
     * @param priority drawn only when at most the game's detailLevel; null means 0
     * @param hitSound the sound when something hits it; null for NULL.WAV
     * @param loopSound its own looping sound; null for NULL.WAV
     * @param light the {@code L} block as the engine reads it, or its defaults; type 12 only
     * @param lightFields the {@code L} data line field by field, on any box that has one
     * @param fog the {@code F} block as the engine reads it, or its defaults; type 14 only
     * @param fogFields the {@code F} data line field by field, on any box that has one
     * @param modernRamp a ramp's {@code M} block: launch percents at its front, centre and rear
     * @param crushGroup which top-crush record a part came from
     * @param crushRole {@code body} or {@code cab}, for a top-crush part
     */
    public record SitBox(
            double[] position, double theta, double phi, double psi, double length, double width, double height, String modelName,
            double mass, double type, double flags, int checkpointSequence, double[] bvel, double[] rates, double[] positionFt,
            double[] sizeFt, Double priority, String hitSound, String loopSound, SitLight light, double[] lightFields, SitFog fog,
            double[] fogFields, double[] modernRamp, Integer crushGroup, String crushRole) {}

    /**
     * A Community Patch 3 track light, in feet unless noted.
     *
     * @param rad the lit pool's radius on the ground
     * @param hgt the lamp head's height above the box's origin
     * @param glow 0 no visible source, 1 a glow sprite, 2 glow and cone
     * @param bright 0.25 to 3.75 in steps of 0.25; 1 is a truck headlight
     * @param aimOff how far along the box's facing the pool lands
     * @param allWx non-zero draws the glow and cone in every weather
     */
    public record SitLight(
            double rad, double hgt, double[] color, double glow, double glowRad, double coneLen, double coneRim, double coneBase,
            double bright, double aimOff, double allWx) {}

    /**
     * A Community Patch 4 fog volume, in feet unless noted: {@code w} (X) by {@code l} (Z) by {@code h}.
     *
     * @param base the floor above the box's origin
     * @param vis distance to about 95% opaque
     * @param half density halves every so many feet upward; 0 is uniform
     * @param edge softening of the sides ({@code top} and {@code bot} of the top and bottom)
     * @param maxOp opacity cap, 0..1
     * @param wmask one bit per weather, 511 all nine
     * @param round 0 a rectangle .. 1 an ellipse
     * @param wisp strength of the drifting wisps, 0..1, {@code wsize} feet wide, moving at {@code wspd} ft/s
     */
    public record SitFog(
            double w, double l, double h, double base, double vis, double[] color, double half, double edge, double top, double maxOp,
            double wmask, double round, double wisp, double wsize, double wspd, double bot) {}

    /**
     * A straight of a course.
     *
     * @param trackWidth as stored, 64 when the {@code &} line is absent
     * @param trackWidthFt the same with the game's default, 32
     */
    public record SitCourseSegment(
            double[] start, double[] end, double speedLimit, double trackWidth, double[] startFt, double[] endFt, double ctype,
            double cspeedType, double cdecPoint, double cspeed, double lastEntry, double trackWidthFt) {}

    /** A course. {@code slot} is an extended course's {@code [Course N]} slot, 0..3, else null. */
    public record SitCourse(List<SitCourseSegment> segments, double direction, Integer slot) {}

    /**
     * A vehicle.
     *
     * @param playerSlot true for the "Your Truck (Not used anymore)" slot, else null
     * @param courseToFollow 0 the primary course, 1..4 the extended ones
     * @param state motion and race state; null where the record has no {@code bvel} line (MTM1, CPR)
     */
    public record SitTruck(
            double[] position, double theta, double phi, double psi, String name, Boolean playerSlot, double[] positionFt,
            Double courseToFollow, SitTruckState state) {}

    /**
     * A truck record's live lines (MONSTER.EXE 0x4c0360), as read and as {@link Mtm2LevelWriter} writes them. Times are
     * seconds, positions and speeds feet. For writing, a null array takes the value of a truck at rest.
     *
     * @param frontAxle angle and steering angle
     * @param frontOnGround the tires' on-ground flags, right then left; -1 and 1 at rest
     * @param gear 0 reverse .. 4 first
     * @param cnumber the course segment the autopilot follows
     * @param apControl speed control, course control, last error
     * @param damageCode the 32-bit crash damage code; null when the record has no such line (a level's own SIT)
     * @param heli timer, theta, phi, psi
     * @param lapTimes up to 20 laps' times
     * @param checkpointTimes each lap's up to 20 checkpoint times
     */
    public record SitTruckState(
            double[] bvel, double[] rates, double[] frontAxle, double[] rearAxle, double[] frontOnGround, double[] rearOnGround,
            double gear, double autopilot, double cnumber, double[] apControl, Long damageCode, double[] heli, double[] heliPos,
            double segments, double laps, double staged, double bonusLaps, double finished, double nextCheckpoint, double totalRaceTime,
            double fastestLap, double dragTimer, double[] lapTimes, double[][] checkpointTimes) {}

    /** The arena. {@code placed} is false for the older form, which gives a model only. */
    public record SitArena(String modelName, double x, double y, double sx, double sy, boolean placed) {}

    /**
     * A top-crush car as MONSTER.EXE reads it (0x551660): the body at {@code positionFt}, the cab at {@code position2Ft}.
     * Either both models are named, or both full sizes are given; the other pair is empty or null.
     */
    public record SitTopCrush(
            double[] positionFt, double[] position2Ft, double theta, double phi, double psi, String modelName, String cabModelName,
            double[] sizeFt, double[] size2Ft, double mass, double[] bvel, double[] rates) {}

    /** The Cylinders section: its declared count and its lines as written. No engine uses them. */
    public record SitCylinders(double count, List<String> lines) {}

    /**
     * A parsed SIT. Names in the header are as written.
     *
     * @param lvlName the level file, normalized
     * @param sonicTrack the engine's hidden hard-track switch: the fly-by line reads {@code Sonic}
     * @param raceTimes the race clock, the moment of GO and the drag timer, seconds
     * @param logoBmp the track's picture
     * @param mapBmp its overhead map
     * @param dragParTime a drag strip's par time, seconds
     * @param trackTypeCode see {@link #sitTrackTypeName}
     * @param redbookTrack MTM1 and CPR: the CD audio track
     * @param ambientSound MTM2 only, as {@code trackLength} (feet) and {@code weatherMask}
     * @param boxes ramps, then boxes, then top-crush parts, in file order
     * @param backdropModelNames null when the file has no Backdrop section
     * @param viewState a saved race-state line, carried over as written; also {@code controlFlags} and {@code stageFlags}
     * @param warnings what does not add up, such as a section declaring more records than it holds
     */
    public record MtmSit(
            SitOrigin origin, String lvlName, int lineCount, String trackName, String flyBy, boolean sonicTrack, double[] raceTimes,
            String localeName, String logoBmp, String mapBmp, String descriptionTxt, String announcerWav, Double dragParTime,
            Double trackTypeCode, Double redbookTrack, Double ambientSound, Double trackLength, Double weatherMask, List<SitBox> boxes,
            SitCourse primaryCourse, List<SitCourse> extendedCourses, List<SitTopCrush> topCrush, SitArena arena,
            List<String> backdropModelNames, List<SitTruck> trucks, SitCylinders cylinders, String longitudeLatitude, String viewState,
            String controlFlags, String stageFlags, Double backdropType, List<String> warnings) {}

    /**
     * An MTM-family level file. {@code rawName}, {@code clrName}, {@code actName}, {@code texName}, the sky and
     * {@code lteName} are normalized; the other names are as written.
     *
     * @param levelType 4 is an old MTM level; every stock MTM2 level has 0
     * @param skyRawName null when the line is not a .RAW or is NULL
     * @param waterHeight MTM2 only: the raw value after the {@code !waterHeight} label
     */
    public record MtmLvl(
            int lineCount, double levelType, String textName, String rawName, String clrName, String actName, String texName,
            String zeroRawName, String pupName, String aniName, String tdfName, String skyRawName, String skyActName, String defName,
            String navName, String musicName, String fogName, String lteName, double[] sunVector, Double shadowIntensity,
            double[] sunPosition, Double sunIntensity, Double levelValue, Double waterHeight) {}

    /** A .TTY entry: a texture's surface type ({@code value / 100}) and depth ({@code value % 100}). */
    public record TtyEntry(String name, double value, double type, double depth) {
        public static TtyEntry of(String name, double value) {
            return new TtyEntry(name, value, Math.floor(value / 100), value % 100);
        }
    }

    // ---- light, fog and ramp blocks

    private static final double[] LIGHT_DEFAULTS = {64, 8, 1, 1, 1, 0, 6, 125, 10, 3.5, 1, 0, 0};
    private static final double[] FOG_DEFAULTS = {0, 0, 0, 0, 300, 0.75, 0.78, 0.82, 8, 20, 5, 1, 511, 0, 0, 40, 3, 0};
    private static final int FOG_WMASK = 12;
    private static final double[][] FOG_RANGES = {
        {0, 100000}, {0, 100000}, {0, 100000}, {-10000, 10000}, {1, 100000}, {0, 1}, {0, 1}, {0, 1},
        {0, 100000}, {0, 100000}, {0, 100000}, {0, 1}, null, {0, 1}, {0, 1}, {1, 100000}, {0, 100000}, null,
    };
    private static final Pattern MODERN_RAMP_VALUE = Pattern.compile("^[ \t]*([-+]?[0-9]+)");

    private static double trunc(double v) {
        return v < 0 ? Math.ceil(v) : Math.floor(v);
    }

    /**
     * The {@code L} block's data line as the engine reads it: missing or unreadable fields keep their defaults, surplus ones
     * are ignored. Null gives the defaults.
     */
    public static SitLight parseSitLight(String line) {
        double[] v = LIGHT_DEFAULTS.clone();
        String[] parts = line == null ? new String[0] : split(line);
        for (int i = 0; i < Math.min(parts.length, v.length); i++) {
            double n = Js.parseFloat(parts[i]);
            if (Js.isFinite(n)) v[i] = n;
        }
        return new SitLight(Math.min(4095, Math.max(0, v[0])), v[1], new double[] {v[2], v[3], v[4]}, trunc(v[5]), v[6], v[7], v[8], v[9],
                Math.min(3.75, Math.max(0.25, Js.round(v[10] * 4) / 4)), v[11], trunc(v[12]));
    }

    /** The {@code F} block's data line, read as tolerantly as {@link #parseSitLight} and clamped as Traxx clamps it. */
    public static SitFog parseSitFog(String line) {
        double[] v = FOG_DEFAULTS.clone();
        String[] parts = line == null ? new String[0] : split(line);
        for (int i = 0; i < Math.min(parts.length, v.length); i++) {
            double n = i == FOG_WMASK ? Js.parseInt(parts[i]) : Js.parseFloat(parts[i]);
            if (Js.isFinite(n)) v[i] = n;
        }
        for (int i = 0; i < v.length; i++) {
            double[] range = FOG_RANGES[i];
            if (range != null) v[i] = Math.min(range[1], Math.max(range[0], v[i]));
        }
        return new SitFog(v[0], v[1], v[2], v[3], v[4], new double[] {v[5], v[6], v[7]}, v[8], v[9], v[10], v[11], v[12], v[13], v[14],
                v[15], v[16], v[17]);
    }

    /** The {@code F} block's data line as Traxx writes it: C's {@code %f} for every field but {@code wmask}. */
    public static String formatSitFogLine(SitFog fog) {
        double[] c = fog.color();
        return singles(fog.w(), fog.l(), fog.h(), fog.base(), fog.vis(), c[0], c[1], c[2], fog.half(), fog.edge(), fog.top(), fog.maxOp())
                + "," + Js.string(trunc(fog.wmask())) + ","
                + singles(fog.round(), fog.wisp(), fog.wsize(), fog.wspd(), fog.bot());
    }

    private static String singles(double... values) {
        List<String> out = new ArrayList<>();
        for (double v : values) out.add(Js.toFixed(Js.fround(v), 6));
        return String.join(",", out);
    }

    /** The line after {@link #SIT_MODERN_RAMP_HEADER}: {@code 150} is 150, 100, 100 and {@code 999,-5,50} is 300, 0, 50. */
    public static double[] parseSitModernRamp(String line) {
        String[] fields = split(line);
        double[] out = new double[3];
        for (int i = 0; i < 3; i++) {
            Matcher m = MODERN_RAMP_VALUE.matcher(i < fields.length ? fields[i] : "");
            out[i] = m.find() ? Math.min(SIT_MODERN_RAMP_MAX, Math.max(SIT_MODERN_RAMP_MIN, Js.number(m.group(1)))) : SIT_MODERN_RAMP_DEFAULT;
        }
        return out;
    }

    // ---- origin and names

    private static final List<String> CPR_SIT_MARKERS = List.of("^currentPitStop", "@ap.guy2follow,ap.lineOffset,ap.place,ap.pit", "*** VARLOW ***");
    private static final List<String> MTM2_SIT_MARKERS = List.of("!ambient sound,track length,weather mask", "!stadiumFlag,x,z,sx,sz,stadiumModelName");
    private static final Map<Double, String> MTM_TRACK_TYPES = Map.of(0.0, "FREE ROAM", 1.0, "DRAG", 2.0, "CIRCUIT", 3.0, "RALLY", 4.0, "RUMBLE");
    private static final Map<Double, String> CPR_TRACK_TYPES = Map.of(4.0, "ROAD", 5.0, "SPEEDWAY", 6.0, "SHORT OVAL", 7.0, "STREET");
    private static final Pattern SITUATION = Pattern.compile("\\.(SIT|SI2|SI3)\\z", Pattern.CASE_INSENSITIVE);

    /**
     * Which game a SIT came from. The files do not say; each family's stock SITs carry marker lines the others lack. A
     * {@code .SI2} or {@code .SI3} title settles it as MTM2.
     */
    public static SitOrigin detectSitOrigin(List<String> lines, String sitTitle) {
        String extension = mtm2SituationExtension(sitTitle);
        if (extension != null && !extension.equals("SIT")) return SitOrigin.MTM2;
        Set<String> set = new HashSet<>();
        for (String line : lines) set.add(Js.trim(line));
        if (CPR_SIT_MARKERS.stream().anyMatch(set::contains)) return SitOrigin.CPR;
        return MTM2_SIT_MARKERS.stream().anyMatch(set::contains) ? SitOrigin.MTM2 : SitOrigin.MTM1;
    }

    /** The name of a "Track Race Type" code, which means different things in CPR; {@code UNKNOWN} for any other. */
    public static String sitTrackTypeName(double code, SitOrigin origin) {
        // -0 and 0 are different Double keys.
        return (origin == SitOrigin.CPR ? CPR_TRACK_TYPES : MTM_TRACK_TYPES).getOrDefault(code + 0.0, "UNKNOWN");
    }

    /** The situation extension of an entry name ({@code SIT}, {@code SI2} or {@code SI3}), or null. */
    public static String mtm2SituationExtension(String name) {
        Matcher m = SITUATION.matcher(name);
        return m.find() ? Js.upper(m.group(1)) : null;
    }

    /** True for a track format version 6 situation file. */
    public static boolean isMtm2V6Situation(String name) {
        return "SI3".equals(mtm2SituationExtension(name));
    }

    // ---- positions

    /** {@link #sitFeetTriplet(String, double)} in the retail world of 8192 ft. */
    public static double[] sitFeetTriplet(String value) {
        return sitFeetTriplet(value, 8192);
    }

    /**
     * A SIT triplet as the game's loader keeps it (MONSTER.EXE 0x4e0970): feet, a negative x or z wrapped by
     * {@code +worldFt}, y untouched. Fewer than three values give zeros.
     */
    public static double[] sitFeetTriplet(String value, double worldFt) {
        String[] parts = split(value);
        if (parts.length < 3) return new double[3];
        double x = finite(Js.parseFloat(parts[0]));
        double z = finite(Js.parseFloat(parts[2]));
        return new double[] {x < 0 ? x + worldFt : x, finite(Js.parseFloat(parts[1])), z < 0 ? z + worldFt : z};
    }

    /** A SIT triplet {@code x,altitude,z} in editor space: x, z at 2 units per foot (negatives wrapped by 16384), then 2 ft height steps. */
    public static double[] sitWorldTriplet(String value) {
        String[] parts = split(value);
        if (parts.length < 3) return new double[3];
        double x = finite(2 * Js.parseFloat(parts[0]));
        double y = finite(2 * Js.parseFloat(parts[2]));
        return new double[] {x < 0 ? x + 16384 : x, y < 0 ? y + 16384 : y, finite(Js.parseFloat(parts[1]) / TerrainHeight.LEGACY_ALTITUDE_DIVISOR)};
    }

    private static double finite(double v) {
        return Js.isFinite(v) ? v : 0;
    }

    // ---- .SIT

    public static MtmSit parseMtmSit(byte[] input, String sitTitle) {
        return parseMtmSit(input, sitTitle, 8192);
    }

    public static MtmSit parseMtmSit(String input, String sitTitle) {
        return parseMtmSit(input, sitTitle, 8192);
    }

    public static MtmSit parseMtmSit(byte[] input, String sitTitle, double worldFt) {
        return parseMtmSit(Windows1252.decode(input), sitTitle, worldFt);
    }

    /**
     * Parse a SIT of any of the three games.
     *
     * @param sitTitle the file's name, whose extension can settle the origin; may be empty
     * @param worldFt the world a negative x or z wraps into: 8192, or {@code 32 * worldCells} for a {@code .SI3} track
     */
    public static MtmSit parseMtmSit(String input, String sitTitle, double worldFt) {
        return new Parser(toLines(input), worldFt).parse(sitTitle);
    }

    private static final class Parser {
        final List<String> lines;
        final int size;
        final double worldFt;

        Parser(List<String> lines, double worldFt) {
            this.lines = lines;
            this.size = lines.size();
            this.worldFt = worldFt;
        }

        /** The line at {@code i}, or null past the end. */
        String line(int i) {
            return i < size ? lines.get(i) : null;
        }

        int find(String value) {
            return lines.indexOf(value);
        }

        int findPrefix(String prefix, int from, int to) {
            for (int i = from; i < Math.min(to, size); i++) if (lines.get(i).startsWith(prefix)) return i;
            return -1;
        }

        int nextBlock(int from) {
            return findPrefix("********", from, size);
        }

        /** The trimmed line after {@code label}, or null. */
        String header(String label) {
            int at = find(label);
            return at >= 0 && at + 1 < size ? Js.trim(lines.get(at + 1)) : null;
        }

        String headerOrNull(String label) {
            String value = header(label);
            return value == null || value.isEmpty() ? null : value;
        }

        Double headerInt(String label) {
            String value = header(label);
            return value == null ? null : (Double) parseLeadingInt(value);
        }

        MtmSit parse(String sitTitle) {
            String flyBy = header("Track Fly-By .AVI file");
            Double trackType = headerInt("Track Race Type");
            boolean par = trackType != null && trackType == 1 && flyBy != null && flyBy.matches("[0-9]+(\\.[0-9]+)?");
            double[] raceTimes = null;
            for (int i = 0; i < size; i++) {
                if (!Js.trim(lines.get(i)).startsWith("$racetime")) continue;
                if (i + 1 < size) raceTimes = parseFloatTriplet(lines.get(i + 1));
                break;
            }
            Double ambientSound = null;
            Double trackLength = null;
            Double weatherMask = null;
            String ambient = header("!ambient sound,track length,weather mask");
            String[] parts = ambient == null ? new String[0] : split(ambient);
            if (parts.length >= 3) {
                ambientSound = parseLeadingInt(parts[0]);
                double length = Js.parseFloat(parts[1]);
                trackLength = Js.isFinite(length) ? length : null;
                weatherMask = parseLeadingInt(parts[2]);
            }
            int backdrop = find("*** Backdrop ***");
            Double backdropType = backdrop >= 0 && backdrop + 2 < size ? (Double) parseLeadingInt(lines.get(backdrop + 2)) : null;

            List<String> warnings = new ArrayList<>();
            List<SitBox> boxes = new ArrayList<>();
            List<SitTopCrush> topCrush = new ArrayList<>();
            boxSection("*** Ramps ***", boxes, true, warnings);
            boxSection("*** Boxes ***", boxes, false, warnings);
            topCrushSection(boxes, topCrush);
            List<SitCourse> extended = new ArrayList<>();
            SitCourse primary = courses(extended);
            return new MtmSit(detectSitOrigin(lines, sitTitle), PodPaths.normalizePodPath(lines.get(0)), size, header("!Race Track Name"), flyBy,
                    "Sonic".equals(flyBy), raceTimes, header("Race Track Locale"), headerOrNull("Track Logo .BMP file"),
                    headerOrNull("Track Map .BMP file"), headerOrNull("Track Description .TXT file"), headerOrNull("Track Announcer .WAV file"),
                    par ? (Double) Js.number(flyBy) : null, trackType, headerInt("@Redbook Audio Track"), ambientSound, trackLength, weatherMask,
                    boxes, primary, extended, topCrush, arena(), backdrop(), trucks(), cylinders(), header("Track Longtitude, Latitude"),
                    header("viewmode,spotd,spotp,spoth,zoom"), header("controlflag, autoShift, autoStage, bothStaged, bothStagedPrev"),
                    header("stageComFlag, bonusLapFlag"), backdropType, warnings);
        }

        /*
          Only the records before the next section header are read. The engine trusts the count line and runs on into the
          next section; such a file is reported here.
        */
        void boxSection(String sectionHeader, List<SitBox> boxes, boolean isRamp, List<String> warnings) {
            int section = find(sectionHeader);
            if (section < 0 || section + 1 >= size) return;
            double count = parseLeadingInt(lines.get(section + 1));
            int present = 0;
            for (int i = section + 2; i < size && !isSectionHeader(lines.get(i)); i++) if (lines.get(i).startsWith("********")) present++;
            if (present != count) {
                warnings.add((isRamp ? "Ramp" : "Box") + " count " + Js.string(count) + " and real " + (isRamp ? "ramp" : "object") + " count " + present
                        + " doesn't match");
            }
            int cursor = section + 2;
            int checkpoints = 0;
            for (int i = 0; i < Math.min(count, present); i++) {
                cursor = nextBlock(cursor);
                if (cursor < 0) return;
                SitBox box = box(cursor, isRamp, checkpoints);
                if (box.checkpointSequence() >= 0) checkpoints++;
                boxes.add(box);
                cursor++;
            }
        }

        /** The line after the first one in {@code [from, to)} that starts with {@code prefix}; the value may lie past {@code to}. */
        String value(String prefix, int from, int to) {
            int at = findPrefix(prefix, from, to);
            return at < 0 ? null : line(at + 1);
        }

        SitBox box(int start, boolean isRamp, int checkpoint) {
            int next = nextBlock(start + 1);
            int end = next >= 0 ? next : size;

            String ipos = value("ipos", start, end);
            double[] position = ipos == null ? new double[3] : sitWorldTriplet(ipos);
            double[] positionFt = ipos == null ? null : sitFeetTriplet(ipos, worldFt);
            String angleLine = value("theta,phi,psi", start, end);
            double[] angles = angleLine == null ? new double[3] : parseFloatTriplet(angleLine);
            String model = value("model", start, end);
            String sizeLine = value("length,width,height", start, end);
            double[] sizeFt = sizeLine == null ? null : parseFloatTriplet(sizeLine);
            double[] size = sizeFt == null ? new double[] {64, 64, 64} : sizeFt;

            double type = isRamp ? BOXTYPE_RAMP : 0;
            double flags = 0;
            String typeLine = isRamp ? null : value("!type,flags", start, end);
            if (typeLine != null) {
                String[] parts = split(typeLine);
                type = parseLeadingInt(parts[0]);
                flags = parseLeadingInt(part(parts, 1));
            }
            String priority = value("priority", start, end);
            String mass = value("mass", start, end);

            int sound = findPrefix("@sound effect entries", start, end);
            String hitSound = sound < 0 ? null : soundName(line(sound + 1));
            String loopSound = sound < 0 ? null : soundName(line(sound + 2));

            int lightAt = findPrefix("Llight", start, end);
            int fogAt = findPrefix("Ffog", start, end);

            int ratesAt = findPrefix("p,q,r", start, end);
            double[] rates = ratesAt >= 0 && ratesAt + 1 < end ? parseFloatTriplet(lines.get(ratesAt + 1)) : null;
            // The engine peeks one character after p,q,r: 'M' is a modern ramp's block.
            double[] modernRamp = isRamp && ratesAt >= 0 && ratesAt + 2 < end && lines.get(ratesAt + 2).startsWith("M")
                    ? parseSitModernRamp(ratesAt + 3 < end ? lines.get(ratesAt + 3) : "") : null;
            String bvel = value("bvel", start, end);

            return new SitBox(position, angles[0], angles[1], angles[2], Js.round(size[0]), Js.round(size[1]), Js.round(size[2]),
                    model == null ? "" : PodPaths.normalizePodPath(model), mass == null ? 0 : parseLeadingFloat(mass), type, flags,
                    !isRamp && type == 6 ? checkpoint : -1, bvel == null ? null : parseFloatTriplet(bvel), rates, positionFt, sizeFt,
                    priority == null ? null : (Double) parseLeadingInt(priority), hitSound, loopSound,
                    type == BOX_LIGHT ? parseSitLight(lightAt < 0 ? null : line(lightAt + 1)) : null,
                    lightAt >= 0 && lightAt + 1 < end ? parseFloats(lines.get(lightAt + 1)) : null,
                    type == BOX_FOG ? parseSitFog(fogAt < 0 ? null : line(fogAt + 1)) : null,
                    fogAt >= 0 && fogAt + 1 < end ? parseFloats(lines.get(fogAt + 1)) : null, modernRamp, null, null);
        }

        /*
          The cars a truck flattens. The engine reads a record by position (0x551660): label and value lines after the
          delimiter, ipos, ipos2, the angles, then modelName and cabModelName (when the label is exactly "modelName") or two
          size lines, then mass, bvel and p,q,r. Each car also gives two boxes, its body and its cab.
        */
        void topCrushSection(List<SitBox> boxes, List<SitTopCrush> cars) {
            int section = find("*** Top Crush ***");
            if (section < 0 || section + 1 >= size) return;
            double count = parseLeadingInt(lines.get(section + 1));
            int sectionEnd = find("*** Course ***");
            int limit = sectionEnd > section ? sectionEnd : size;
            int cursor = section + 2;
            for (int i = 0; i < count; i++) {
                int start = nextBlock(cursor);
                if (start < 0 || start >= limit) return;
                int next = nextBlock(start + 1);
                int end = Math.min(limit, next >= 0 ? next : limit);
                cursor = end;
                String ipos = labelled("ipos", start, end);
                if (ipos == null || ipos.isEmpty()) continue;
                String second = labelled("ipos2", start, end);
                String ipos2 = second == null ? ipos : second;
                double[] angles = parseFloatTriplet(orElse(labelled("theta,phi,psi", start, end), ""));
                boolean modelForm = start + 7 < end && Js.trim(lines.get(start + 7)).equals("modelName");
                SitTopCrush car = new SitTopCrush(sitFeetTriplet(ipos, worldFt), sitFeetTriplet(ipos2, worldFt), angles[0], angles[1], angles[2],
                        modelForm ? crushModel(crushValue(3, start, end)) : "", modelForm ? crushModel(crushValue(4, start, end)) : "",
                        modelForm ? null : parseFloatTriplet(crushValue(3, start, end)),
                        modelForm ? null : parseFloatTriplet(crushValue(4, start, end)), parseLeadingFloat(crushValue(5, start, end)),
                        parseFloatTriplet(crushValue(6, start, end)), parseFloatTriplet(crushValue(7, start, end)));
                cars.add(car);
                boxes.add(crushPart(car, ipos, car.positionFt(), car.sizeFt(), labelled("modelName", start, end), i, "body"));
                boxes.add(crushPart(car, ipos2, car.position2Ft(), car.size2Ft(), labelled("cabModelName", start, end), i, "cab"));
            }
        }

        /** The trimmed line after the exact label {@code label} of a top-crush record, or null. */
        String labelled(String label, int start, int end) {
            for (int k = start + 1; k < end - 1; k++) if (Js.trim(lines.get(k)).equals(label)) return Js.trim(lines.get(k + 1));
            return null;
        }

        /** The {@code k}-th value line of a top-crush record, empty (which reads as zeros) past its end. */
        String crushValue(int k, int start, int end) {
            int at = start + 2 + 2 * k;
            return at < end ? Js.trim(lines.get(at)) : "";
        }

        SitCourse courses(List<SitCourse> extended) {
            int section = find("*** Course ***");
            if (section < 0 || section + 2 >= size) return null;
            SitCourse primary = new SitCourse(new ArrayList<>(), courseDirection(section + 2), null);
            courseBlocks(section + 3, parseLeadingInt(lines.get(section + 2)), primary.segments());
            int at = find("@*********** Extended Course Definitions *************");
            if (at < 0 || at + 1 >= size) return primary;
            double count = Math.min(4, parseLeadingInt(lines.get(at + 1)));
            int cursor = at + 2;
            for (int i = 0; i < count && cursor < size; i++) {
                SitCourse course = new SitCourse(new ArrayList<>(), courseDirection(cursor + 1), i);
                cursor = courseBlocks(cursor + 2, parseLeadingInt(line(cursor + 1)), course.segments());
                if (!course.segments().isEmpty()) extended.add(course);
            }
            return primary;
        }

        double courseDirection(int at) {
            return at < size ? parseLeadingInt(part(split(lines.get(at)), 1)) : 0;
        }

        /** Read {@code count} segments, then return the index of the next {@code [Course N]} header, or the end. */
        int courseBlocks(int from, double count, List<SitCourseSegment> segments) {
            int cursor = from;
            for (int i = 0; i < count; i++) {
                cursor = nextBlock(cursor);
                if (cursor < 0) return size;
                int next = nextBlock(cursor + 1);
                segments.add(segment(cursor, next < 0 ? size : next));
                cursor++;
            }
            while (cursor < size && !lines.get(cursor).startsWith("[Course ")) cursor++;
            return cursor;
        }

        /** The line after a label, when both are inside the segment: the {@code &} line is optional, and the next one's is not ours. */
        String segmentValue(String label, int start, int end) {
            int at = findPrefix(label, start, end);
            return at >= 0 && at + 1 < end ? lines.get(at + 1) : null;
        }

        SitCourseSegment segment(int start, int end) {
            String[] types = split(orElse(segmentValue("ctype,cspeed_type", start, end), ""));
            String from = orElse(segmentValue("cstart", start, end), "");
            String to = orElse(segmentValue("cend", start, end), "");
            String[] speeds = split(orElse(segmentValue("cdec_point,cspeed,lastentry", start, end), ""));
            String limitLine = segmentValue("&cSpeedLimit,cTrackWidth", start, end);
            String[] limits = split(orElse(limitLine, ""));
            String width = part(limits, 1);
            return new SitCourseSegment(sitWorldTriplet(from), sitWorldTriplet(to), parseLeadingFloat(limits[0]),
                    width == null ? 64 : parseLeadingFloat(width), sitFeetTriplet(from, worldFt), sitFeetTriplet(to, worldFt),
                    parseLeadingInt(types[0]), parseLeadingInt(part(types, 1)), parseLeadingFloat(speeds[0]), parseLeadingFloat(part(speeds, 1)),
                    parseLeadingInt(part(speeds, 2)), width == null ? 32 : parseLeadingFloat(width));
        }

        SitCylinders cylinders() {
            int section = find("*** Cylinders ***");
            if (section < 0 || section + 1 >= size) return null;
            int end = section + 2;
            while (end < size && !lines.get(end).startsWith("*** ")) end++;
            return new SitCylinders(parseLeadingInt(lines.get(section + 1)), section + 2 < end ? List.copyOf(lines.subList(section + 2, end)) : List.of());
        }

        /** The arena, in the MTM2 form (flag, x, z, sx, sz, model) or the older one (flag, model). A flag of 0 means none. */
        SitArena arena() {
            int section = find("*** Stadium ***");
            if (section < 0 || section + 2 >= size) return null;
            String header = Js.trim(lines.get(section + 1));
            String[] f = split(lines.get(section + 2));
            if (parseLeadingInt(f[0]) == 0) return null;
            boolean placed = header.startsWith("!stadiumFlag");
            if (!placed && !header.startsWith("stadiumFlag")) return null;
            String modelName = PodPaths.normalizePodPath(part(f, placed ? 5 : 1));
            if (modelName.isEmpty()) return null;
            return placed
                    ? new SitArena(modelName, parseLeadingInt(f[1]), parseLeadingInt(f[2]), parseLeadingInt(f[3]), parseLeadingInt(f[4]), true)
                    : new SitArena(modelName, 0, 0, 0, 0, false);
        }

        List<String> backdrop() {
            int section = find("*** Backdrop ***");
            if (section < 0 || section + 4 >= size) return null;
            String countLine = lines.get(section + 2);
            int comma = countLine.indexOf(',');
            double count = comma < 0 ? 0 : parseLeadingInt(countLine.substring(comma + 1));
            List<String> names = new ArrayList<>();
            for (int i = 0; i < Math.min(count, 64); i++) {
                String line = line(section + 4 + i);
                if (line == null || line.isEmpty() || line.startsWith("***")) break;
                String name = PodPaths.normalizePodPath(line);
                if (!name.isEmpty()) names.add(name);
            }
            return names;
        }

        List<SitTruck> trucks() {
            List<SitTruck> trucks = new ArrayList<>();
            int player = find("*** Your Truck (Not used anymore) ***");
            if (player >= 0) trucks.add(truck(player + 1, true));
            int section = find("*** Vehicles ***");
            if (section < 0 || section + 1 >= size) return trucks;
            double count = parseLeadingInt(lines.get(section + 1));
            int cursor = section + 2;
            for (int i = 0; i < count; i++) {
                cursor = nextBlock(cursor);
                if (cursor < 0) return trucks;
                trucks.add(truck(++cursor, null));
            }
            return trucks;
        }

        SitTruck truck(int start, Boolean playerSlot) {
            String name = value("truckFile", start, size);
            String ipos = value("ipos", start, size);
            String angleLine = value("theta,phi,psi", start, size);
            double[] angles = angleLine == null ? new double[3] : parseFloatTriplet(angleLine);
            int end = recordBody(start);
            while (end < size && !lines.get(end).startsWith("****")) end++;
            String follow = value("!ap.courseToFollow", start, end);
            return new SitTruck(ipos == null ? new double[3] : sitWorldTriplet(ipos), angles[0], angles[1], angles[2], name == null ? "" : Js.trim(name),
                    playerSlot, ipos == null ? null : sitFeetTriplet(ipos, worldFt), follow == null ? null : (Double) parseLeadingInt(follow),
                    truckState(start));
        }

        /** Where a truck record's lines start: the player slot's record opens on its own delimiter, which does not end it. */
        int recordBody(int start) {
            return start < size && lines.get(start).startsWith("****") ? start + 1 : start;
        }

        /** The live lines, to the next record's delimiter or section header; the lap and checkpoint star lines are neither. */
        SitTruckState truckState(int start) {
            int stop = recordBody(start);
            while (stop < size && !Js.trim(lines.get(stop)).equals(RECORD_DELIMITER) && !isSectionHeader(Js.trim(lines.get(stop)))) stop++;
            int end = stop;
            if (value("bvel", start, end) == null) return null;
            String damage = value("@damageCode", start, end);
            double[] race = numbers("^segments", 6, start, end);
            double[] times = numbers("totalracetime", 3, start, end);
            double[] ap = numbers("ap.autopilot", 2, start, end);
            List<Double> lapTimes = new ArrayList<>();
            List<double[]> checkpointTimes = new ArrayList<>();
            for (int i = start; i < end; i++) {
                if (!Js.trim(lines.get(i)).equals("***Lap time***")) continue;
                lapTimes.add(parseLeadingFloat(line(i + 1)));
                String label = line(i + 2);
                int from = i + 3;
                int count = label != null && Js.trim(label).equals("*****Checkpoint times*****") ? Math.max(0, Math.min(20, end - from)) : 0;
                double[] splits = new double[count];
                for (int k = 0; k < count; k++) splits[k] = parseLeadingFloat(lines.get(from + k));
                checkpointTimes.add(splits);
            }
            return new SitTruckState(numbers("bvel", 3, start, end), numbers("p,q,r", 3, start, end), numbers("faxle.angle", 2, start, end),
                    numbers("raxle.angle", 2, start, end), numbers("faxle.rtire", 2, start, end), numbers("raxle.rtire", 2, start, end),
                    numbers("xm.gear", 1, start, end)[0], ap[0], ap[1], numbers("ap.speed_control", 3, start, end),
                    damage == null ? null : (Long) Js.toUint32(parseFloats(damage)[0]), numbers("$heliTimer", 4, start, end),
                    numbers("heliPos", 3, start, end), race[0], race[1], race[2], race[3], race[4], race[5], times[0], times[1], times[2],
                    lapTimes.stream().mapToDouble(Double::doubleValue).toArray(), checkpointTimes.toArray(double[][]::new));
        }

        /** The first {@code count} numbers on the line after {@code label}, zeros where it has fewer. */
        double[] numbers(String label, int count, int start, int end) {
            String line = value(label, start, end);
            return line == null ? new double[count] : Arrays.copyOf(parseFloats(line), count);
        }
    }

    private static SitBox crushPart(SitTopCrush car, String ipos, double[] positionFt, double[] sizeFt, String modelName, int group, String role) {
        double[] size = sizeFt == null ? new double[] {64, 64, 64} : sizeFt;
        return new SitBox(sitWorldTriplet(ipos), car.theta(), car.phi(), car.psi(), size[0], size[1], size[2], crushModel(modelName), car.mass(),
                BOXTYPE_CRUSH, 0, -1, null, null, positionFt, sizeFt, null, null, null, null, null, null, null, null, group, role);
    }

    private static String crushModel(String value) {
        String name = PodPaths.normalizePodPath(value);
        return name.startsWith("NULL") ? "" : name;
    }

    private static String soundName(String line) {
        String v = line == null ? "" : Js.trim(line);
        return v.isEmpty() || v.equalsIgnoreCase("null.wav") ? null : v;
    }

    /** {@code /^\*\*\* \S/}: a section's header line. */
    static boolean isSectionHeader(String line) {
        return line.startsWith("*** ") && line.length() > 4 && !Js.isWhitespace(line.charAt(4));
    }

    // ---- .LVL, .TEX, .TTY

    public static MtmLvl parseMtmLvl(byte[] input) {
        return parseMtmLvl(Windows1252.decode(input));
    }

    /** Parse a level file, positional by line. Null when it has fewer than six lines. */
    public static MtmLvl parseMtmLvl(String input) {
        List<String> lines = toLines(input);
        int n = lines.size();
        if (n < 6) return null;
        String[] at = Arrays.copyOf(lines.toArray(String[]::new), Math.max(n, 22));
        String skyRaw = PodPaths.normalizePodPath(at[10]);
        int water = lines.indexOf("!waterHeight");
        return new MtmLvl(n, parseLeadingInt(at[0]), at[1], PodPaths.normalizePodPath(at[2]), PodPaths.normalizePodPath(at[3]),
                PodPaths.normalizePodPath(at[4]), PodPaths.normalizePodPath(at[5]), at[6], at[7], at[8], at[9],
                !skyRaw.startsWith("NULL") && skyRaw.endsWith(".RAW") ? skyRaw : null, at[11] == null ? null : PodPaths.normalizePodPath(at[11]),
                at[12], at[13], at[14], at[15], at[16] == null ? null : PodPaths.normalizePodPath(at[16]), parseIntTriplet(at[17]),
                leadingIntOrNull(at[18]), parseIntTriplet(at[19]), leadingIntOrNull(at[20]), leadingIntOrNull(at[21]),
                water >= 0 && water + 1 < n ? leadingIntOrNull(lines.get(water + 1)) : null);
    }

    public static List<String> parseTexList(byte[] input) {
        return parseTexList(Windows1252.decode(input));
    }

    /** The names of a .TEX terrain texture list, normalized, in slot order: a count, then one name per line. */
    public static List<String> parseTexList(String input) {
        List<String> names = new ArrayList<>();
        for (String line : counted(input)) names.add(PodPaths.normalizePodPath(line));
        return names;
    }

    public static List<TtyEntry> parseTty(byte[] input) {
        return parseTty(Windows1252.decode(input));
    }

    /** The entries of a .TTY texture type table; names are upper-cased and lines without a comma skipped. */
    public static List<TtyEntry> parseTty(String input) {
        List<TtyEntry> out = new ArrayList<>();
        for (String raw : counted(input)) {
            String line = Js.upper(raw);
            int comma = line.indexOf(',');
            if (comma >= 0) out.add(TtyEntry.of(line.substring(0, comma), parseLeadingInt(line.substring(comma + 1))));
        }
        return out;
    }

    /** The lines after a count line, at most as many as it says; blank lines do not count. */
    private static List<String> counted(String text) {
        List<String> lines = new ArrayList<>();
        for (String line : toLines(text)) {
            String trimmed = Js.trim(line);
            if (!trimmed.isEmpty()) lines.add(trimmed);
        }
        double count = lines.isEmpty() ? 0 : Js.parseInt(lines.get(0));
        return count > 0 ? lines.subList(1, (int) Math.min(count + 1, lines.size())) : List.of();
    }

    // ---- text

    /** The lines of a text whatever its line ends; a final line end leaves an empty last line. */
    static List<String> toLines(String text) {
        return Arrays.asList(text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1));
    }

    private static String[] split(String value) {
        return value.split(",", -1);
    }

    private static String part(String[] parts, int i) {
        return i < parts.length ? parts[i] : null;
    }

    private static String orElse(String value, String otherwise) {
        return value == null ? otherwise : value;
    }

    private static double[] parseIntTriplet(String value) {
        String[] parts = value == null ? new String[0] : split(value);
        return parts.length < 3 ? null : new double[] {Js.parseInt(parts[0]), Js.parseInt(parts[1]), Js.parseInt(parts[2])};
    }

    /** Three numbers, 0 for one missing or unreadable. */
    private static double[] parseFloatTriplet(String value) {
        return Arrays.copyOf(parseFloats(value), 3);
    }

    private static double[] parseFloats(String value) {
        return Arrays.stream(split(value)).mapToDouble(SitFile::parseLeadingFloat).toArray();
    }

    private static Double leadingIntOrNull(String value) {
        return value == null ? null : (Double) parseLeadingInt(value);
    }

    private static double parseLeadingInt(String value) {
        return value == null ? 0 : Js.orZero(Js.parseInt(value));
    }

    private static double parseLeadingFloat(String value) {
        return value == null ? 0 : Js.orZero(Js.parseFloat(value));
    }
}
