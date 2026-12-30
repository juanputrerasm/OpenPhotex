//! Port of test/sim-evo.test.ts: the 4x4 Evolution vehicle model (src/sim/evo; OpenMTM2 docs/EVO2_PHYSICS.md): the
//! rules and tables, the driveline pieces, and invariants of the step on synthetic ground. The vehicle is a made-up
//! one written as a .TRK, not a stock manifest, so no game data is read.

#![allow(clippy::neg_cmp_op_on_partial_ord)]

use openphotex::evo::trk::parse_evo_trk;
use openphotex_sim::evo::*;
use openphotex_sim::mtm2::*;

const TRK: &[&str] = &[
    "version", "7", "truckName", "Test SUV",
    "faxle.rtire.static_bpos", "+2.5,-0.7,+5.0", "faxle.ltire.static_bpos", "-2.5,-0.7,+5.0",
    "raxle.rtire.static_bpos", "+2.5,-0.7,-4.0", "raxle.ltire.static_bpos", "-2.5,-0.7,-4.0",
    "faxle.rtire.spring_arm", "5", "faxle.rtire.CF", "1.75", "faxle.ltire.CF", "1.75", "raxle.rtire.CF", "1.75",
    "raxle.ltire.CF", "1.75",
    "faxle.maxangle", "0.5", "raxle.maxangle", "0.5", "faxle.maxcompr", "1.25", "raxle.maxcompr", "1.25",
    "faxle.spring_rate", "1400", "raxle.spring_rate", "800", "faxle.torque_pct", "0.4", "raxle.torque_pct", "0.6",
    "faxle.slipDiffType", "1", "raxle.slipDiffType", "2", "xm.maxGear", "7",
    "xm.gear_ratio[]", "0", "-2.3", "0", "3.0", "1.6", "1.0", "0.7",
    "xm.gearInertia[]", "0", "1.3", "0", "1.1", "0.9", "0.7", "0.5",
    "xm.final_drive", "3.7", "xm.axle_ratio", "1", "xm.xfrLowRatio", "2.7",
    "eng.redline", "5600", "eng.torqueTableCount", "13", "eng.torqueTable[]", "190", "200", "210", "220", "230",
    "250", "245", "245", "240", "220", "200", "180", "150",
    "eng.upshift_rpm", "4500", "eng.dnshift_rpm", "2000", "dry_weight", "3000", "ixx,iyy,izz", "2500,2500,3750",
    "refArea", "130,165,60", "CL", "0.1", "CD", "0.4", "CY", "5", "drive_type", "1", "max_brake_force_pct", "1",
    "clp,cmq,cnr", "-0.2,-0.2,-0.4",
    "sc[].pt", "-3,0.5,7", "3,0.5,7", "-3,2,7", "3,2,7", "-1.3,5,1.7", "1.3,5,1.7", "-1.6,5,-0.9", "1.6,5,-0.9",
    "-3,3.5,-7", "3,3.5,-7", "-3,0.5,-7", "3,0.5,-7",
    "signature: 0 0",
];

fn spec() -> EvoVehicleSpec {
    let text = TRK.join("\r\n");
    evo_spec_from_trk(&parse_evo_trk(text.as_bytes(), "TEST.TRK").expect("the test .TRK parses"))
}

#[track_caller]
fn near(a: f64, b: f64, eps: f64) {
    assert!((a - b).abs() <= eps, "{a} != {b}");
}

struct Vehicle {
    params: EvoTruckParams,
    state: EvoTruckState,
    ground: TerrainGround,
}

fn vehicle(rules: &EvoRules, pos: [f64; 3], gear: i32) -> Vehicle {
    let terrain = create_terrain_256(vec![50; 65536], None).unwrap();
    let ground = create_terrain_ground(terrain, None, 0, None, &rules.base);
    let params = create_evo_params(
        &spec(),
        rules,
        &EvoGeometry { tire_radius_ft: Some(1.4), tire_width_ft: Some(1.0) },
        &EvoSetup::default(),
    );
    let state = create_evo_truck_state(&pos, 0.0, gear, &params);
    Vehicle { params, state, ground }
}

impl Vehicle {
    fn run(&mut self, seconds: f64, held: KeyInput) {
        let dt = 1.0 / 60.0;
        let ctx = StepContext::new(&self.ground, true, 1, false);
        for _ in 0..(seconds / dt).round() as usize {
            let cc = ControlContext { dt, auto_shift: true, forward_speed: self.state.bvel[2], ..Default::default() };
            apply_keyboard(&mut self.state.controls, &held, &cc);
            step_evo_truck(&mut self.state, &self.params, &ctx, dt);
            post_step_evo_truck(&mut self.state.base, &self.params.base, &self.ground, dt);
        }
    }
}

#[test]
fn the_two_rule_sets_the_four_switches_that_differ_by_name() {
    assert!(std::ptr::eq(evo_rules(Some("evo1")), &*EVO1_RULES));
    assert!(std::ptr::eq(evo_rules(Some("evo2")), &*EVO2_RULES));
    let r1 = &*EVO1_RULES;
    assert_eq!((r1.airborne_g, r1.default_cg_z, r1.steer_rear_grip_cut, r1.hull_friction_factor), (32.174, 0.0, false, 0.5));
    let r2 = &*EVO2_RULES;
    assert_eq!((r2.airborne_g, r2.default_cg_z, r2.steer_rear_grip_cut, r2.hull_friction_factor), (56.3045, 2.0, true, 1.5));
    // The world rules the shared code reads are MTM2's.
    assert_eq!(r2.water_drag_density, MTM2_RULES.water_drag_density);
    assert_eq!(r1.base.id, RulesId::Evo1);
    assert_eq!(r2.base.id, RulesId::Evo2);
    assert!(is_evo_rules(Some("evo1")));
    assert!(!is_evo_rules(Some("mtm2")));
}

#[test]
fn surfaces_evos_mu_and_the_tread_table() {
    assert_eq!([3, 4, 8, 9, 13, 14, 99].map(evo_surface_mu), [0.5, 0.5, 0.3, 0.5, 0.5, 1.0, 1.0]);
    assert_eq!(evo_tread_factor(1, evo_tread::SHALLOW), 1.0);
    assert_eq!(evo_tread_factor(8, evo_tread::STUDDED), 1.0);
    assert_eq!(evo_tread_factor(8, evo_tread::SHALLOW), 0.6);
    assert_eq!(evo_tread_factor(10, evo_tread::STUDDED), 0.6);
    assert_eq!(evo_tread_factor(14, 2.0), 1.0);
}

#[test]
fn a_trks_gear_i_is_gear_i_plus_1_park_reverse_neutral_then_first() {
    let s = spec();
    assert_eq!(evo_gear_ratio(&s, gear::PARK), 0.0);
    assert_eq!(evo_gear_ratio(&s, gear::REVERSE), -2.3);
    assert_eq!(evo_gear_ratio(&s, gear::NEUTRAL), 0.0);
    assert_eq!(evo_gear_ratio(&s, gear::FIRST), 3.0);
    assert_eq!(evo_gear_ratio(&s, 7), 0.7);
    assert_eq!(evo_gear_ratio(&s, 8), 0.0);
}

#[test]
fn torque_table_an_entry_every_500_rpm_linear_between() {
    assert_eq!(evo_torque_at(&[200.0, 250.0, 220.0], 0.0), 200.0);
    assert_eq!(evo_torque_at(&[200.0, 250.0, 220.0], 250.0), 225.0);
    assert_eq!(evo_torque_at(&[200.0, 250.0, 220.0], 750.0), 235.0);
    // Past the last entry, the last entry.
    assert_eq!(evo_torque_at(&[200.0, 250.0, 220.0], 4000.0), 220.0);
}

#[test]
fn drivetrain_inertia() {
    let s = spec();
    let fr = 3.7;
    let ratio = 3.0 * 0.8 * fr;
    near(evo_drive_inertia(&s, gear::FIRST, fr), (1.1 + 0.8) * ratio * ratio + 1.2 * fr * fr + 11.0, 1e-9);
}

#[test]
fn gearbox_up_at_the_upshift_rpm_past_the_shift_speed_down_under_the_downshift_rpm_park_holds_the_brakes() {
    let s = spec();
    let mut b = create_control_state(gear::FIRST);
    // 4,600 rpm in first on 1.4 ft tires: 41 mph at the wheels.
    step_evo_gearbox(&mut b, &s, 4600.0, 30.0, 3.7, 1.4, true);
    assert_eq!(b.gear, gear::FIRST, "the speed is not yet past the upshift speed");
    step_evo_gearbox(&mut b, &s, 4600.0, 62.0, 3.7, 1.4, true);
    assert_eq!(b.gear, gear::FIRST + 1);
    step_evo_gearbox(&mut b, &s, 1500.0, 5.0, 3.7, 1.4, true);
    assert_eq!(b.gear, gear::FIRST);
    // The automatic does not go below first.
    step_evo_gearbox(&mut b, &s, 1000.0, 0.0, 3.7, 1.4, true);
    assert_eq!(b.gear, gear::FIRST);
    let mut manual = create_control_state(gear::NEUTRAL);
    manual.shift_request = -1;
    step_evo_gearbox(&mut manual, &s, 1000.0, 0.0, 3.7, 1.4, false);
    assert_eq!(manual.gear, gear::REVERSE);
    manual.shift_request = -1;
    step_evo_gearbox(&mut manual, &s, 1000.0, 0.0, 3.7, 1.4, false);
    assert_eq!(manual.gear, gear::PARK);
    assert_eq!([manual.brake_front, manual.brake_rear], [1.0, 1.0]);
}

#[test]
fn wheelspin_decays_within_the_threshold_grows_past_it_capped_at_100() {
    assert_eq!(evo_step_slip(0.0, 10.0, 0.0, 1.75, 1000.0, true, 90.0, 1.0 / 60.0), 0.0);
    let grown = evo_step_slip(0.0, 100000.0, 0.0, 1.75, 1000.0, true, 90.0, 1.0 / 60.0);
    assert!(grown > 1.0);
    assert_eq!(evo_step_slip(99.0, 1e9, 0.0, 1.75, 1000.0, true, 1.0, 1.0), 100.0);
}

#[test]
fn differentials_open_force_sensing_slip_sensing() {
    let mut sh = [0.5, 0.5];
    evo_differential(0.0, &mut sh, 100.0, 300.0, 0.0, 0.0);
    assert_eq!(sh, [0.5, 0.5]);
    evo_differential(1.0, &mut sh, 300.0, 100.0, 0.0, 0.0);
    assert_eq!(sh, [0.0, 1.0]);
    evo_differential(1.0, &mut sh, -1.0, 100.0, 0.0, 0.0);
    assert_eq!(sh, [0.5, 0.5]);
    evo_differential(2.0, &mut sh, 0.0, 0.0, 20.0, 10.0);
    assert!((sh[0] - (0.5 - 10.0 / 30.0)).abs() < 1e-12 && (sh[0] + sh[1] - 1.0).abs() < 1e-12);
    evo_differential(2.0, &mut sh, 0.0, 0.0, 10.0, 12.0);
    assert_eq!(sh, [0.5, 0.5]);
}

#[test]
fn centre_split_torque_pct_or_drive_type_2_moving_0_1_a_step_to_the_axle_that_slips_less() {
    let s = EvoVehicleSpec { drive_type: 2.0, ..spec() };
    let (mut off, mut split) = ([0.0, 0.0], [0.4, 0.6]);
    evo_centre_split(&s, &mut off, &mut split, &[10.0, 10.0, 0.0, 0.0]);
    assert!((split[0] - 0.3).abs() < 1e-12 && (split[1] - 0.7).abs() < 1e-12);
    evo_centre_split(&EvoVehicleSpec { drive_type: 1.0, ..s }, &mut off, &mut split, &[10.0, 10.0, 0.0, 0.0]);
    assert_eq!(split, [0.4, 0.6]);
}

#[test]
fn evo_2_pulls_an_airborne_vehicle_down_at_1_75_g_evo_1_at_1_g() {
    for (rules, g) in [(&*EVO1_RULES, 32.174), (&*EVO2_RULES, 56.3045)] {
        let mut v = vehicle(rules, [4000.0, 400.0, 4000.0], gear::FIRST);
        v.run(0.5, KeyInput::default());
        assert!((v.state.bvel[1] + g * 0.5).abs() < 0.5, "{:?}: {}", rules.base.id, v.state.bvel[1]);
    }
}

#[test]
fn evo_2s_default_cg_is_2_ft_forward_of_evo_1s_a_translated_truck_keeps_mtm2s() {
    let (g, s) = (EvoGeometry::default(), EvoSetup::default());
    assert_eq!(create_evo_params(&spec(), &EVO1_RULES, &g, &s).cg_offset[2], 0.0);
    assert_eq!(create_evo_params(&spec(), &EVO2_RULES, &g, &s).cg_offset[2], 2.0);
    let translated = evo_spec_from_mtm2(&Mtm2SpecInput::default());
    assert_eq!(create_evo_params(&translated, &EVO2_RULES, &g, &s).cg_offset, [0.0, -3.0, 0.0]);
}

#[test]
fn a_dropped_vehicle_lands_comes_to_rest_and_stays_finite() {
    for rules in [&*EVO1_RULES, &*EVO2_RULES] {
        let mut v = vehicle(rules, [4000.0, 104.0, 4000.0], gear::FIRST);
        v.run(6.0, KeyInput::default());
        let s = &v.state;
        assert!(s.pos.iter().chain(&s.bvel).chain(&s.rates).chain([&s.rpm]).all(|x| x.is_finite()));
        assert!(s.tires.iter().all(|t| t.on_ground), "{:?}", rules.base.id);
        assert!(hypot3(s.bvel[0], s.bvel[1], s.bvel[2]) < 0.5, "{:?} {:?}", rules.base.id, s.bvel);
    }
}

#[test]
fn with_the_throttle_held_it_drives_forward_and_shifts_up() {
    let mut v = vehicle(&EVO2_RULES, [4000.0, 104.0, 4000.0], gear::FIRST);
    v.run(2.0, KeyInput::default());
    v.run(10.0, KeyInput { accelerate: true, ..Default::default() });
    let s = &v.state;
    assert!(s.bvel[2] > 20.0, "{}", s.bvel[2]);
    assert!(s.pos[2] > 4050.0);
    assert!(s.controls.gear > gear::FIRST);
    assert!((s.pos[0] - 4000.0).abs() < 20.0, "straight ahead");
}

#[test]
fn an_mtm_truck_translated_to_the_evo_model_keeps_mtm2s_figures() {
    let s = evo_spec_from_mtm2(&Mtm2SpecInput::default());
    assert_eq!(s.dry_weight_lb + s.axle_weight_lb[0] + s.axle_weight_lb[1], 10000.0);
    assert_eq!(s.inertia, [5000.0, 5000.0, 7500.0]);
    assert_eq!(evo_gear_ratio(&s, gear::FIRST), 40.467);
    assert_eq!(evo_gear_ratio(&s, gear::REVERSE), -60.0);
    assert_eq!(s.max_gear, 6.0);
    assert_eq!(s.redline, 8500.0);
    near(evo_torque_at(&s.torque_table, 4000.0), 1700.0 * ((-2.367e-8 * 4000.0 + 9.467e-5) * 4000.0 + 0.905), 1e-6);
    assert!(s.rear_steer);
}

#[test]
fn the_garages_settings_change_the_figures_as_the_games_setters_do() {
    let base = evo_spec_from_mtm2(&Mtm2SpecInput::default());
    let evo = EvoVehicleSpec {
        game: 2,
        cg_offset: None,
        cg_modifier: [0.0, 0.0, 0.0],
        final_drive: 4.0,
        tire_cf: [2.0; 4],
        torque_pct: [0.4, 0.6],
        ..base
    };
    let garage = |g: EvoGarage| apply_evo_garage(&evo, Some(&g), 2.0);
    // setSprings runs for every vehicle (0x508cd0): no garage is the default setting, 0.5, never the .TRK's rate.
    assert_eq!(apply_evo_garage(&evo, None, 2.0).spring_rate, evo_springs(&evo, 0.5, 2.0).spring_rate, "no garage");
    assert_eq!(garage(EvoGarage::default()).spring_rate, evo_springs(&evo, 0.5, 2.0).spring_rate, "an unset setting");
    assert_eq!(apply_evo_garage(&evo, None, 2.0).final_drive, evo.final_drive);
    // Axle ratio: (1 - s) * 1.5 + 0.25 of the final drive; 0.5 is the vehicle's own.
    assert_eq!(garage(EvoGarage { axle_ratio: Some(0.5), ..Default::default() }).final_drive, 4.0);
    assert_eq!(garage(EvoGarage { axle_ratio: Some(0.0), ..Default::default() }).final_drive, 7.0);
    assert_eq!(garage(EvoGarage { axle_ratio: Some(1.0), ..Default::default() }).final_drive, 1.0);
    // Torque split: the rear's share; brake balance as given; handling the front tires' CF times 1 + 0.75 s.
    assert_eq!(garage(EvoGarage { torque_split: Some(0.75), ..Default::default() }).torque_pct, [0.25, 0.75]);
    assert_eq!(garage(EvoGarage { brake_balance: Some(0.3), ..Default::default() }).brake_balance, 0.3);
    assert_eq!(garage(EvoGarage { handling: Some(1.0), ..Default::default() }).tire_cf, [3.5, 3.5, 2.0, 2.0]);
    assert_eq!(evo.tire_cf, [2.0; 4], "the vehicle's own figures are left as they were");
    // Springs: p = 1 - s, sag = min(maxcompr) * (0.5 - 0.4 * (0.5 - p)); each axle carries its share of the sprung
    // weight on two springs.
    let springs = evo_springs(&evo, 0.5, 2.0);
    let sag = evo.max_compr[0].min(evo.max_compr[1]) * 0.5;
    let sprung = evo.dry_weight_lb + evo.axle_weight_lb[0] + evo.axle_weight_lb[1];
    let (zf, zr) = (evo.wheel_anchors[0][2], evo.wheel_anchors[2][2]);
    near(springs.spring_rate[0], sprung * (2.0 - zr) / (zf - zr) * 0.5 / sag, 1e-6);
    near(springs.damping[1], 3.5 * springs.spring_rate[1].sqrt(), 1e-9);
    assert!(evo_springs(&evo, 1.0, 2.0).spring_rate[0] > springs.spring_rate[0], "1 (hard) sags less");
    assert!(evo_springs(&evo, 0.0, 2.0).spring_rate[0] < springs.spring_rate[0], "0 (soft) sags more");
    assert_eq!(springs.sag_ft, sag);
    // The CG over the front right wheel's full droop: + sag + modifier + 0.25 ft (EVO2_PHYSICS.md 2).
    let params =
        create_evo_params(&apply_evo_garage(&evo, None, 2.0), &EVO2_RULES, &EvoGeometry::default(), &EvoSetup::default());
    near(params.cg_offset[1], evo.wheel_anchors[0][1] + sag + 0.25, 1e-9);
    assert_eq!(EVO2_RULES.roll_pitch_damping, Some(-0.05));
    assert_eq!(EVO1_RULES.roll_pitch_damping, None);
    assert!(EVO2_RULES.two_way_checkpoints);
    assert!(!EVO1_RULES.two_way_checkpoints);
}

/// Not in the TS test: the session's init payload reads into the inputs (camelCase, `tireCF`, `cgOffset: null`).
#[test]
fn the_inputs_read_from_a_session_payload() {
    let spec = spec();
    let json = serde_json::json!({
        "game": 2, "dryWeightLb": spec.dry_weight_lb, "fuelWeightLb": 0, "axleWeightLb": [500, 500],
        "inertia": spec.inertia, "refArea": spec.ref_area, "cy": 5, "cl": 0.1, "cd": 0.4, "clp": -0.2, "cmq": -0.2,
        "cnr": -0.4, "cgModifier": [0, 0, 0], "cgOffset": null, "maxBrakePct": 1, "brakeBalance": 0.5, "driveType": 1,
        "torquePct": [0.4, 0.6], "axleBias": [1, 1], "slipDiffType": [1, 2], "springRate": spec.spring_rate,
        "damping": spec.damping, "maxCompr": [1.25, 1.25], "maxAngle": [0.5, 0.5], "springArmFt": 5,
        "tireCF": [1.75, 1.75, 1.75, 1.75], "gearRatios": spec.gear_ratios, "gearInertia": spec.gear_inertia,
        "maxGear": 7, "finalDrive": 3.7, "axleRatio": 1, "xfrLowRatio": 2.7, "redline": 5600, "upshiftRpm": 4500,
        "dnshiftRpm": 2000, "torqueTable": spec.torque_table, "rearSteer": false, "wheelAnchors": spec.wheel_anchors,
        "scrapePoints": spec.scrape_points,
    });
    let read: EvoVehicleSpec = serde_json::from_value(json).unwrap();
    assert_eq!(read, spec);
    let garage: EvoGarage = serde_json::from_value(serde_json::json!({ "springs": 0.3, "handling": null, "tread": 2 })).unwrap();
    assert_eq!(garage, EvoGarage { springs: Some(0.3), ..Default::default() });
    let setup: EvoSetup = serde_json::from_value(serde_json::json!({ "tread": 2, "tireCFModifier": 1.1 })).unwrap();
    assert_eq!((setup.tread, setup.tire_cf_modifier), (Some(2.0), Some(1.1)));
}

// From test/evo-ground.test.ts (its other test is the MTM2 terrain's fine grid, ported with mtm2).
#[test]
fn the_sub_grid_keeps_the_corners_keeps_a_slope_straight_and_rounds_a_crest() {
    let mut corners = vec![0u16; 65536];
    // A slope along x: 32 units a column. A crest along z: one row raised by 3200 units (100 ft).
    for row in 0..256 {
        for col in 0..256 {
            corners[row * 256 + col] = (1000 + col * 32 + if row == 100 { 3200 } else { 0 }) as u16;
        }
    }
    let fine = evo_smooth_heights(&corners);
    let at = |row: usize, col: usize, sz: usize, sx: usize| fine[(row * 4 + sz) * 1024 + col * 4 + sx];
    assert_eq!(at(10, 10, 0, 0), corners[10 * 256 + 10]);
    assert_eq!([1, 2, 3].map(|k| at(10, 10, 0, k)), [1000 + 320 + 8, 1000 + 320 + 16, 1000 + 320 + 24]);
    // Beside the crest the spline overshoots below the plain slope first (Catmull-Rom's dip), then rises to it.
    assert!(at(98, 10, 2, 0) < 1000 + 320, "the dip before the crest");
    assert!(at(99, 10, 2, 0) > 1000 + 320 + 1600, "the crest's shoulder rounded up above the straight line's half");
}

// From test/evo-parts.test.ts (its PARTS.TXT reading is openphotex's, ported there).
#[test]
fn fitted_parts_drag_torque_weight_in_pounds_and_as_a_share_a_lift_kit() {
    let text = [
        "partCount", "3",
        "--- Part 1 ---", "Name", "Supercharger", "Code", "Supercharger", "Type", "Engine", "Cost", "2995",
        "Aero Mod", "0.0", "Brake Mod", "0.0", "CG Mod", "0.0", "Tire CF Mod", "0.0", "Torque Mod", "0.2", "Weight Mod",
        "50", "Models", "", "Prerequisite", "", "Incompatible", "", "Incompatible Trucks", "", "Team Requirement", "None",
        "Notes", "",
        "--- Part 2 ---", "Name", "Carbon body", "Code", "CarbonFiberBody", "Type", "Chassis", "Cost", "9000",
        "Aero Mod", "-0.05", "Brake Mod", "0.0", "CG Mod", "0.0", "Tire CF Mod", "0.0", "Torque Mod", "0.0",
        "Weight Mod", "-0.03", "Models", "", "Prerequisite", "", "Incompatible", "", "Incompatible Trucks", "",
        "Team Requirement", "None", "Notes", "",
        "--- Part 3 ---", "Name", "12 lift", "Code", "12LiftKit", "Type", "Suspension", "Cost", "1500",
        "Aero Mod", "0.0", "Brake Mod", "0.0", "CG Mod", "0.0", "Tire CF Mod", "0.02", "Torque Mod", "0.0", "Weight Mod",
        "0.0", "Models", "", "Prerequisite", "", "Incompatible", "", "Incompatible Trucks", "", "Team Requirement", "None",
        "Notes", "",
        "signature: 0 0 // WARNING: Do not edit this file",
    ]
    .join("\r\n");
    let parts = openphotex::evo::parts::parse_evo_parts_text(&text);
    // The TS builds its base from an empty manifest: every figure the default.
    let empty = parse_evo_trk(b"version\r\n7\r\ntruckName\r\nEmpty", "EMPTY.TRK").unwrap();
    let base = EvoVehicleSpec {
        cd: 0.4,
        dry_weight_lb: 4000.0,
        axle_weight_lb: [500.0, 500.0],
        torque_table: vec![100.0, 200.0],
        wheel_anchors: [[2.0, -1.0, 4.0], [-2.0, -1.0, 4.0], [2.0, -1.0, -4.0], [-2.0, -1.0, -4.0]],
        ..evo_spec_from_trk(&empty)
    };
    let r = apply_evo_parts(&base, &["Supercharger", "CarbonFiberBody", "12LiftKit", "NoSuchPart"], &parts);
    near(r.spec.cd, 0.38, 1e-9);
    assert_eq!(r.spec.torque_table.iter().map(|t| (t * 1000.0).round() / 1000.0).collect::<Vec<_>>(), [120.0, 240.0]);
    // 4000 + (4000 + 1000) * -0.03 + 50; the tire CF modifier has no effect.
    near(r.spec.dry_weight_lb, 3900.0, 1e-9);
    assert_eq!(r.lift_ft, 1.0);
    assert_eq!(r.spec.wheel_anchors[0][1], -2.0);
    assert_eq!(r.tire_model_base, None);
    assert_eq!(r.spec.tire_cf, base.tire_cf);
}

/// From test/stock.test.ts: every stock .TRK maps to the Evo model. Reads `<games>/evo1/TRUCK.POD` and
/// `<games>/evo2/TRUCK.POD` (OPENPHOTEX_GAMES, else ~/games); skipped when absent.
#[test]
fn every_stock_trk_maps_to_the_evo_model() {
    use openphotex::evo::trk::is_evo_trk;
    use openphotex::pod::{find_pod_entries_by_extension, parse_pod, read_pod_entry};
    let games = std::env::var_os("OPENPHOTEX_GAMES")
        .map(std::path::PathBuf::from)
        .unwrap_or_else(|| std::path::Path::new(&std::env::var_os("HOME").unwrap_or_default()).join("games"));
    for (game, expected) in [("evo1", 121), ("evo2", 150)] {
        let path = games.join(game).join("TRUCK.POD");
        let Ok(bytes) = std::fs::read(&path) else {
            eprintln!("no {}, skipped", path.display());
            continue;
        };
        let pod = parse_pod(&bytes).unwrap();
        let rules = evo_rules(Some(game));
        let mut count = 0;
        for entry in find_pod_entries_by_extension(&pod, ".TRK") {
            let data = read_pod_entry(&bytes, entry.offset, entry.length).unwrap();
            if !is_evo_trk(data) {
                continue;
            }
            let spec = evo_spec_from_trk(&parse_evo_trk(data, &entry.name).unwrap());
            let geometry = EvoGeometry { tire_radius_ft: Some(1.5), tire_width_ft: Some(1.0) };
            let p = create_evo_params(&spec, rules, &geometry, &EvoSetup::default());
            let mut figures = vec![p.weight_lb];
            figures.extend(p.inertia.iter().chain(&p.spring).chain(&p.damper).chain(&p.cg_offset));
            figures.extend([spec.final_drive, spec.redline]);
            figures.extend(spec.tire_cf);
            assert!(figures.iter().all(|v| v.is_finite()) && p.weight_lb > 0.0, "{}", entry.name);
            assert!(
                spec.torque_table.len() >= 2 && spec.gear_ratios.len() >= 4 && spec.max_gear >= 4.0,
                "{}",
                entry.name
            );
            assert!(
                spec.torque_table.len() as f64 * 500.0 > spec.redline - 500.0,
                "{}: the table reaches the redline",
                entry.name
            );
            count += 1;
        }
        assert_eq!(count, expected, "{game}");
    }
}

struct Drive<F: Fn(&mut TruckDriveline)>(F);
impl<F: Fn(&mut TruckDriveline)> DrivelineHook for Drive<F> {
    fn drive(&self, t: &mut TruckDriveline) {
        (self.0)(t)
    }
}

#[test]
fn a_hosts_own_driveline_has_the_gears_the_forces_and_the_transfer_case() {
    let mut v = vehicle(&EVO2_RULES, [4000.0, 27.0, 4000.0], gear::FIRST);
    let mut run = |v: &mut Vehicle, hook: &dyn DrivelineHook, steps: usize| {
        for _ in 0..steps {
            let ctx = StepContext { driveline: Some(hook), ..StepContext::new(&v.ground, true, 1, false) };
            step_evo_truck(&mut v.state, &v.params, &ctx, 1.0 / 60.0);
            post_step_evo_truck(&mut v.state.base, &v.params.base, &v.ground, 1.0 / 60.0);
        }
    };
    v.state.evo.handbrake = true;
    let grip = std::cell::Cell::new(0.0);
    run(&mut v, &Drive(|t| {
        assert_eq!(t.brake_rear, 0.0);
        if t.wheels[2].on_ground {
            grip.set(t.wheels[2].grip);
        }
    }), 120);
    // The handbrake takes nothing off the rear tires' grip here: 1.75 on their share of 4000 lb.
    assert!(grip.get() > 900.0 && grip.get() < 2200.0, "{}", grip.get());
    run(&mut v, &Drive(|t| {
        (t.gear, t.rpm, t.transfer, t.driving) = (6, 3210.0, 2, true);
        for w in &mut t.wheels {
            w.spin = 11.0;
            w.force = if w.on_ground { 200.0 } else { 0.0 };
        }
    }), 180);
    let s = &v.state;
    assert_eq!((s.controls.gear, s.rpm, s.evo.transfer), (6, 3210.0, 2));
    assert!(s.tires.iter().all(|t| t.spin == 11.0));
    assert!(s.bvel[2] > 12.0 && s.bvel[2] < 20.0, "{}", s.bvel[2]);
}
