//! Port of test/sim-mtm2-rules.test.ts: the rules that differ in Monster Truck Madness 1 (constants.rs `Mtm2Rules`;
//! OpenMTM2 docs/MTM1_MONSTER_EXE_ANALYSIS.md 4.3). MTM2's are the default everywhere and must not move.

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::mtm2::*;

const DT: f64 = 1.0 / 60.0;

#[test]
fn the_two_rule_sets_by_name_an_unknown_name_is_mtm2s() {
    assert!(std::ptr::eq(sim_rules(Some("mtm1")), &MTM1_RULES));
    assert!(std::ptr::eq(sim_rules(Some("mtm2")), &MTM2_RULES));
    assert!(std::ptr::eq(sim_rules(None), &MTM2_RULES));
    assert!(std::ptr::eq(sim_rules(Some("else")), &MTM2_RULES));
    let r = &MTM2_RULES;
    assert_eq!(
        (r.id, r.water_drag_density, r.deep_water, r.weather_grip, r.crash_damage, r.wheel_impact, r.wheel_spin_climb, r.wheel_spin_needs_ground),
        (RulesId::Mtm2, 0.15, true, true, true, WheelImpact::Half, 0.05, true)
    );
    let r = &MTM1_RULES;
    assert_eq!(
        (r.id, r.water_drag_density, r.deep_water, r.weather_grip, r.crash_damage, r.wheel_impact, r.wheel_spin_climb, r.wheel_spin_needs_ground),
        (RulesId::Mtm1, 1.0, false, false, false, WheelImpact::Smaller, 0.1, false)
    );
    assert!(r.air_pitch_control.is_none() && r.triangles.is_none() && r.tick_s.is_none());
}

#[test]
fn water_mtm1_has_no_deep_water_below_the_level_and_its_water_drags_at_density_1() {
    let terrain = || create_terrain_256(vec![5; 65536], None).unwrap();
    let map = || create_surface_map(vec![1; 65536], vec![100, 712, 300], 256).unwrap();
    let g = |w: i32, rules: &Mtm2Rules| create_terrain_ground(terrain(), Some(map()), w, Some(12.0), rules);
    assert_eq!(g(0, &MTM2_RULES).surface(1.0, 0.0, 1.0), 1300);
    assert_eq!(g(0, &MTM1_RULES).surface(1.0, 0.0, 1.0), 712);
    assert_eq!(g(weather::SNOW, &MTM1_RULES).surface(1.0, 0.0, 1.0), 712);
    assert_eq!(surface_drag_density(3, None), 0.15);
    assert_eq!(surface_drag_density(3, Some(MTM1_RULES.water_drag_density)), 1.0);
    assert_eq!(surface_drag_density(2, Some(MTM1_RULES.water_drag_density)), AIR_DENSITY);
}

#[test]
fn weather_rain_and_snow_cut_the_grip_under_mtm2s_rules_only() {
    let grip = |w: i32, rules: &Mtm2Rules| {
        ground_weather_grip(&create_terrain_ground(create_terrain_256(vec![5; 65536], None).unwrap(), None, w, None, rules))
    };
    assert_eq!(grip(weather::RAIN, &MTM2_RULES), 0.8);
    assert_eq!(grip(weather::SNOW, &MTM2_RULES), 0.6);
    assert_eq!(grip(weather::RAIN, &MTM1_RULES), 1.0);
    assert_eq!(grip(weather::SNOW, &MTM1_RULES), 1.0);
    // A ground a host built without rules is MTM2's.
    assert_eq!(ground_weather_grip(&MockGround { weather: weather::RAIN, water: None, water_at: None }), 0.8);
}

#[test]
fn a_tire_against_a_tire_the_velocity_the_force_is_made_from() {
    let v = |a: T3, b: T3, r: &Mtm2Rules| impact_velocity(&a, &b, &[b[0] - a[0], b[1] - a[1], b[2] - a[2]], r);
    assert_eq!(v([0.0; 3], [-10.0, 0.0, 4.0], &MTM2_RULES), [-5.0, 0.0, 2.0]);
    assert_eq!(v([0.0; 3], [-10.0, 0.0, 4.0], &MTM1_RULES), [-10.0, 0.0, 4.0]);
    assert_eq!(v([10.0, 0.0, 0.0], [-10.0, 0.0, 0.0], &MTM1_RULES), [-10.0, 0.0, 0.0]);
    assert_eq!(v([10.0, 0.0, 0.0], [-10.0, 0.0, 0.0], &MTM2_RULES), [-10.0, 0.0, 0.0]);
    assert_eq!(v([0.0, 0.0, 50.0], [0.0, 0.0, 52.0], &MTM1_RULES), [0.0, 0.0, 2.0]);
    assert_eq!(v([8.0, 0.0, -3.0], [2.0, 0.0, 1.0], &MTM1_RULES), [-6.0, 0.0, -3.0]);
}

#[test]
fn wheels_against_wheels_a_truck_sliding_into_a_standing_ones_tires_is_hit_twice_as_hard_in_mtm1() {
    let ground = flat_ground(50);
    let c = ctx(&ground, false);
    let hit = |rules: &Mtm2Rules| {
        let make = |x: f64| {
            let p = params_with(&TRK_HULL);
            (create_truck_state(&[x, 106.2, 1000.0], 0.0, gear::NEUTRAL, Some(&p)), p)
        };
        let (mut a, mut b) = (make(1000.0), make(1100.0));
        for _ in 0..90 {
            for t in [&mut a, &mut b] {
                step_truck(&mut t.0, &t.1, &c, DT);
                post_step_truck(&mut t.0, &t.1, &ground, DT);
            }
        }
        for t in [&mut a, &mut b] {
            t.0.bvel = [0.0; 3];
            t.0.rates = [0.0; 3];
            t.0.ext_force = [0.0; 3];
            t.0.ext_moment = [0.0; 3];
        }
        b.0.pos[0] = a.0.pos[0] + 9.0;
        b.0.bvel[0] = -5.0;
        let met = collide_trucks(TruckBody { s: &mut a.0, p: &a.1 }, TruckBody { s: &mut b.0, p: &b.1 }, DT, rules, 8192.0);
        assert_eq!(met, TruckContact { hull: false, wheels: true });
        (a.0.ext_force[0], b.0.ext_force[0])
    };
    let (mtm2, mtm1) = (hit(&MTM2_RULES), hit(&MTM1_RULES));
    assert!(mtm2.0 < 0.0 && mtm2.1 > 0.0);
    assert!((mtm1.0 / mtm2.0 - 2.0).abs() < 1e-6, "MTM1 {} against MTM2 {}", mtm1.0, mtm2.0);
    assert!((mtm1.1 / mtm2.1 - 2.0).abs() < 1e-6);
}

#[test]
fn tire_size_mtms_3_ft_by_4_ft_unless_another_games_vehicle_gives_its_own() {
    let setup = Mtm2TruckSetup::default();
    let stock = create_truck_params(&Mtm2TruckGeometry::default(), &setup);
    assert_eq!([stock.tire_radius_ft, stock.tire_width_ft], [3.0, 4.0]);
    let car = create_truck_params(
        &Mtm2TruckGeometry { tire_radius_ft: Some(1.1), tire_width_ft: Some(1.2), ..Default::default() },
        &setup,
    );
    assert_eq!([car.tire_radius_ft, car.tire_width_ft], [1.1, 1.2]);
    let zero = Mtm2TruckGeometry { tire_radius_ft: Some(0.0), tire_width_ft: None, ..Default::default() };
    assert_eq!(create_truck_params(&zero, &setup).tire_radius_ft, 3.0);
    let ground = flat_ground(50);
    let c = ctx(&ground, false);
    let rest = |p: &Mtm2TruckParams| {
        let mut s = create_truck_state(&[1000.0, 108.0, 1000.0], 0.0, gear::NEUTRAL, Some(p));
        for _ in 0..240 {
            step_truck(&mut s, p, &c, DT);
            post_step_truck(&mut s, p, &ground, DT);
        }
        s.pos[1]
    };
    let (hi, lo) = (rest(&stock), rest(&car));
    assert!(lo.is_finite() && lo < hi - 1.0, "small tires rest at {lo}, MTM's at {hi}");
}

// Optional handling (air_pitch_control, air_rotation_damping, ground_yaw_damping), which neither game has: left out,
// or at its neutral value, the step is the game's to the bit.
fn handling(rules: &Mtm2Rules, pos: T3, setup: impl Fn(&mut Mtm2TruckState), steps: usize, settle: usize) -> Mtm2TruckState {
    let ground = create_terrain_ground(flat_terrain(50), None, 0, None, rules);
    let p = create_truck_params(&Mtm2TruckGeometry::default(), &Mtm2TruckSetup::default());
    let mut s = create_truck_state(&pos, 0.0, gear::FIRST, Some(&p));
    let c = ctx(&ground, true);
    for _ in 0..settle {
        step_truck(&mut s, &p, &c, DT);
        post_step_truck(&mut s, &p, &ground, DT);
    }
    setup(&mut s);
    for _ in 0..steps {
        step_truck(&mut s, &p, &c, DT);
        post_step_truck(&mut s, &p, &ground, DT);
    }
    s
}

const ALOFT: T3 = [1000.0, 400.0, 1000.0];

fn with(f: impl FnOnce(&mut Mtm2Rules)) -> Mtm2Rules {
    let mut r = MTM2_RULES.clone();
    f(&mut r);
    r
}

#[test]
fn optional_handling_neutral_values_are_the_games_handling_to_the_bit() {
    let spin = |s: &mut Mtm2TruckState| {
        s.rates = [0.5, 2.0, 1.0];
        s.bvel = [0.0, 0.0, 40.0];
        s.controls.throttle = 1.0;
    };
    let neutral = with(|r| {
        r.air_pitch_control = Some(0.0);
        r.air_rotation_damping = Some(1.0);
        r.ground_yaw_damping = Some(1.0);
    });
    for pos in [ALOFT, [1000.0, 106.0, 1000.0]] {
        let (a, b) = (handling(&MTM2_RULES, pos, spin, 90, 0), handling(&neutral, pos, spin, 90, 0));
        assert_eq!((b.rates, b.bvel, b.pos, b.euler), (a.rates, a.bvel, a.pos, a.euler));
    }
}

#[test]
fn optional_handling_less_damping_in_the_air_keeps_a_spin_going() {
    let pitch = |s: &mut Mtm2TruckState| s.rates = [0.0, 2.0, 0.0];
    let game = handling(&MTM2_RULES, ALOFT, pitch, 30, 0);
    let light = handling(&with(|r| r.air_rotation_damping = Some(0.25)), ALOFT, pitch, 30, 0);
    assert!(game.rates[1] > 0.6 && game.rates[1] < 1.2, "{}", game.rates[1]);
    assert!(light.rates[1] > 1.5, "{}", light.rates[1]);
    let grounded = |rules: &Mtm2Rules| {
        handling(rules, [1000.0, 106.0, 1000.0], |s| {
            s.rates = [0.0, 0.0, 1.0];
            s.bvel = [0.0, 0.0, 30.0];
        }, 60, 120)
    };
    assert_eq!(grounded(&with(|r| r.air_rotation_damping = Some(0.25))).rates, grounded(&MTM2_RULES).rates);
}

#[test]
fn optional_handling_in_the_air_the_throttle_lifts_the_nose_and_the_brakes_drop_it() {
    let pedal = |throttle: f64, brake: f64| {
        handling(&with(|r| r.air_pitch_control = Some(4.0)), ALOFT, |s| {
            s.controls.throttle = throttle;
            s.controls.brake_front = brake;
            s.controls.brake_rear = brake;
        }, 6, 0)
    };
    assert!(pedal(1.0, 0.0).rates[1] < -0.2, "nose up");
    assert!(pedal(0.0, 1.0).rates[1] > 0.2, "nose down");
    assert_eq!(pedal(0.0, 0.0).rates[1], 0.0);
    assert_eq!(handling(&MTM2_RULES, ALOFT, |s| s.controls.throttle = 1.0, 6, 0).rates[1], 0.0);
}

#[test]
fn optional_handling_less_yaw_damping_with_the_wheels_down() {
    let turn = |rules: &Mtm2Rules| {
        handling(rules, [1000.0, 106.0, 1000.0], |s| {
            s.rates = [0.0, 0.0, 1.5];
            s.bvel = [0.0, 0.0, 30.0];
        }, 6, 120)
    };
    assert!(turn(&with(|r| r.ground_yaw_damping = Some(0.5))).rates[2].abs() > turn(&MTM2_RULES).rates[2].abs());
    let aloft = |rules: &Mtm2Rules| handling(rules, ALOFT, |s| s.rates = [0.0, 0.0, 1.5], 30, 0);
    assert_eq!(aloft(&with(|r| r.ground_yaw_damping = Some(0.5))).rates[2], aloft(&MTM2_RULES).rates[2]);
}
