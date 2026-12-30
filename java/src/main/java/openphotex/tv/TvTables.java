package openphotex.tv;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Names of what a Terminal Velocity, Fury3 or Hellbender level stores as numbers, from the period editors TVCAD and
 * FuryEdit and from HELLBEND.EXE. Ports {@code src/tv/tables.ts}.
 */
public final class TvTables {
    private TvTables() {}

    /** A pickup's model, its name in Terminal Velocity and its name in Fury3. */
    public record TvPowerup(String model, String name, String furyName) {}

    /** A Hellbender pickup's model and the editor's name for it. */
    public record HbPowerup(String model, String name) {}

    /** Pickups by .PUP type and .DEF drop type. */
    public static final List<TvPowerup> TV_POWERUPS = List.of(
            new TvPowerup("POWERLAS.BIN", "Laser", "Rapid-Fire Lasers"),
            new TvPowerup("POWERPLA.BIN", "Plasma", "ServoKinetic Lasers"),
            new TvPowerup("POWERANT.BIN", "Ion Burst", "Dispersion Cannons"),
            new TvPowerup("POWERMIS.BIN", "Missile", "Dead-On Missiles"),
            new TvPowerup("POWERGMI.BIN", "Guided Missile", "Vipers"),
            new TvPowerup("POWERSUP.BIN", "Super Missile", "Bion Fury Missiles"),
            new TvPowerup("POWERSHE.BIN", "Shield Restore", "Shields Restored"),
            new TvPowerup("POWERVIS.BIN", "Invisibility", "Invisibility"),
            new TvPowerup("POWERINV.BIN", "Invincibility", "Invincibility"),
            new TvPowerup("POWERFIR.BIN", "Smart Bomb", "FFF"),
            new TvPowerup("POWERZAP.BIN", "AfterBurner", "Turbo Thrust"),
            new TvPowerup("POWERCAN.BIN", "Energy Can", "Shield Boost"));

    /** Hellbender's pickups; the first twelve keep Fury3's order. */
    public static final List<HbPowerup> HB_POWERUPS = hbPowerups();

    private static List<HbPowerup> hbPowerups() {
        List<HbPowerup> out = new ArrayList<>(List.of(
                new HbPowerup("F6RFL.BIN", "Rapid-Fire Lasers"),
                new HbPowerup("POWERPLA.BIN", "ServoKinetic Lasers (Not used)"),
                new HbPowerup("F6DC.BIN", "Dispersion Cannon 14"),
                new HbPowerup("F6DOM.BIN", "Dead-On Missiles"),
                new HbPowerup("F6VIP.BIN", "Vipers"),
                new HbPowerup("POWERSUP.BIN", "Bion Fury Missiles (Not used)"),
                new HbPowerup("POWERSHE.BIN", "Shield Restore (not used)"),
                new HbPowerup("POWERVIS.BIN", "Cloak (Multi only)"),
                new HbPowerup("POWERINV.BIN", "Invincibility"),
                new HbPowerup("F6GMV.BIN", "Guided MIRV"),
                new HbPowerup("POWERZAP.BIN", "Turbo Thrust (Not used)"),
                new HbPowerup("POWERCAN.BIN", "Energy Can (Not used)"),
                new HbPowerup("F6CRU.BIN", "Cruise"),
                new HbPowerup("F6CLS.BIN", "Cluster"),
                new HbPowerup("F6MIRV.BIN", "MIRV"),
                new HbPowerup("F6MINE.BIN", "MINE"),
                new HbPowerup("F6DAM1.BIN", "Damage 25%"),
                new HbPowerup("F6DAM2.BIN", "Damage 50%"),
                new HbPowerup("F6DAM3.BIN", "Damage 100%"),
                new HbPowerup("F6ENG1.BIN", "Energy 25%"),
                new HbPowerup("F6ENG2.BIN", "Energy 50%"),
                new HbPowerup("F6ENG3.BIN", "Energy 100%"),
                new HbPowerup("POWERCAN.BIN", "Message Pod")));
        for (int i = 1; i <= 8; i++) out.add(new HbPowerup("F6SWEP.BIN", "Super Weapon Piece " + i));
        return Collections.unmodifiableList(out);
    }

    /** Enemy logic by .DEF header slot 0. */
    public static final List<String> TV_LOGIC_NAMES = List.of(
            "Ground/Static", "Ground/Targeting (Smart)", "Flying (Dumb)", "Ground/Targeting (Dumb)",
            "Flying (Smart)", "Spin Bank for Drill", "Sphere Boss (Smart)", "Flying Attack/Retreat (Smart)",
            "CISHIP Split (Smart)", "Ground/Static/Ruin", "Target Heading (Smart)", "Target Pitch (Smart)",
            "Core Boss (Smart)", "City Boss (Smart)", "Static Firing (Smart)", "Sitting Duck",
            "Tunnel Attack", "Takeoff and Escape", "Falling Asteroid", "C-Nome",
            "C-Nome Legs", "C-Nome Factory", "Geiger Boss", "Volcano Boss",
            "Volcano", "Missile", "Bob", "Alien Boss",
            "Canyon Boss 1", "Canyon Boss 2", "Lava Man", "Arctic Boss",
            "Helicopter", "Tree", "Ceiling/Static", "Bob and Attack",
            "Forward Drive", "Falling Stalag", "Attack/Retreat Below Sky", "Attack/Retreat Above Sky",
            "Bob Above Sky", "Factory");

    /** Primary weapons by the .DEF body's weapon slot. */
    public static final List<String> TV_WEAPON_NAMES = List.of(
            "Purple Laser", "Plasma", "Antimatter", "Laser Beam", "Fire Ball", "Green Laser",
            "Red Laser", "Blue Laser", "Bullet", "Purple Ball for Mine", "Blue FireBall", "Gold Ball",
            "Atom Weapon", "Purple Ring", "Boss W6", "Boss W7", "Boss W8", "Enemy Missile", "Missile");

    /** The pickup of a type, or null; -1 is the editor's "Random". */
    public static TvPowerup tvPowerup(double type) {
        return TvText.entry(TV_POWERUPS, type);
    }

    /** The Hellbender pickup of a type, or null. */
    public static HbPowerup hbPowerup(double type) {
        return TvText.entry(HB_POWERUPS, type);
    }

    /** A logic's name, or empty. */
    public static String tvLogicName(double index) {
        return TvText.orEmpty(TvText.entry(TV_LOGIC_NAMES, index));
    }

    /** A weapon's name, or empty. */
    public static String tvWeaponName(double index) {
        return TvText.orEmpty(TvText.entry(TV_WEAPON_NAMES, index));
    }
}
