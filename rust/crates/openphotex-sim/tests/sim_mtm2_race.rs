//! Port of test/sim-mtm2-race.test.ts: race rules (OpenMTM2 docs/MTM2_PHYSICS.md §14.24).

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::mtm2::*;
use std::f64::consts::PI;

/// One checkpoint across +z at z = 1100: a 40 ft gate, the detector three times as wide.
fn one_checkpoint() -> Vec<RaceCheckpoint> {
    race_checkpoints(&build_checkpoints(
        &[CheckpointBoxInput { box_type: 6, position_ft: Some([1000.0, 110.0, 1100.0]), size_ft: Some([4.0, 40.0, 20.0]), ..Default::default() }],
        None,
    ))
}

fn truck_at(x: f64, z: f64, vz: f64) -> TruckEntry {
    let p = params_with(&TRK_HULL);
    let mut s = create_truck_state(&[x, 106.0, z], if vz >= 0.0 { 0.0 } else { PI }, gear::FIRST, Some(&p));
    s.bvel[2] = vz.abs();
    TruckEntry { s, p }
}

fn race_of(n: usize, cps: Vec<RaceCheckpoint>, course: &[CourseSegment], laps: u32, kind: RaceKind) -> Race {
    create_race(&vec![false; n], cps, course, laps, 1, kind, false, 1.0)
}

fn test_cp(race: &mut Race, i: usize, t: &mut TruckEntry) -> u32 {
    test_checkpoint(race, i, &mut t.s, &t.p, 1.0 / 60.0, None)
}

#[test]
fn a_checkpoint_counts_when_the_truck_crosses_detector_and_gate_forwards_beside_the_gate_it_is_a_miss() {
    let mut through = truck_at(1000.0, 1098.0 - 9.2 + 0.4, 30.0);
    let mut race = race_of(1, one_checkpoint(), &[], 1, RaceKind::Circuit);
    race.clock = 5.0;
    assert_eq!(test_cp(&mut race, 0, &mut through), 2);
    assert_eq!(race.trucks[0].checkpoint, 0, "back to the first checkpoint");
    assert_eq!(race.trucks[0].laps, 1, "one checkpoint: a lap");
    let mut beside = truck_at(1030.0, 1098.0 - 9.2 + 0.4, 30.0);
    let mut r2 = race_of(1, one_checkpoint(), &[], 1, RaceKind::Circuit);
    r2.clock = 5.0;
    assert_eq!(test_cp(&mut r2, 0, &mut beside), 3);
    assert_eq!(r2.trucks[0].laps, 0);
    let mut back = truck_at(1000.0, 1098.0 + 20.0 + 9.2 - 0.4, -30.0);
    let mut r3 = race_of(1, one_checkpoint(), &[], 1, RaceKind::Circuit);
    r3.clock = 5.0;
    assert_eq!(test_cp(&mut r3, 0, &mut back), 0);
}

#[test]
fn a_network_truck_whose_owner_counts_its_passes_the_gate_is_tested_the_pass_is_not_counted_here() {
    let mut t = truck_at(1000.0, 1098.0 - 9.2 + 0.4, 30.0);
    let mut race = race_of(1, one_checkpoint(), &[], 1, RaceKind::Circuit);
    race.clock = 5.0;
    race.trucks[0].passes_from_owner = true;
    assert_eq!(test_cp(&mut race, 0, &mut t), 2, "a pass, as the gate state");
    let rt = &race.trucks[0];
    assert_eq!(rt.state, 2);
    assert_eq!((rt.laps, rt.pass_count, rt.checkpoint, rt.splits.len()), (0, 0, 0, 0), "nothing counted");
}

#[test]
fn the_split_is_the_moment_of_crossing() {
    let mut t = truck_at(1000.0, 1098.0 - 9.2 + 0.5, 30.0);
    let mut race = race_of(1, one_checkpoint(), &[], 3, RaceKind::Circuit);
    race.clock = 10.0;
    test_cp(&mut race, 0, &mut t);
    let lap = race.trucks[0].lap_times[0];
    assert!((lap - (10.0 - COUNTDOWN_S - 0.5 / 30.0)).abs() < 1e-9, "lap {lap}");
}

#[test]
fn the_race_is_over_when_the_first_truck_completes_the_laps_the_others_finish_their_current_lap() {
    let mut race = race_of(2, one_checkpoint(), &[], 3, RaceKind::Circuit);
    race.trucks[1].laps = 1;
    race.trucks[0].laps = 2;
    race.trucks[0].checkpoint = 0;
    let mut leader = truck_at(1000.0, 1098.0 - 9.2 + 0.4, 30.0);
    race.clock = 100.0;
    test_cp(&mut race, 0, &mut leader);
    assert_eq!(race.trucks[0].laps, 3);
    assert!(race.over && race.trucks[0].finished);
    assert_eq!(race.trucks[1].finish_lap, 2, "b finishes at the end of its current (second) lap");
}

#[test]
fn the_order_more_checkpoints_then_segments_then_progress_finished_trucks_by_race_time() {
    let mut trucks = vec![truck_at(0.0, 0.0, 0.0), truck_at(0.0, 0.0, 0.0), truck_at(0.0, 0.0, 0.0)];
    let mut race = race_of(3, one_checkpoint(), &[], 2, RaceKind::Circuit);
    race.trucks[0].passed = 3;
    race.trucks[1].passed = 4;
    race.trucks[2].passed = 4;
    trucks[1].s.ap.segments_passed = 7;
    trucks[2].s.ap.segments_passed = 7;
    race.trucks[1].progress = 0.2;
    race.trucks[2].progress = 0.6;
    race_order(&mut race, &trucks);
    assert_eq!(race.trucks.iter().map(|t| t.place).collect::<Vec<_>>(), [3, 2, 1]);
    race.trucks[0].laps = 2;
    race.trucks[0].race_time = 90.0;
    race.trucks[1].laps = 2;
    race.trucks[1].race_time = 80.0;
    race_order(&mut race, &trucks);
    assert_eq!(race.trucks.iter().map(|t| t.place).collect::<Vec<_>>(), [2, 1, 3]);
}

#[test]
fn a_rumble_always_scores_with_one_checkpoint_it_is_the_zone_and_there_is_no_summit() {
    let in_zone = truck_at(1000.0, 1100.0, 0.0);
    let mut race = race_of(1, one_checkpoint(), &[], 5, RaceKind::Summit);
    assert!(race.summit.is_some(), "scored, not run as a circuit");
    assert_eq!(race.round_seconds, 300.0);
    let mut out = race_of(1, vec![], &[], 5, RaceKind::Summit);
    assert!(out.summit.is_some(), "even with no checkpoint");
    summit_tick(race.summit.as_mut().unwrap(), &[in_zone.s.pos], 1.01);
    assert_eq!(race.summit.as_ref().unwrap().trucks[0].state, 2);
    assert_eq!(race.summit.as_ref().unwrap().trucks[0].score, 10.0);
    summit_tick(out.summit.as_mut().unwrap(), &[[0.0, 106.0, 0.0]], 1.01);
    assert_eq!(out.summit.as_ref().unwrap().trucks[0].state, 0);
}

#[test]
fn the_off_course_repick_puts_a_far_truck_on_the_nearest_arc() {
    let straight = |a: T3, b: T3| SitStraightInput {
        ctype: 1, cspeed_type: 0, start_ft: a, end_ft: b, cdec_point: 20.0, cspeed: 60.0, speed_limit: 0.0, track_width_ft: 32.0,
    };
    let course = build_course(
        &[
            straight([1000.0, 100.0, 1100.0], [1000.0, 100.0, 1900.0]),
            straight([1100.0, 100.0, 2000.0], [1900.0, 100.0, 2000.0]),
            straight([2000.0, 100.0, 1900.0], [2000.0, 100.0, 1100.0]),
            straight([1900.0, 100.0, 1000.0], [1100.0, 100.0, 1000.0]),
        ],
        &|_, _| 100.0,
        &CourseBuildOptions::default(),
    );
    let mut on = truck_at(1010.0, 1500.0, 30.0);
    assert!(!off_course_repick(&mut on.s, &on.p, &course, 1, false));
    assert_eq!(on.s.ap.segment, 0);
    let mut off = truck_at(1800.0, 1700.0, 30.0);
    assert!(off_course_repick(&mut off.s, &off.p, &course, 1, false));
    assert!([2, 3, 4].contains(&off.s.ap.segment), "segment {}", off.s.ap.segment);
    let mut past = truck_at(1000.0, 2020.0, 30.0);
    assert!(off_course_repick(&mut past.s, &past.p, &course, 1, false));
    assert!([1, 2].contains(&past.s.ap.segment), "segment {}", past.s.ap.segment);
    assert_eq!(past.s.ap.segments_passed, past.s.ap.segment as i64, "the segments moved by count as passed");
}
