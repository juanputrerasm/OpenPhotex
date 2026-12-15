//! Port of test/sim-mtm2-recovery.test.ts: MTM2 stuck trucks: reset, helicopter and flight (OpenMTM2
//! docs/MTM2_PHYSICS.md §10.3).

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::mtm2::*;

const DT: f64 = 1.0 / 60.0;

fn setup() -> (TerrainGround, Mtm2TruckParams) {
    (flat_ground(50), params_with(&scrape_points()))
}

fn straight(start: T3, end: T3) -> CourseSegment {
    CourseSegment::Straight(CourseStraight {
        ctype: 1, cspeed_type: 0, start, end, dec_point: 20.0, speed: 50.0, speed_limit: 0.0, track_width: 40.0, last_entry: false,
    })
}

fn rc(racing: bool, player: bool, autopilot: bool, difficulty: i32, summit: bool, segment: Option<CourseSegment>) -> RecoveryContext {
    RecoveryContext { racing, player, autopilot, difficulty, summit, segment, ..Default::default() }
}

fn run(s: &mut Mtm2TruckState, p: &Mtm2TruckParams, g: &TerrainGround, recovery: &RecoveryContext, seconds: f64, mut on_step: impl FnMut(&Mtm2TruckState, f64)) {
    let c = StepContext { recovery: Some(*recovery), ..ctx(g, true) };
    for i in 0..js_round(seconds / DT) as usize {
        step_truck(s, p, &c, DT);
        post_step_truck(s, p, g, DT);
        on_step(s, i as f64 * DT);
    }
}

#[test]
fn a_flipped_player_truck_is_reset_once_it_comes_to_rest() {
    let (g, p) = setup();
    let mut s = create_truck_state(&[1000.0, 106.0, 1000.0], 0.0, gear::FIRST, Some(&p));
    s.euler[1] = std::f64::consts::PI;
    let r = rc(true, true, false, 1, false, Some(straight([900.0, 100.0, 900.0], [1000.0, 100.0, 1500.0])));
    let (mut reset_at, mut y_before, mut min_timer) = (-1.0, s.pos[1], 0.0f64);
    run(&mut s, &p, &g, &r, 9.0, |s, t| {
        min_timer = min_timer.min(s.heli_timer);
        if reset_at < 0.0 && s.pos[1] - y_before > 8.0 {
            reset_at = t;
        }
        y_before = s.pos[1];
    });
    assert!(reset_at > 0.3 && reset_at < 3.0, "reset at {reset_at}");
    assert!(min_timer < 0.0, "timer reached {min_timer}");
    assert!(s.euler[1].cos().abs() > 0.9, "upright");
    assert!(wrap_pi(s.euler[2]).abs() < 0.1, "heading {}", s.euler[2]);
    let mut idle = create_truck_state(&[1000.0, 106.0, 1000.0], 0.0, gear::FIRST, Some(&p));
    idle.euler[1] = std::f64::consts::PI;
    run(&mut idle, &p, &g, &RecoveryContext { racing: false, ..r }, 8.0, |_, _| {});
    assert!(idle.euler[1].cos().abs() > 0.9 && idle.euler[1].cos() < 0.0, "still on its roof");
}

#[test]
fn the_helicopter_key_lifts_carries_for_10_s_and_sets_the_truck_down_at_the_segment_start() {
    let (g, p) = setup();
    let mut s = create_truck_state(&[1000.0, 102.5, 1000.0], 1.0, gear::FIRST, Some(&p));
    let r = rc(true, true, false, 1, false, Some(straight([1100.0, 100.0, 1050.0], [1100.0, 100.0, 1550.0])));
    run(&mut s, &p, &g, &r, 5.0, |_, _| {});
    let rest_y = s.pos[1];
    press_helicopter_key(&mut s, false, false);
    assert_eq!(s.heli_timer, -15.0);
    run(&mut s, &p, &g, &r, DT, |_, _| {});
    assert!(s.heli_timer > 14.9 && s.heli_timer <= 15.0, "timer {}", s.heli_timer);
    let start = [s.pos[0], s.pos[2]];
    run(&mut s, &p, &g, &r, 4.9, |_, _| {});
    near(s.pos[0], start[0], 1e-6);
    near(s.pos[2], start[1], 1e-6);
    let mut max_hover: f64 = 0.0;
    run(&mut s, &p, &g, &r, 10.2, |s, _| max_hover = max_hover.max(s.pos[1] - 100.0));
    assert!(max_hover > 25.0, "hover {max_hover}");
    near(s.pos[0], 1100.0, 0.2);
    near(s.pos[2], 1050.0, 0.2);
    near(wrap_pi(s.euler[2]), 0.0, 0.01);
    assert_eq!(s.heli_timer, 0.0);
    run(&mut s, &p, &g, &r, 4.0, |_, _| {});
    near(s.pos[1], rest_y, 0.3);
}

#[test]
fn pressing_the_key_in_flight_drops_the_truck_a_queue_adds_5_s_per_truck() {
    let (g, p) = setup();
    let mut s = create_truck_state(&[1000.0, 102.5, 1000.0], 0.0, gear::FIRST, Some(&p));
    let r = RecoveryContext { others_in_flight: 2.0, ..rc(true, true, false, 1, true, None) };
    press_helicopter_key(&mut s, false, false);
    run(&mut s, &p, &g, &r, DT, |_, _| {});
    assert!(s.heli_timer > 24.9, "timer {}", s.heli_timer);
    press_helicopter_key(&mut s, false, false);
    assert_eq!(s.heli_timer, 0.0);
    press_helicopter_key(&mut s, true, false);
    assert_eq!(s.heli_timer, 0.0);
}

#[test]
fn a_slow_cpu_truck_counts_down_and_the_helicopter_comes_after_5_s() {
    let (g, p) = setup();
    let mut s = create_truck_state(&[1000.0, 102.5, 1000.0], 0.0, gear::FIRST, Some(&p));
    let r = rc(true, false, true, 1, false, Some(straight([900.0, 100.0, 900.0], [900.0, 100.0, 1400.0])));
    let mut lifted_at = -1.0;
    run(&mut s, &p, &g, &r, 7.0, |s, t| {
        if lifted_at < 0.0 && s.heli_timer > 0.0 {
            lifted_at = t;
        }
    });
    assert!(lifted_at > 4.9 && lifted_at < 5.2, "lifted at {lifted_at}");
}

#[test]
fn a_cpu_truck_at_rest_is_neither_reset_nor_lifted_before_the_race_runs() {
    for difficulty in [0, 1, 2] {
        let (g, p) = setup();
        let mut s = create_truck_state(&[1000.0, 102.5, 1000.0], 0.0, gear::PARK, Some(&p));
        let r = rc(false, false, true, difficulty, false, Some(straight([900.0, 100.0, 900.0], [900.0, 100.0, 1400.0])));
        run(&mut s, &p, &g, &r, 8.0, |_, _| {});
        assert_eq!(s.heli_timer, 0.0, "difficulty {difficulty}");
        assert!((s.pos[0] - 1000.0).abs() < 1.0 && (s.pos[2] - 1000.0).abs() < 1.0, "difficulty {difficulty}");
    }
}

#[test]
fn truck_radius_reaches_the_front_right_tires_outer_edge() {
    let (_, p) = setup();
    let hub = p.hubs[0];
    near(truck_radius(&p), (hub[0].abs() + p.tire_width_ft / 2.0).hypot(hub[2] + p.tire_radius_ft), 1e-6);
}

#[test]
fn the_players_stuck_timer_counts_while_lying_on_the_hull_resets_past_5_s_recovers_on_the_wheels() {
    let (g, p) = setup();
    let mut s = create_truck_state(&[1000.0, 110.0, 1000.0], 0.0, gear::FIRST, Some(&p));
    let r = rc(true, true, false, 1, false, None);
    for t in s.tires.iter_mut() {
        t.on_ground = false;
    }
    for _ in 0..299 {
        assert_eq!(update_stuck(&mut s, &p, &g, &r, 3.0, 2, false, DT), None);
    }
    assert!(s.heli_timer < -4.9 && s.heli_timer > -5.0);
    assert_eq!(update_stuck(&mut s, &p, &g, &r, 3.0, 2, false, DT), None);
    assert_eq!(update_stuck(&mut s, &p, &g, &r, 3.0, 2, false, DT), Some(RecoveryAction::Reset));
    near(s.pos[1], 120.0, 1e-6);
    assert_eq!(s.heli_timer, 0.0);
    s.heli_timer = -3.0;
    s.tires[0].on_ground = true;
    update_stuck(&mut s, &p, &g, &r, 3.0, 2, false, 0.5);
    near(s.heli_timer, -2.5, 1e-6);
}

// Community Patch 4 beta 0.55 (OpenMTM2 CP4_EXE_ANALYSIS.md 24.3).
#[test]
fn cp4_055_cpu_self_right_a_computer_truck_on_its_roof_is_righted_in_place_facing_the_given_point() {
    let (g, p) = setup();
    let mut s = create_truck_state(&[1000.0, 106.0, 1000.0], 0.0, gear::FIRST, Some(&p));
    s.euler[1] = std::f64::consts::PI;
    let r = RecoveryContext {
        cpu_self_right: true,
        face_target: Some([1100.0, 100.0, 1000.0]),
        ..rc(true, false, true, difficulty::ROOKIE, false, Some(straight([900.0, 100.0, 900.0], [1000.0, 100.0, 1500.0])))
    };
    let (mut reset_at, mut y_before, mut lifted, mut x0) = (-1.0, s.pos[1], false, s.pos[0]);
    run(&mut s, &p, &g, &r, 4.0, |s, t| {
        lifted |= s.heli_timer > 0.0;
        if reset_at < 0.0 && s.pos[1] - y_before > 8.0 {
            reset_at = t;
            x0 = s.pos[0];
        }
        y_before = s.pos[1];
    });
    assert!(reset_at > 0.0, "righted");
    assert!(!lifted, "no helicopter");
    assert!(s.euler[1].cos().abs() > 0.9, "upright");
    assert!((x0 - 1000.0).abs() < 10.0);
    assert!((s.euler[2] - std::f64::consts::FRAC_PI_2).abs() < 0.3, "heading {}", s.euler[2]);
}

#[test]
fn cp4_055_cpu_self_right_an_autopilot_truck_held_within_30_ft_for_5_s_is_lifted_moving_on_re_anchors() {
    let (g, p) = setup();
    let r = RecoveryContext {
        cpu_self_right: true,
        ..rc(true, false, true, difficulty::ROOKIE, false, Some(straight([900.0, 100.0, 900.0], [1000.0, 100.0, 1500.0])))
    };
    let mut s = create_truck_state(&[1000.0, 102.0, 1000.0], 0.0, gear::FIRST, Some(&p));
    let mut lift_at = -1.0;
    let mut i = 0;
    while (i as f64) < 6.0 / DT && lift_at < 0.0 {
        s.pos[2] += 4.0 * DT;
        if update_stuck(&mut s, &p, &g, &r, 4.0, 0, false, DT) == Some(RecoveryAction::Lift) {
            lift_at = i as f64 * DT;
        }
        i += 1;
    }
    assert!(lift_at > 4.9 && lift_at < 5.1, "lift at {lift_at}");
    assert_eq!(s.stuck_anchor, None);
    let mut m = create_truck_state(&[1000.0, 102.0, 1000.0], 0.0, gear::FIRST, Some(&p));
    for _ in 0..(20.0 / DT) as usize {
        m.pos[2] += 10.0 * DT;
        assert_ne!(update_stuck(&mut m, &p, &g, &r, 10.0, 0, false, DT), Some(RecoveryAction::Lift));
    }
    assert_eq!(m.heli_timer, 0.0);
}
