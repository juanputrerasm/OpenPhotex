//! Port of test/sim-mtm2-course.test.ts: MTM2 course construction (OpenMTM2 docs/MTM2_PHYSICS.md §12),
//! hand-computed.

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

mod mtm2_common;
use mtm2_common::near;
use openphotex_sim::mtm2::*;
use std::f64::consts::{FRAC_1_SQRT_2, PI};

fn flat(_x: f64, _z: f64) -> f64 {
    0.0
}

const OPT: CourseBuildOptions = CourseBuildOptions { sonic_track: false, grip_k: None };

fn straight(start: Point3, end: Point3, cspeed: f64) -> CourseStraight {
    CourseStraight { ctype: 1, cspeed_type: 0, start, end, dec_point: 30.0, speed: cspeed, speed_limit: 0.0, track_width: 32.0, last_entry: false }
}

/// A square loop of side 1000 ft, each straight stopping 100 ft short of the corners.
fn square() -> [CourseStraight; 4] {
    [
        straight([100.0, 0.0, 0.0], [900.0, 0.0, 0.0], 50.0),
        straight([1000.0, 0.0, 100.0], [1000.0, 0.0, 900.0], 50.0),
        straight([900.0, 0.0, 1000.0], [100.0, 0.0, 1000.0], 50.0),
        straight([0.0, 0.0, 900.0], [0.0, 0.0, 100.0], 50.0),
    ]
}

#[test]
fn angle_wrap() {
    near(wrap_angle(3.0 * PI / 2.0), -PI / 2.0, 1e-6);
    near(wrap_angle(-3.0 * PI / 2.0), PI / 2.0, 1e-6);
    near(wrap_angle(7.0 * PI), PI, 1e-9);
}

#[test]
fn line_intersection_general_and_axis_aligned() {
    let p = line_intersection(&[0.0, 5.0, 0.0], &[10.0, 5.0, 10.0], &[0.0, 0.0, 20.0], &[10.0, 0.0, 10.0]);
    near(p[0], 10.0, 1e-6);
    assert_eq!(p[1], 0.0);
    near(p[2], 10.0, 1e-6);
    let sq = square();
    let corners = [[1000.0, 0.0], [1000.0, 1000.0], [0.0, 1000.0], [0.0, 0.0]];
    for (i, s) in sq.iter().enumerate() {
        let t = &sq[(i + 1) % 4];
        let q = line_intersection(&s.start, &s.end, &t.start, &t.end);
        near(q[0], corners[i][0], 1e-6);
        near(q[2], corners[i][1], 1e-6);
    }
    let parallel = line_intersection(&[0.0; 3], &[1.0, 0.0, 1.0], &[5.0, 0.0, 0.0], &[6.0, 0.0, 1.0]);
    assert!(!parallel[0].is_finite() || !parallel[2].is_finite());
}

#[test]
fn a_right_angle_fillet_radius_centre_entry_and_exit_corner_speed() {
    let sq = square();
    let arc = arc_between(&sq[0], &sq[1], &flat, &OPT);
    near(arc.radius, 100.0, 1e-6);
    near(arc.centre[0], 900.0, 1e-6);
    near(arc.centre[2], 100.0, 1e-6);
    assert_eq!(arc.centre[1], 0.0);
    near(arc.entry_angle.abs(), PI, 1e-6);
    near(arc.exit_angle, PI / 2.0, 1e-6);
    assert_eq!(arc.bank, 0.0);
    near(arc.speed, (0.725f64 * 100.0 * 32.174 * 1.75).sqrt(), 1e-6);
    assert_eq!(arc.dec_point, 20.0);
    let sonic = CourseBuildOptions { sonic_track: true, grip_k: None };
    near(arc_between(&sq[0], &sq[1], &flat, &sonic).speed, (0.75f64 * 100.0 * 32.174 * 1.75).sqrt(), 1e-6);
}

#[test]
fn a_135_degree_turn_tangent_at_the_longer_legs_distance() {
    let s = FRAC_1_SQRT_2;
    let a = straight([0.0; 3], [0.0, 0.0, 1000.0], 50.0);
    let b = straight([100.0 * s, 0.0, 1100.0 - 100.0 * s], [800.0 * s, 0.0, 1100.0 - 800.0 * s], 50.0);
    let arc = arc_between(&a, &b, &flat, &OPT);
    near(arc.radius, (PI / 8.0).tan() * 100.0, 1e-6);
    near(arc.centre[0], arc.radius, 1e-6);
    near(arc.centre[2], 1000.0, 1e-6);
    near(arc.entry_angle, -PI / 2.0, 1e-6);
    near(arc.exit_angle, PI / 4.0, 1e-6);
    near(arc.dec_point, arc.radius / 3.0, 1e-6);
}

#[test]
fn the_far_side_flag_measures_from_the_opposite_side_and_flips_the_sense_test_too() {
    let (from, corner, to) = ([0.0, 0.0, 1000.0], [0.0, 0.0, 1100.0], [70.71067811865476, 0.0, 1029.2893218813452]);
    let near_ = build_arc(&from, &corner, &to, false, true, &flat, &OPT);
    let far = build_arc(&from, &corner, &to, true, true, &flat, &OPT);
    near(far.radius, near_.radius, 1e-6);
    near(far.centre[0], near_.centre[0], 1e-6);
    near(far.entry_angle, -3.0 * PI / 4.0, 1e-6);
    near(far.exit_angle, PI / 2.0, 1e-6);
    let s = FRAC_1_SQRT_2;
    let a = straight([0.0; 3], [0.0, 0.0, 1000.0], 50.0);
    let b = straight([-50.0, 0.0, 1050.0], [-50.0 + 700.0 * s, 0.0, 1050.0 - 700.0 * s], 50.0);
    let flagged = arc_between(&a, &b, &flat, &OPT);
    let corner2 = line_intersection(&a.start, &a.end, &b.start, &b.end);
    let expected = build_arc(&a.end, &corner2, &b.start, true, true, &flat, &OPT);
    near(flagged.entry_angle, expected.entry_angle, 1e-6);
}

#[test]
fn touching_straights_the_30_ft_default() {
    let a = straight([0.0; 3], [0.0, 0.0, 1000.0], 50.0);
    let b = straight([0.0, 0.0, 1000.0], [1000.0 * (PI / 3.0).sin(), 0.0, 1000.0 + 1000.0 * (PI / 3.0).cos()], 50.0);
    let arc = arc_between(&a, &b, &flat, &OPT);
    near(arc.radius, 2700.0f64.sqrt(), 1e-6);
    near(arc.centre[0], 60.0 * (PI / 3.0).sin(), 1e-6);
    near(arc.centre[2], 1000.0 - 60.0 * 0.5, 1e-6);
    let c = straight([0.0, 0.0, 1000.0], [100.0 * (2.6f64).sin(), 0.0, 1000.0 + 100.0 * (2.6f64).cos()], 50.0);
    assert_eq!(arc_between(&a, &c, &flat, &OPT).radius, 30.0);
}

#[test]
fn bank_from_the_ground_5_ft_either_side_of_the_arc_along_the_corner_heading() {
    let ground = |x: f64, _z: f64| x * 0.1;
    let sq = square();
    let arc = arc_between(&sq[0], &sq[1], &ground, &OPT);
    let rise = (105.0 - 95.0) * FRAC_1_SQRT_2 * 0.1;
    near(arc.bank, (rise * 0.1).atan(), 1e-6);
    near(arc.speed, (0.725 * 100.0 * 32.174 * (arc.bank.sin() + 1.75 * arc.bank.cos())).sqrt(), 1e-6);
    near(arc.centre[1], 90.0, 1e-6);
}

fn inputs(speed: impl Fn(usize) -> f64) -> Vec<SitStraightInput> {
    square()
        .iter()
        .enumerate()
        .map(|(i, s)| SitStraightInput {
            start_ft: s.start, end_ft: s.end, ctype: 1, cspeed_type: 0, cdec_point: 30.0, cspeed: speed(i), speed_limit: 0.0, track_width_ft: 32.0,
        })
        .collect()
}

#[test]
fn the_built_course_straights_and_arcs_alternate_speeds_forward_last_flagged() {
    let course = build_course(&inputs(|_| 99.0), &flat, &OPT);
    assert_eq!(course.len(), 8);
    for (i, seg) in course.iter().enumerate() {
        assert_eq!(is_arc(seg), i % 2 == 1, "segment {}", i + 1);
    }
    let corner = (0.725f64 * 100.0 * 32.174 * 1.75).sqrt();
    for seg in &course {
        near(seg.speed(), corner, 1e-6);
    }
    assert_eq!(course.iter().map(|s| s.last_entry()).collect::<Vec<_>>(), [false, false, false, false, false, false, false, true]);
    let arcs: Vec<&CourseArc> = course.iter().filter_map(|s| s.as_arc()).collect();
    let centres: Vec<[f64; 2]> = arcs.iter().map(|a| [js_round(a.centre[0]), js_round(a.centre[2])]).collect();
    assert_eq!(centres, [[900.0, 100.0], [900.0, 900.0], [100.0, 900.0], [100.0, 100.0]]);
    for (i, a) in arcs.iter().enumerate() {
        let next = course[(2 * i + 2) % 8].as_straight().unwrap();
        near(a.centre[0] + a.exit_angle.sin() * a.radius, next.start[0], 1e-6);
        near(a.centre[2] + a.exit_angle.cos() * a.radius, next.start[2], 1e-6);
    }
}

fn built() -> Vec<CourseSegment> {
    build_course(&inputs(|i| 60.0 + i as f64), &flat, &OPT)
}

#[test]
fn a_reversed_course_turns_every_segment_round_and_segment_1_takes_the_last_ones_speed() {
    let course = built();
    let turned = oriented_course(&course, true);
    assert!(matches!(oriented_course(&course, false), std::borrow::Cow::Borrowed(_)));
    assert_eq!(turned.len(), course.len());
    let (a, b) = (course[0].as_straight().unwrap(), turned[0].as_straight().unwrap());
    assert_eq!(b.start, a.end);
    assert_eq!(b.end, a.start);
    assert_eq!(b.speed, course[course.len() - 1].speed());
    let (arc, arc_turned) = (course[1].as_arc().unwrap(), turned[1].as_arc().unwrap());
    assert_eq!(arc_turned.entry_angle, arc.exit_angle);
    assert_eq!(arc_turned.exit_angle, arc.entry_angle);
    assert_eq!(arc_turned.speed, arc.speed);
    // The TS caches the turned course ("cached"); here each call builds it, equal.
    assert_eq!(&*oriented_course(&course, true), &*turned);
}

#[test]
fn the_next_segment_the_one_after_or_reversed_the_one_before() {
    let course = built();
    let last = course.len() - 1;
    assert_eq!(next_segment_index(&course, 0, false), 1);
    assert_eq!(next_segment_index(&course, last, false), 0);
    assert_eq!(next_segment_index(&course, 3, true), 2);
    assert_eq!(next_segment_index(&course, 0, true), last);
}
