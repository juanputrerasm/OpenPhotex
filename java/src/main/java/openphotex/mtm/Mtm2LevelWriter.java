package openphotex.mtm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Js;
import openphotex.mtm.SitFile.MtmSit;
import openphotex.mtm.SitFile.SitBox;
import openphotex.mtm.SitFile.SitCourse;
import openphotex.mtm.SitFile.SitCylinders;
import openphotex.mtm.SitFile.SitFog;
import openphotex.mtm.SitFile.SitOrigin;
import openphotex.mtm.SitFile.SitTruck;
import openphotex.mtm.SitFile.SitTruckState;
import openphotex.mtm.SitFile.TtyEntry;

/**
 * Writes MTM2 levels: the scene script, the .LVL, the .TEX and .TTY lists, the empty ground-box grids and the .LTE light
 * grid. Ports the level half of {@code src/mtm/write.ts}.
 *
 * <p>Each file is laid out as the stock ones are, with the stock value in every field left null. Text is windows-1252 with
 * CRLF line ends; a character it cannot hold is a {@code RangeError}.
 */
public final class Mtm2LevelWriter {
    private Mtm2LevelWriter() {}

    // ---- records

    /** A SIT value: a number, written with the field's decimals (two for positions and angles), or text written as given. */
    public record SitValue(double number, String text) {
        public static SitValue of(double number) {
            return new SitValue(number, null);
        }

        public static SitValue of(String text) {
            return new SitValue(0, text);
        }

        /** The text, or the number with two decimals. */
        String fixed2() {
            return text != null ? text : fixed(number, 2);
        }

        /** The value as a number, 0 for text that is none. */
        double toNumber() {
            return Js.orZero(text != null ? Js.number(text) : number);
        }
    }

    public record SitTriple(SitValue x, SitValue y, SitValue z) {
        public static SitTriple of(double x, double y, double z) {
            return new SitTriple(SitValue.of(x), SitValue.of(y), SitValue.of(z));
        }

        public static SitTriple of(String x, String y, String z) {
            return new SitTriple(SitValue.of(x), SitValue.of(y), SitValue.of(z));
        }

        String line() {
            return x.fixed2() + "," + y.fixed2() + "," + z.fixed2();
        }

        String live() {
            return fixed(x.toNumber(), 6) + "," + fixed(y.toNumber(), 6) + "," + fixed(z.toNumber(), 6);
        }
    }

    /**
     * A truck record: the "Your Truck" slot or a grid vehicle.
     *
     * @param truckFile default {@code POWERBIG.TRK}, the stock grid's placeholder
     * @param position x, altitude, z in feet
     * @param orient theta, phi, psi
     * @param courseToFollow default 2, as in every stock level
     * @param state null for a stock grid slot at rest. With a damage code the record is written as the game's own "Save
     *     situation" prints a truck in the middle of a race; without one, in the stock layout with these values
     */
    public record Mtm2SitTruck(String truckFile, SitTriple position, SitTriple orient, Double courseToFollow, SitTruckState state) {}

    /** What a ramp and a box share. */
    private interface Placement {
        SitTriple position();

        SitTriple orient();

        String modelName();

        SitTriple extents();

        SitValue mass();

        SitTriple bvel();

        SitTriple rates();
    }

    /**
     * A ramp: a model, or a wedge's length, width and height.
     *
     * @param extents written in place of the model when given
     * @param mass a number is written with six decimals; default 0
     * @param bvel default {@code 0,0,0}, as {@code rates} (p, q, r)
     * @param modernRamp the {@code M} block's front, centre and rear percents, or null for none
     */
    public record Mtm2SitRamp(
            SitTriple position, SitTriple orient, String modelName, SitTriple extents, SitValue mass, SitTriple bvel, SitTriple rates,
            double[] modernRamp) implements Placement {}

    /**
     * A box: a model, or a checkpoint's extents. The first seven components are those of {@link Mtm2SitRamp}.
     *
     * @param type 0 normal, 6 checkpoint, 7 drive through, 8 always facing
     * @param hitSound default {@code NULL.WAV}, as {@code loopSound}
     * @param light the {@code L} block's 12 fields, or 13 with {@code allWx}; null for no block
     * @param fog the {@code F} block; null for none
     */
    public record Mtm2SitBox(
            SitTriple position, SitTriple orient, String modelName, SitTriple extents, SitValue mass, SitTriple bvel, SitTriple rates,
            double type, double flags, double priority, String hitSound, String loopSound, List<SitValue> light, SitFog fog) implements Placement {}

    /** A top-crush car: the base model at {@code position}, the keyframed cab at {@code position2}. A null model is {@code NULL}. */
    public record Mtm2SitTopCrush(
            SitTriple position, SitTriple position2, SitTriple orient, String modelName, String cabModelName, SitValue mass, SitTriple bvel,
            SitTriple rates) {}

    /**
     * A course segment.
     *
     * @param types the {@code ctype,cspeed_type} line; default {@code 1,0}, a straight
     * @param speeds the {@code cdec_point,cspeed,lastentry} line; default {@code 30,0,0}
     */
    public record Mtm2SitCourseSegment(SitTriple start, SitTriple end, SitValue speedLimit, SitValue trackWidth, String types, String speeds) {}

    /**
     * The stadium.
     *
     * @param placed false writes the older form, which has a model only; default true
     * @param flag 1 for an arena
     */
    public record Mtm2SitStadium(Boolean placed, double flag, double x, double z, double sx, double sz, String modelName) {}

    public record Mtm2SitBackdrop(double type, List<String> modelNames) {}

    /**
     * A SIT to write. A null component takes the stock value or leaves its section empty.
     *
     * @param ambientLine write the MTM2 ambient sound line, default true; MTM1 has none
     * @param pictureBmp the track's picture (257x210), in the slot named "Track Logo"
     * @param iconBmp the 32x24 list icon, in the slot named "Track Map"
     * @param redbookTrack default 2
     * @param vehicles the grid; stock levels have 8
     * @param extendedCourses up to four; a null or missing one is written empty
     * @param extendedCourseDirections default 0 for each
     */
    public record Mtm2Sit(
            String lvlName, String trackName, String localeName, String longitudeLatitude, Boolean ambientLine, String viewState, String raceTimes,
            String controlFlags, String stageFlags, String pictureBmp, String iconBmp, String flyByAvi, String announcerWav,
            String descriptionTxt, double raceType, Double redbookTrack, double ambientSound, SitValue trackLength, double weatherMask,
            Mtm2SitTruck yourTruck, List<Mtm2SitTruck> vehicles, List<Mtm2SitRamp> ramps, List<Mtm2SitBox> boxes, SitCylinders cylinders,
            List<Mtm2SitTopCrush> topCrush, List<Mtm2SitCourseSegment> course, double courseDirection,
            List<List<Mtm2SitCourseSegment>> extendedCourses, double[] extendedCourseDirections, Mtm2SitStadium stadium,
            Mtm2SitBackdrop backdrop) {}

    /**
     * An MTM2 .LVL. Names are written as given.
     *
     * @param line6 default {@code ZERO.RAW}
     * @param skyRawName default {@code CLOUDY2.RAW}, with {@code CLOUDY2.ACT}
     * @param musicName default {@code ROCKX.WAV}
     * @param sunVector the direction sunlight travels (east, up, north), 16.16 fixed point
     * @param shadowIntensity default 40960
     * @param sunPosition default 32000, -46333, 0
     * @param sunIntensity default 64000
     * @param levelValue default 255
     * @param waterHeight in the level's own height units
     */
    public record Mtm2Lvl(
            String descriptionTxt, String rawName, String clrName, String actName, String texName, String line6, String pupName, String aniName,
            String tdfName, String skyRawName, String skyActName, String defName, String navName, String musicName, String fogName,
            String lteName, double[] sunVector, Double shadowIntensity, double[] sunPosition, Double sunIntensity, Double levelValue,
            double waterHeight) {}

    // ---- .SIT

    /** An MTM2 .SIT. Every truck record carries 20 laps of 20 checkpoint times, as the stock files do. */
    public static byte[] writeMtm2Sit(Mtm2Sit sit) {
        List<String> out = new ArrayList<>();
        add(out, sit.lvlName(), "!Race Track Name", clean(sit.trackName()), "Race Track Locale", sit.localeName(), "Track Longtitude, Latitude",
                or(sit.longitudeLatitude(), "7947984,7947988"), "Track Logo .BMP file", sit.pictureBmp(), "Track Map .BMP file", sit.iconBmp(),
                "Track Fly-By .AVI file", or(sit.flyByAvi(), "Sonic"), "Track Announcer .WAV file", or(sit.announcerWav(), "Track"),
                "Track Description .TXT file", sit.descriptionTxt(), "Track Race Type", Js.string(sit.raceType()), "@Redbook Audio Track",
                Js.string(or(sit.redbookTrack(), 2.0)));
        if (or(sit.ambientLine(), true)) {
            add(out, "!ambient sound,track length,weather mask",
                    Js.string(sit.ambientSound()) + "," + fixed2(sit.trackLength()) + "," + Js.string(sit.weatherMask()));
        }
        add(out, "viewmode,spotd,spotp,spoth,zoom", or(sit.viewState(), "0,16384,-16383,24832,98304"), "$racetime, raceStartTime, dragDebugTimer",
                or(sit.raceTimes(), "0,0,0"), "controlflag, autoShift, autoStage, bothStaged, bothStagedPrev", or(sit.controlFlags(), "0,1,0,0,0"),
                "stageComFlag, bonusLapFlag", or(sit.stageFlags(), "0,0"), "*** Your Truck (Not used anymore) ***", SitFile.RECORD_DELIMITER);
        truck(out, sit.yourTruck());
        vehicles(out, sit.vehicles());
        List<Mtm2SitRamp> ramps = or(sit.ramps(), List.of());
        add(out, "*** Ramps ***", count(ramps));
        for (Mtm2SitRamp ramp : ramps) {
            record(out, ramp);
            if (ramp.modernRamp() != null) add(out, SitFile.SIT_MODERN_RAMP_HEADER, whole(ramp.modernRamp()));
        }
        add(out, "*** Boxes ***", count(sit.boxes()));
        for (Mtm2SitBox box : sit.boxes()) {
            record(out, box);
            add(out, "!type,flags", join(box.type(), box.flags()), "priority", Js.string(box.priority()), "@sound effect entries",
                    or(box.hitSound(), "NULL.WAV"), or(box.loopSound(), "NULL.WAV"), "0,0");
            if (box.light() != null) {
                add(out, box.light().size() > 12 ? SitFile.SIT_LIGHT_HEADER : SitFile.SIT_LIGHT_HEADER_12,
                        box.light().stream().map(Mtm2LevelWriter::fixed2).collect(Collectors.joining(",")));
            }
            if (box.fog() != null) add(out, SitFile.SIT_FOG_HEADER, SitFile.formatSitFogLine(box.fog()));
        }
        SitCylinders cylinders = or(sit.cylinders(), new SitCylinders(0, List.of()));
        add(out, "*** Cylinders ***", Js.string(cylinders.count()));
        out.addAll(cylinders.lines());
        List<Mtm2SitTopCrush> cars = or(sit.topCrush(), List.of());
        add(out, "*** Top Crush ***", count(cars));
        for (Mtm2SitTopCrush car : cars) {
            add(out, SitFile.RECORD_DELIMITER, "ipos", car.position().line(), "ipos2", car.position2().line(), "theta,phi,psi", car.orient().line(),
                    "modelName", filled(car.modelName(), "NULL"), "cabModelName", filled(car.cabModelName(), "NULL"));
            motion(out, car.mass(), car.bvel(), car.rates());
        }
        add(out, "*** Course ***", "c1Count,course_direction");
        course(out, sit.course(), sit.courseDirection());
        add(out, "@*********** Extended Course Definitions *************", "4");
        double[] directions = or(sit.extendedCourseDirections(), new double[0]);
        for (int i = 0; i < 4; i++) {
            out.add("[Course " + (i + 1) + "] c1Count,course_direction");
            List<Mtm2SitCourseSegment> segments = i < sit.extendedCourses().size() ? sit.extendedCourses().get(i) : null;
            course(out, or(segments, List.of()), at(directions, i));
        }
        Mtm2SitStadium stadium = or(sit.stadium(), new Mtm2SitStadium(false, 0, 0, 0, 0, 0, "none"));
        if (or(stadium.placed(), true)) {
            add(out, "*** Stadium ***", "!stadiumFlag,x,z,sx,sz,stadiumModelName",
                    join(stadium.flag(), stadium.x(), stadium.z(), stadium.sx(), stadium.sz()) + "," + stadium.modelName());
        } else {
            add(out, "*** Stadium ***", "stadiumFlag,stadiumModelName", Js.string(stadium.flag()) + "," + stadium.modelName());
        }
        Mtm2SitBackdrop backdrop = or(sit.backdrop(), new Mtm2SitBackdrop(0, List.of()));
        add(out, "*** Backdrop ***", "backdropType,backdropCount", Js.string(backdrop.type()) + "," + count(backdrop.modelNames()), "backdropModelName");
        out.addAll(backdrop.modelNames().isEmpty() ? List.of("") : backdrop.modelNames());
        return text(String.join("\n", out) + "\n");
    }

    private static void vehicles(List<String> out, List<Mtm2SitTruck> vehicles) {
        add(out, "*** Vehicles ***", count(vehicles));
        for (Mtm2SitTruck vehicle : vehicles) {
            out.add(SitFile.RECORD_DELIMITER);
            truck(out, vehicle);
        }
    }

    private static void record(List<String> out, Placement box) {
        add(out, SitFile.RECORD_DELIMITER, "ipos", box.position().line(), "theta,phi,psi", box.orient().line());
        if (box.extents() != null) add(out, "length,width,height", box.extents().line());
        else add(out, "model", or(box.modelName(), ""));
        motion(out, box.mass(), box.bvel(), box.rates());
    }

    private static void motion(List<String> out, SitValue mass, SitTriple bvel, SitTriple rates) {
        String massText = mass == null ? "0.000000" : mass.text() != null ? mass.text() : Js.toFixed(mass.number(), 6);
        add(out, "mass", massText, "bvel", bvel == null ? "0,0,0" : bvel.line(), "p,q,r", rates == null ? "0,0,0" : rates.line());
    }

    private static void course(List<String> out, List<Mtm2SitCourseSegment> segments, double direction) {
        out.add(count(segments) + "," + Js.string(direction));
        int n = 1;
        for (Mtm2SitCourseSegment s : segments) {
            add(out, SitFile.RECORD_DELIMITER + " " + n, "ctype,cspeed_type", or(s.types(), "1,0"), "cstart", s.start().line(), "cend", s.end().line(),
                    "cdec_point,cspeed,lastentry", or(s.speeds(), "30,0,0"), "&cSpeedLimit,cTrackWidth",
                    fixed2(s.speedLimit()) + "," + fixed2(s.trackWidth()));
            n += 2;
        }
    }

    private static final int LAPS = 20;
    private static final int CHECKPOINTS = 20;

    private static void truck(List<String> out, Mtm2SitTruck vehicle) {
        SitTruckState s = vehicle.state();
        String file = or(vehicle.truckFile(), "POWERBIG.TRK");
        String follow = Js.string(or(vehicle.courseToFollow(), 2.0));
        boolean live = s != null && s.damageCode() != null;
        if (!live) {
            // The stock grid slot: at rest unless a parsed slot says otherwise.
            add(out, "truckFile", file, "ipos", vehicle.position().line(), "bvel", s == null ? "0,0,0" : slot(s.bvel(), "0,0,0"),
                    "theta,phi,psi", vehicle.orient().line(), "p,q,r", s == null ? "0,0,0" : slot(s.rates(), "0,0,0"),
                    "faxle.angle,faxle.steering_angle", s == null ? "0,0" : slot(s.frontAxle(), "0,0"),
                    "faxle.rtire.on_gnd,faxle.ltire.on_gnd", s == null ? "-1,1" : slot(s.frontOnGround(), "-1,1"),
                    "raxle.angle,raxle.steering_angle", s == null ? "0,0" : slot(s.rearAxle(), "0,0"),
                    "raxle.rtire.on_gnd,raxle.ltire.on_gnd", s == null ? "-1,1" : slot(s.rearOnGround(), "-1,1"),
                    "xm.gear", s == null ? "4" : plain(s.gear()), "ap.autopilot,ap.cnumber", s == null ? "0,1" : plain(s.autopilot(), s.cnumber()),
                    "ap.speed_control,ap.course_control,ap.lasterror", s == null ? "0,0,0" : slot(s.apControl(), "0,0,0"),
                    "!ap.courseToFollow", follow, "$heliTimer,heliTheta,heliPhi,heliPsi", s == null ? "0,0,0,0" : slot(s.heli(), "0,0,0,0"),
                    "heliPos", s == null ? "0,0,0" : slot(s.heliPos(), "0,0,0"), "^segments,laps,staged,bonusLaps,finishedRace,nextcheckpoint",
                    s == null ? "0,0,0,0,0,0" : plain(race(s)), "totalracetime,fastestLap,dragTimer", s == null ? "0,0,0" : plain(times(s)));
        } else {
            // As 0x4c0360 prints a live truck: floats with six decimals (%f), the damage code unsigned (%u).
            double[] ground = {-1, 1};
            add(out, "truckFile", file, "ipos", vehicle.position().live(), "bvel", six(s.bvel()), "theta,phi,psi", vehicle.orient().live(),
                    "p,q,r", six(s.rates()), "faxle.angle,faxle.steering_angle", six(or(s.frontAxle(), new double[2])),
                    "faxle.rtire.on_gnd,faxle.ltire.on_gnd", whole(or(s.frontOnGround(), ground)),
                    "raxle.angle,raxle.steering_angle", six(or(s.rearAxle(), new double[2])),
                    "raxle.rtire.on_gnd,raxle.ltire.on_gnd", whole(or(s.rearOnGround(), ground)), "xm.gear", whole(s.gear()),
                    "ap.autopilot,ap.cnumber", whole(s.autopilot(), s.cnumber()),
                    "ap.speed_control,ap.course_control,ap.lasterror", six(or(s.apControl(), new double[3])), "!ap.courseToFollow", follow,
                    "@damageCode", Long.toString(s.damageCode() & 0xFFFFFFFFL), "$heliTimer,heliTheta,heliPhi,heliPsi",
                    six(or(s.heli(), new double[4])), "heliPos", six(or(s.heliPos(), new double[3])),
                    "^segments,laps,staged,bonusLaps,finishedRace,nextcheckpoint", whole(race(s)),
                    "totalracetime,fastestLap,dragTimer", six(times(s)));
        }
        for (int lap = 0; lap < LAPS; lap++) {
            double[] splits = s != null && lap < s.checkpointTimes().length ? s.checkpointTimes()[lap] : new double[0];
            add(out, "***Lap time***", lapTime(s == null ? 0 : at(s.lapTimes(), lap), live), "*****Checkpoint times*****");
            for (int k = 0; k < CHECKPOINTS; k++) out.add(lapTime(at(splits, k), live));
        }
    }

    private static String lapTime(double seconds, boolean live) {
        return live ? six(seconds) : plain(seconds);
    }

    private static double[] race(SitTruckState s) {
        return new double[] {s.segments(), s.laps(), s.staged(), s.bonusLaps(), s.finished(), s.nextCheckpoint()};
    }

    private static double[] times(SitTruckState s) {
        return new double[] {s.totalRaceTime(), s.fastestLap(), s.dragTimer()};
    }

    private static String slot(double[] values, String atRest) {
        return values == null ? atRest : plain(values);
    }

    /**
     * A parsed MTM2 SIT as {@link #writeMtm2Sit} input, so that an editor can read a level, change it and write it back: what
     * comes back reads as the same level. Positions are the loader's feet, so a negative x or z comes back wrapped by the
     * world, which the game reads as the same place.
     *
     * @throws OpenPhotexException (code {@code Error}) for a SIT that is not MTM2, or a top-crush car given by size
     */
    public static Mtm2Sit mtm2SitFromParsed(MtmSit sit) {
        if (sit.origin() != SitOrigin.MTM2) throw OpenPhotexException.error("mtm2SitFromParsed: a " + sit.origin() + " SIT cannot be written as MTM2");
        if (sit.topCrush().stream().anyMatch(car -> car.sizeFt() != null || car.size2Ft() != null)) {
            throw OpenPhotexException.error("mtm2SitFromParsed: a top-crush car in the size form cannot be written");
        }
        SitTruck player = sit.trucks().stream().filter(t -> isPlayer(t)).findFirst().orElse(null);
        List<List<Mtm2SitCourseSegment>> extended = new ArrayList<>(Collections.nCopies(4, null));
        double[] directions = new double[4];
        for (int i = 0; i < sit.extendedCourses().size(); i++) {
            SitCourse c = sit.extendedCourses().get(i);
            int slot = or(c.slot(), i);
            if (slot < 0 || slot > 3) continue;
            extended.set(slot, segmentsOf(c));
            directions[slot] = c.direction();
        }
        SitFile.SitArena arena = sit.arena();
        return new Mtm2Sit(sit.lvlName(), or(sit.trackName(), ""), or(sit.localeName(), ""), sit.longitudeLatitude(), sit.ambientSound() != null,
                sit.viewState(), sit.raceTimes() == null ? null : six(sit.raceTimes()), sit.controlFlags(), sit.stageFlags(), or(sit.logoBmp(), ""),
                or(sit.mapBmp(), ""), sit.flyBy(), sit.announcerWav(), or(sit.descriptionTxt(), ""), or(sit.trackTypeCode(), 0.0), sit.redbookTrack(),
                or(sit.ambientSound(), 0.0), SitValue.of(six(or(sit.trackLength(), 0.0))), or(sit.weatherMask(), 0.0), truckOf(player),
                sit.trucks().stream().filter(t -> !isPlayer(t)).map(Mtm2LevelWriter::truckOf).toList(),
                sit.boxes().stream().filter(b -> b.type() == 99).map(Mtm2LevelWriter::rampOf).toList(),
                sit.boxes().stream().filter(b -> b.type() != 99 && b.type() != 98).map(Mtm2LevelWriter::boxOf).toList(), sit.cylinders(),
                sit.topCrush().stream().map(car -> new Mtm2SitTopCrush(exact(car.positionFt()), exact(car.position2Ft()),
                        exact(car.theta(), car.phi(), car.psi()), car.modelName(), car.cabModelName(), SitValue.of(car.mass()), exact(car.bvel()),
                        exact(car.rates()))).toList(),
                segmentsOf(sit.primaryCourse()), sit.primaryCourse() == null ? 0 : sit.primaryCourse().direction(), extended, directions,
                arena == null ? null : new Mtm2SitStadium(arena.placed(), 1, arena.x(), arena.y(), arena.sx(), arena.sy(), arena.modelName()),
                new Mtm2SitBackdrop(or(sit.backdropType(), 0.0), or(sit.backdropModelNames(), List.of())));
    }

    private static boolean isPlayer(SitTruck truck) {
        return Boolean.TRUE.equals(truck.playerSlot());
    }

    private static Mtm2SitTruck truckOf(SitTruck t) {
        if (t == null) return new Mtm2SitTruck(null, exact(), exact(), null, null);
        return new Mtm2SitTruck(filled(t.name(), null), exact(t.positionFt()), exact(t.theta(), t.phi(), t.psi()), t.courseToFollow(), t.state());
    }

    private static String modelOf(SitBox b) {
        return filled(b.modelName(), null);
    }

    /** The size to write, null for a box that names its model. */
    private static SitTriple extentsOf(SitBox b) {
        if (modelOf(b) != null) return null;
        return b.sizeFt() != null ? exact(b.sizeFt()) : exact(b.length(), b.width(), b.height());
    }

    private static Mtm2SitRamp rampOf(SitBox b) {
        return new Mtm2SitRamp(exact(b.positionFt()), exact(b.theta(), b.phi(), b.psi()), modelOf(b), extentsOf(b), SitValue.of(b.mass()),
                exact(b.bvel()), exact(b.rates()), b.modernRamp());
    }

    private static Mtm2SitBox boxOf(SitBox b) {
        List<SitValue> light = b.lightFields() == null ? null : Arrays.stream(b.lightFields()).mapToObj(SitValue::of).toList();
        return new Mtm2SitBox(exact(b.positionFt()), exact(b.theta(), b.phi(), b.psi()), modelOf(b), extentsOf(b), SitValue.of(b.mass()),
                exact(b.bvel()), exact(b.rates()), b.type(), b.flags(), or(b.priority(), 0.0), b.hitSound(), b.loopSound(), light, b.fog());
    }

    private static List<Mtm2SitCourseSegment> segmentsOf(SitCourse c) {
        if (c == null) return List.of();
        return c.segments().stream().map(s -> new Mtm2SitCourseSegment(exact(s.startFt()), exact(s.endFt()), SitValue.of(six(s.speedLimit())),
                SitValue.of(six(s.trackWidthFt())), plain(s.ctype(), s.cspeedType()),
                six(s.cdecPoint(), s.cspeed()) + "," + Js.string(s.lastEntry()))).toList();
    }

    /** Three values with two decimals where those hold the value, six where they do not, else as they are; null or missing is 0. */
    private static SitTriple exact(double... values) {
        double[] v = or(values, new double[0]);
        return SitTriple.of(exactText(at(v, 0)), exactText(at(v, 1)), exactText(at(v, 2)));
    }

    private static String exactText(double value) {
        double n = Js.orZero(value);
        for (int digits : new int[] {2, 6}) {
            String s = Js.toFixed(n, digits);
            if (Js.number(s) == n) return s;
        }
        return Js.string(n);
    }

    /** The lines of one truck record, after its delimiter, as {@link #writeMtm2Sit} writes it. */
    public static List<String> sitTruckLines(Mtm2SitTruck vehicle) {
        List<String> out = new ArrayList<>();
        truck(out, vehicle);
        return out;
    }

    /**
     * A SIT's text with its Vehicles section replaced and, when {@code raceTimes} is not null, its race clock line: what the
     * game's "Save situation" changes in a level's SIT. The rest is kept line for line; lines end CRLF.
     *
     * @throws OpenPhotexException (code {@code Error}) when the SIT has no Vehicles section
     */
    public static String replaceSitVehicles(String sitText, List<Mtm2SitTruck> vehicles, double[] raceTimes) {
        List<String> lines = SitFile.toLines(sitText);
        int start = 0;
        while (start < lines.size() && !Js.trim(lines.get(start)).equals("*** Vehicles ***")) start++;
        if (start == lines.size()) throw OpenPhotexException.error("The SIT has no *** Vehicles *** section");
        int end = start + 1;
        while (end < lines.size() && !SitFile.isSectionHeader(Js.trim(lines.get(end)))) end++;
        List<String> out = new ArrayList<>(lines.subList(0, start));
        vehicles(out, vehicles);
        out.addAll(lines.subList(end, lines.size()));
        for (int i = 0; raceTimes != null && i < out.size(); i++) {
            if (!Js.trim(out.get(i)).startsWith("$racetime")) continue;
            if (i + 1 < out.size()) out.set(i + 1, six(raceTimes));
            break;
        }
        while (!out.isEmpty() && out.get(out.size() - 1).isEmpty()) out.remove(out.size() - 1);
        return String.join("\r\n", out) + "\r\n";
    }

    // ---- .LVL, .TEX, .TTY

    public static byte[] writeMtm2Lvl(Mtm2Lvl lvl) {
        List<String> out = new ArrayList<>();
        add(out, "0", lvl.descriptionTxt(), lvl.rawName(), lvl.clrName(), lvl.actName(), lvl.texName(), or(lvl.line6(), "ZERO.RAW"), lvl.pupName(),
                lvl.aniName(), lvl.tdfName(), or(lvl.skyRawName(), "CLOUDY2.RAW"), or(lvl.skyActName(), "CLOUDY2.ACT"), lvl.defName(), lvl.navName(),
                or(lvl.musicName(), "ROCKX.WAV"), lvl.fogName(), lvl.lteName(), join(lvl.sunVector()), Js.string(or(lvl.shadowIntensity(), 40960.0)),
                join(or(lvl.sunPosition(), new double[] {32000, -46333, 0})), Js.string(or(lvl.sunIntensity(), 64000.0)),
                Js.string(or(lvl.levelValue(), 255.0)), "!waterHeight", Js.string(lvl.waterHeight()), "");
        return text(String.join("\n", out));
    }

    /** A .TEX texture list: the count, then one name per line. */
    public static byte[] writeTexList(List<String> names) {
        return text(count(names) + "\n" + String.join("\n", names) + "\n");
    }

    /** A .TTY texture type table: the count, then {@code name,value} lines. Only the name and value of an entry are used. */
    public static byte[] writeTty(List<TtyEntry> entries) {
        StringBuilder out = new StringBuilder(count(entries)).append('\n');
        for (TtyEntry e : entries) out.append(e.name()).append(',').append(Js.string(trunc(e.value()))).append('\n');
        return text(out.toString());
    }

    /** A count-prefixed side file with no records (.TTY, .PUP, .ANI, .TDF, .DEF, .NAV). */
    public static byte[] writeEmptyList() {
        return text("0\n");
    }

    // ---- grids

    /** {@link #emptyGroundBoxGrids(int, int)} of a 256-cell world with 8-bit boxes. */
    public static Map<String, byte[]> emptyGroundBoxGrids() {
        return emptyGroundBoxGrids(256, 8);
    }

    /**
     * The nine ground-box grids with no boxes, by extension ({@code RA0}..{@code RA5}, {@code CL0}..{@code CL2}). The game reads
     * all nine for every level. RA2 and RA3 are 0xFF, solid rock with no cavern; the rest are zero.
     *
     * @param gridSize the track's cells per side
     * @param depth 16 gives RA0, RA1, RA4 and RA5 two bytes a cell
     */
    public static Map<String, byte[]> emptyGroundBoxGrids(int gridSize, int depth) {
        int cells = gridSize * gridSize;
        Map<String, byte[]> out = new LinkedHashMap<>();
        for (int i = 0; i < 6; i++) out.put("RA" + i, new byte[i == 2 || i == 3 ? cells : cells * (depth / 8)]);
        Arrays.fill(out.get("RA2"), (byte) 0xFF);
        Arrays.fill(out.get("RA3"), (byte) 0xFF);
        out.put("CL0", new byte[12 * cells]);
        out.put("CL1", new byte[4 * cells]);
        out.put("CL2", new byte[12 * cells]);
        return out;
    }

    /** {@link #buildMtm2Lte(double[], double[], int)} of an 8-bit heightfield. */
    public static byte[] buildMtm2Lte(byte[] raw, double[] sun, int cells) {
        double[] heights = new double[raw.length];
        for (int i = 0; i < raw.length; i++) heights[i] = raw[i] & 0xFF;
        return buildMtm2Lte(heights, sun, cells);
    }

    /**
     * {@code DATA\<stem>.LTE}, the baked terrain light: seven bytes a cell, the ground's and six ground-box faces' (left zero).
     * This is Traxx's BuildLte: the cell's normal over its four neighbours, wrapped at the grid's edges, lit from overhead
     * and from the sun's compass direction.
     *
     * @param raw one height per cell in 2 ft units, which may be fractional
     * @param sun the .LVL sun vector in any scale; only its horizontal direction is used
     * @param cells cells per side, a power of two
     * @throws OpenPhotexException (code {@code RangeError}) when {@code raw} is not {@code cells * cells} long
     */
    public static byte[] buildMtm2Lte(double[] raw, double[] sun, int cells) {
        if (raw.length != cells * cells) throw OpenPhotexException.range("buildMtm2Lte: " + raw.length + " heights for a " + cells + "-cell grid");
        byte[] out = new byte[cells * cells * 7];
        int dark = 160;
        int bright = 255;
        int m = cells - 1;
        double horizontal = Js.hypot(sun[0], sun[2]);
        double sunX = horizontal == 0 ? 0 : sun[0] / horizontal;
        double sunY = horizontal == 0 ? 0 : sun[2] / horizontal;
        // West, south, east and north neighbours.
        double[] dx = {-64, 0, 64, 0};
        double[] dy = {0, 64, 0, -64};
        double[] dz = new double[4];
        for (int y = 0; y < cells; y++) {
            int row = y * cells;
            for (int x = 0; x < cells; x++) {
                double height = raw[x + row];
                dz[0] = raw[(x - 1 & m) + row] - height;
                dz[1] = raw[x + (y + 1 & m) * cells] - height;
                dz[2] = raw[(x + 1 & m) + row] - height;
                dz[3] = raw[x + (y - 1 & m) * cells] - height;
                double nx = 0;
                double ny = 0;
                double nz = 0;
                for (int i = 0; i < 4; i++) {
                    int j = i + 1 & 3;
                    nx += dy[i] * dz[j] - dy[j] * dz[i];
                    ny += dx[i] * dz[j] - dx[j] * dz[i];
                    nz += dx[i] * dy[j] - dx[j] * dy[i];
                }
                double length = Js.orZero(Math.sqrt(nx * nx + ny * ny + nz * nz));
                double facing = (Math.abs(nz) + sunX * nx + sunY * ny) / (length == 0 ? 1 : length);
                out[(x + row) * 7] = (byte) (int) Math.max(8, Math.min(255, dark + trunc((bright - dark) * facing)));
            }
        }
        return out;
    }

    // ---- text

    private static void add(List<String> out, String... lines) {
        Collections.addAll(out, lines);
    }

    private static <T> T or(T value, T otherwise) {
        return value != null ? value : otherwise;
    }

    private static String filled(String value, String otherwise) {
        return value == null || value.isEmpty() ? otherwise : value;
    }

    private static String count(List<?> list) {
        return Integer.toString(list.size());
    }

    private static double at(double[] values, int i) {
        return i < values.length ? values[i] : 0;
    }

    private static double trunc(double v) {
        return v < 0 ? Math.ceil(v) : Math.floor(v);
    }

    private static String fixed(double v, int places) {
        return Js.toFixed(Js.orZero(v), places);
    }

    private static String fixed2(SitValue value) {
        return value == null ? "0.00" : value.fixed2();
    }

    /** Comma-separated values as JavaScript prints them, NaN included. */
    private static String join(double... values) {
        return Arrays.stream(values).mapToObj(Js::string).collect(Collectors.joining(","));
    }

    /** {@link #join} with 0 for NaN. */
    private static String plain(double... values) {
        return Arrays.stream(values).mapToObj(v -> Js.string(Js.orZero(v))).collect(Collectors.joining(","));
    }

    private static String whole(double... values) {
        return Arrays.stream(values).mapToObj(v -> Js.string(trunc(Js.orZero(v)))).collect(Collectors.joining(","));
    }

    private static String six(double... values) {
        return Arrays.stream(values).mapToObj(v -> fixed(v, 6)).collect(Collectors.joining(","));
    }

    /** Display text on one line, cut to the 80 characters the stock fields hold. */
    private static String clean(String value) {
        return value.replace('\r', ' ').replace('\n', ' ').substring(0, Math.min(80, value.length()));
    }

    private static byte[] text(String value) {
        String crlf = value.replace("\r\n", "\n").replace("\n", "\r\n");
        int bad = Windows1252.firstUnencodable(crlf);
        if (bad >= 0) throw OpenPhotexException.range("\"" + crlf.charAt(bad) + "\" cannot be written in a windows-1252 text file.");
        return Windows1252.encode(crlf);
    }
}
