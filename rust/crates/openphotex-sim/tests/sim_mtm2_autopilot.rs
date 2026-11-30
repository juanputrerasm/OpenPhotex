//! Port of test/sim-mtm2-autopilot.test.ts: the autopilot (OpenMTM2 docs/MTM2_PHYSICS.md §14.22, §14.23) and traffic
//! (§14.24, §14.25).

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::mtm2::*;
use std::f64::consts::PI;

const DT: f64 = 1.0 / 60.0;

#[test]
fn the_games_angle_wrap_and_heading() {
    near(wrap_game(3.0 * PI / 2.0), -PI / 2.0, 1e-9);
    near(wrap_game(-7.0), -7.0 + 2.0 * PI, 1e-9);
    assert_eq!(heading_of(0.0, -1.0), PI);
    assert_eq!(heading_of(0.0, 1.0), 0.0);
    assert_eq!(heading_of(1.0, 0.0), PI / 2.0);
}

#[test]
fn difficulty_gains() {
    assert_eq!([0, 1, 2].map(autopilot_gain), [0.5, 0.75, 1.0]);
}

/// A 1200 x 800 ft rectangle of straights, clockwise seen from above, on flat ground at 100 ft.
fn rectangle_world() -> (TerrainGround, Vec<CourseSegment>) {
    let ground = flat_ground(50);
    let corners: [T3; 4] = [[1000.0, 100.0, 1000.0], [1000.0, 100.0, 2200.0], [1800.0, 100.0, 2200.0], [1800.0, 100.0, 1000.0]];
    let straights: Vec<SitStraightInput> = (0..4)
        .map(|i| {
            let (a, b) = (corners[i], corners[(i + 1) % 4]);
            let dir = [js_sign(b[0] - a[0]), 0.0, js_sign(b[2] - a[2])];
            SitStraightInput {
                start_ft: [a[0] + dir[0] * 150.0, 100.0, a[2] + dir[2] * 150.0],
                end_ft: [b[0] - dir[0] * 150.0, 100.0, b[2] - dir[2] * 150.0],
                ctype: 1, cspeed_type: 0, cdec_point: 20.0, cspeed: 60.0, speed_limit: 0.0, track_width_ft: 32.0,
            }
        })
        .collect();
    let course = build_course(&straights, &|x, z| ground.height(x, z), &CourseBuildOptions::default());
    (ground, course)
}

fn hundred(_x: f64, _z: f64) -> f64 {
    100.0
}

#[test]
fn advancing_a_straight_ends_at_the_line_across_it_where_the_next_arc_begins() {
    let (_, course) = rectangle_world();
    let params = params_with(&TRK_HULL);
    let mut s = create_truck_state(&[1000.0, 106.0, 1500.0], 0.0, gear::FIRST, Some(&params));
    let c = AutopilotContext::new(&course, &hundred, DT, 1);
    assert!(!advance_autopilot_segment(&mut s, &c, None));
    s.pos[2] = 2035.0;
    assert!(advance_autopilot_segment(&mut s, &c, None));
    assert_eq!(s.ap.segment, 1);
    assert_eq!(s.ap.segments_passed, 1);
}

#[test]
fn rubber_banding_a_leading_cpu_truck_loses_some_gain_entering_a_straight() {
    let (_, course) = rectangle_world();
    let params = params_with(&TRK_HULL);
    let mut s = create_truck_state(&[1000.0, 106.0, 1500.0], 0.0, gear::FIRST, Some(&params));
    s.ap.segment = 1;
    let arc = *course[1].as_arc().unwrap();
    s.pos[0] = arc.centre[0] + arc.exit_angle.sin() * arc.radius;
    s.pos[2] = arc.centre[2] + arc.exit_angle.cos() * arc.radius + 1.0;
    s.bvel[2] = 50.9;
    let c = AutopilotContext { place: Some(1.0), rubber_band: true, ..AutopilotContext::new(&course, &hundred, DT, 1) };
    assert!(advance_autopilot_segment(&mut s, &c, None));
    near(s.ap.gain, 0.75 - 0.4, 1e-12);
}

#[test]
fn a_cpu_truck_laps_the_course_on_autopilot_staying_near_the_line() {
    let (ground, course) = rectangle_world();
    let params = params_with(&TRK_HULL);
    let mut s = create_truck_state(&[1000.0, 106.2, 1150.0], 0.0, gear::FIRST, Some(&params));
    let step = ctx(&ground, false);
    let h = |x: f64, z: f64| ground.height(x, z);
    let ap = AutopilotContext::new(&course, &h, DT, 1);
    let (mut worst, mut top) = (0.0f64, 0.0f64);
    for _ in 0..60 * 120 {
        advance_autopilot_segment(&mut s, &ap, None);
        apply_autopilot(&mut s, &params, &ap);
        step_truck(&mut s, &params, &step, DT);
        post_step_truck(&mut s, &params, &ground, DT);
        let off = [(s.pos[0] - 1000.0).abs(), (s.pos[0] - 1800.0).abs(), (s.pos[2] - 1000.0).abs(), (s.pos[2] - 2200.0).abs()]
            .into_iter()
            .fold(f64::INFINITY, f64::min);
        worst = worst.max(off);
        top = top.max(hypot3(s.bvel[0], s.bvel[1], s.bvel[2]));
    }
    assert!(s.pos.iter().chain(&s.bvel).all(|v| v.is_finite()));
    assert!(s.ap.segments_passed >= 8, "only {} segments in two minutes", s.ap.segments_passed);
    assert!(worst < 160.0, "{worst} ft off the course");
    assert!(top > 40.0, "top speed {top}");
}

#[test]
fn cp3_ai_speed_multiplies_the_target_last_after_the_17_ft_s_floor() {
    let (ground, course) = rectangle_world();
    let params = params_with(&TRK_HULL);
    let h = |x: f64, z: f64| ground.height(x, z);
    let base = AutopilotContext::new(&course, &h, DT, 1);
    let target_with = |ai_speed: Option<f64>| {
        let mut s = create_truck_state(&[1000.0, 106.2, 1150.0], 0.0, gear::FIRST, Some(&params));
        advance_autopilot_segment(&mut s, &base, None);
        apply_autopilot(&mut s, &params, &AutopilotContext { ai_speed, ..base });
        s.ap.target
    };
    let plain = target_with(None);
    assert!(plain >= 17.0);
    near(target_with(Some(1.0)), plain, 1e-12);
    near(target_with(Some(0.7)), plain * 0.7, 1e-9);
    near(target_with(Some(1.3)), plain * 1.3, 1e-9);
}

// Traffic and the time to the segment's end (§14.24, §14.25).

struct Two {
    course: Vec<CourseSegment>,
    params: Mtm2TruckParams,
    trucks: Vec<TruckEntry>,
}

fn two_trucks() -> Two {
    let (_, course) = rectangle_world();
    let params = params_with(&TRK_HULL);
    let a = create_truck_state(&[1000.0, 106.0, 1200.0], 0.0, gear::FIRST, Some(&params));
    let b = create_truck_state(&[1000.0, 106.0, 1260.0], 0.0, gear::FIRST, Some(&params));
    let trucks = vec![TruckEntry { s: a, p: params.clone() }, TruckEntry { s: b, p: params.clone() }];
    Two { course, params, trucks }
}

fn set_speed(s: &mut Mtm2TruckState, p: &Mtm2TruckParams, v: f64) {
    for t in s.tires.iter_mut() {
        t.spin = v / p.tire_radius_ft;
    }
}

#[test]
fn time_to_a_straights_end_accelerate_then_brake_into_the_corner_speed() {
    let mut t = two_trucks();
    let seg = *t.course[0].as_straight().unwrap();
    let a = &mut t.trucks[0].s;
    set_speed(a, &t.params, 30.0);
    a.ap.decel = 12.0;
    a.ap.accel = 8.0;
    let d = hypot3(seg.end[0] - a.pos[0], seg.end[1] - 100.0, seg.end[2] - a.pos[2]);
    let (vc, v) = (seg.speed, 30.0);
    let x = (12.0 * (d - seg.dec_point) * 2.0 + vc * vc - v * v) / ((12.0 + 8.0) * 2.0);
    let vp = (8.0 * x * 2.0 + v * v).sqrt();
    near(segment_eta(a, &t.params, &t.course[0], &hundred), (vp - v) / 8.0 + (vp - vc) / 12.0, 1e-6);
    a.ap.decel = 0.0;
    segment_eta(a, &t.params, &t.course[0], &hundred);
    assert_eq!(a.ap.decel, 0.1);
}

#[test]
fn time_to_an_arcs_end_the_arc_left_at_the_tires_speed() {
    let mut t = two_trucks();
    let arc = *t.course[1].as_arc().unwrap();
    let a = &mut t.trucks[0].s;
    let th = arc.exit_angle - 0.5;
    a.pos[0] = arc.centre[0] + th.sin() * arc.radius;
    a.pos[2] = arc.centre[2] + th.cos() * arc.radius;
    set_speed(a, &t.params, 40.0);
    near(segment_eta(a, &t.params, &t.course[1], &hundred), (arc.radius * 0.5) / 40.0, 1e-6);
}

#[test]
fn following_the_target_speed_is_capped_behind_the_nearest_truck_ahead() {
    let mut t = two_trucks();
    let course = t.course.clone();
    let c = AutopilotContext::new(&course, &hundred, DT, 1);
    t.trucks[0].s.ap.progress = 0.05;
    t.trucks[1].s.ap.progress = 0.12;
    t.trucks[0].s.ap.eta = 10.0;
    t.trucks[1].s.ap.eta = 5.0;
    t.trucks[0].s.ap.decel = 10.0;
    let p = t.params.clone();
    set_speed(&mut t.trucks[1].s, &p, 20.0);
    let r = 2.0 * truck_radius(&p);
    let (oc, target) = apply_traffic(&mut t.trucks, 0, &c, 0.0, 0.01, 100.0);
    let ap = t.trucks[0].s.ap;
    assert_eq!(ap.pass_target, None);
    assert_eq!(ap.side, 0.0);
    assert_eq!(ap.follow, Some(1));
    near(target, (400.0 + 2.0 * 10.0 * (60.0 - r)).sqrt(), 1e-9);
    assert_eq!(oc, 0.01);
    t.trucks[1].s.ap.cross_track = 40.0;
    assert_eq!(apply_traffic(&mut t.trucks, 0, &c, 0.0, 0.0, 100.0).1, 100.0);
    assert_eq!(t.trucks[0].s.ap.follow, None);
}

#[test]
fn passing_a_truck_just_ahead_becomes_the_target_a_side_is_chosen_and_the_correction_aims_beside_it() {
    let mut t = two_trucks();
    let course = t.course.clone();
    let c = AutopilotContext::new(&course, &hundred, DT, 1);
    {
        let (a, b) = t.trucks.split_at_mut(1);
        let (a, b) = (&mut a[0].s, &mut b[0].s);
        b.pos[0] = 1003.0;
        b.pos[2] = 1230.0;
        a.bvel[2] = 50.0;
        a.ap.progress = 0.05;
        b.ap.progress = 0.08;
        a.ap.eta = 5.05;
        b.ap.eta = 5.0;
        b.ap.cross_track = 3.0;
        b.ap.correction = 0.05;
        a.ap.correction = 0.0;
    }
    let (oc, _) = apply_traffic(&mut t.trucks, 0, &c, 0.0, 0.0, 100.0);
    assert_eq!(t.trucks[0].s.ap.pass_target, Some(1));
    assert_eq!(t.trucks[0].s.ap.candidates, 1);
    assert_eq!(t.trucks[0].s.ap.side, 1.0);
    assert_eq!(oc, 0.125);
    t.trucks[1].s.ap.correction = -0.05;
    t.trucks[0].s.ap.side = 0.0;
    apply_traffic(&mut t.trucks, 0, &c, 0.0, 0.0, 100.0);
    assert_eq!(t.trucks[0].s.ap.side, -1.0);
}

#[test]
fn passing_the_previous_target_is_kept_while_it_is_on_the_line_on_the_next_segment() {
    let mut t = two_trucks();
    let course = t.course.clone();
    let c = AutopilotContext::new(&course, &hundred, DT, 1);
    t.trucks[0].s.ap.pass_target = Some(1);
    t.trucks[0].s.ap.side = 1.0;
    t.trucks[1].s.ap.segment = 1;
    let arc = *course[1].as_arc().unwrap();
    t.trucks[1].s.pos[0] = arc.centre[0] + arc.entry_angle.sin() * arc.radius;
    t.trucks[1].s.pos[2] = arc.centre[2] + arc.entry_angle.cos() * arc.radius;
    apply_traffic(&mut t.trucks, 0, &c, 0.0, 0.0, 100.0);
    assert_eq!(t.trucks[0].s.ap.pass_target, Some(1));
    assert_eq!(t.trucks[0].s.ap.candidates, 1);
    t.trucks[1].s.ap.cross_track = 33.0;
    apply_traffic(&mut t.trucks, 0, &c, 0.0, 0.0, 100.0);
    assert_eq!(t.trucks[0].s.ap.pass_target, None);
    assert_eq!(t.trucks[0].s.ap.side, 0.0);
}

#[test]
fn beside_a_truck_ahead_aim_100_ft_up_alongside() {
    let mut t = two_trucks();
    let course = t.course.clone();
    let c = AutopilotContext::new(&course, &hundred, DT, 1);
    let r = 2.0 * truck_radius(&t.params);
    t.trucks[1].s.pos[0] = 1000.0 - 18.0;
    t.trucks[1].s.pos[2] = 1210.0;
    t.trucks[0].s.ap.progress = 0.05;
    t.trucks[1].s.ap.progress = 0.06;
    t.trucks[0].s.ap.eta = 10.0;
    t.trucks[1].s.ap.eta = 5.0;
    let (oc, _) = apply_traffic(&mut t.trucks, 0, &c, 0.0, 0.0, 100.0);
    assert_eq!(t.trucks[0].s.ap.follow, Some(1));
    let d = (18.0f64).hypot(10.0);
    assert!(d < (1.25 / 0.75) * r && 10.0 / d < 0.866);
    near(oc, heading_of(-18.0 + r, 10.0 + 100.0), 1e-9);
}
