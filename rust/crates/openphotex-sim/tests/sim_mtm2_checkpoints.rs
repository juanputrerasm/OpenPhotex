//! Port of test/sim-mtm2-checkpoints.test.ts: MTM2 checkpoints (OpenMTM2 docs/MONSTER_EXE_ANALYSIS.md §6.2),
//! hand-computed.

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

mod mtm2_common;
use mtm2_common::near;
use openphotex_sim::mtm2::*;
use std::f64::consts::PI;

fn cp_box(x: f64, z: f64, psi: f64, size: [f64; 3]) -> CheckpointBoxInput {
    CheckpointBoxInput { box_type: 6, position_ft: Some([x, 50.0, z]), size_ft: Some(size), psi, ..Default::default() }
}
const SIZE: [f64; 3] = [20.0, 100.0, 40.0];

#[test]
fn type_6_boxes_in_file_order_detector_3x_wide_2x_tall_same_depth() {
    let cps = build_checkpoints(
        &[cp_box(100.0, 100.0, 0.0, SIZE), CheckpointBoxInput { box_type: 0, ..cp_box(0.0, 0.0, 0.0, SIZE) }, cp_box(500.0, 900.0, 1.0, SIZE)],
        None,
    );
    assert_eq!(cps.len(), 2);
    assert_eq!(cps.iter().map(|c| c.index).collect::<Vec<_>>(), [0, 1]);
    assert_eq!(cps[1].gate.position, [500.0, 50.0, 900.0]);
    assert_eq!(cps[0].gate.size, [100.0, 40.0, 20.0]);
    assert_eq!(cps[0].detector.size, [300.0, 80.0, 20.0]);
    near(cps[0].gate.radius, hypot3(50.0, 20.0, 10.0), 1e-9);
    near(cps[0].detector.radius, hypot3(150.0, 40.0, 10.0), 1e-9);
}

#[test]
fn sphere_pretest_uses_twice_the_summed_radii() {
    let cps = build_checkpoints(&[cp_box(100.0, 100.0, 0.0, SIZE)], None);
    let reach = (cps[0].detector.radius + 10.0) * 2.0;
    assert!(within_checkpoint_reach(&cps[0].detector, &[100.0 + reach - 0.01, 50.0, 100.0], 10.0));
    assert!(!within_checkpoint_reach(&cps[0].detector, &[100.0 + reach + 0.01, 50.0, 100.0], 10.0));
}

#[test]
fn direction_velocity_along_the_checkpoints_z_axis() {
    let cps = build_checkpoints(&[cp_box(0.0, 0.0, 0.0, SIZE), cp_box(0.0, 0.0, PI / 2.0, SIZE)], None);
    near(speed_through_checkpoint(&cps[0].gate, &[0.0, 0.0, 30.0]), 30.0, 1e-9);
    near(speed_through_checkpoint(&cps[0].gate, &[0.0, 0.0, -30.0]), -30.0, 1e-9);
    near(speed_through_checkpoint(&cps[1].gate, &[25.0, 0.0, 0.0]), 25.0, 1e-9);
    near(speed_through_checkpoint(&cps[1].gate, &[0.0, 0.0, 25.0]), 0.0, 1e-12);
}

#[test]
fn crossing_time_is_pulled_back_by_depth_over_speed() {
    near(checkpoint_crossing_time(12.5, 3.0, 60.0), 12.45, 1e-9);
}

#[test]
fn gate_and_detector_extents() {
    let cps = build_checkpoints(&[cp_box(0.0, 0.0, 0.0, SIZE)], None);
    assert!(!point_in_checkpoint_box(&cps[0].gate, &[60.0, 50.0, 0.0]));
    assert!(point_in_checkpoint_box(&cps[0].detector, &[60.0, 50.0, 0.0]));
    assert!(!point_in_checkpoint_box(&cps[0].detector, &[0.0, 50.0, 15.0]));
}

#[test]
fn a_models_extents_replace_the_sit_size() {
    let input = CheckpointBoxInput { model_name: Some("ckboxn.bin".into()), ..cp_box(0.0, 0.0, 0.0, SIZE) };
    let extents = |name: &str| if name == "ckboxn.bin" { Some([64.0, 32.0, 8.0]) } else { None };
    let cps = build_checkpoints(&[input], Some(&extents));
    assert_eq!(cps[0].gate.size, [64.0, 32.0, 8.0]);
    assert_eq!(cps[0].detector.size, [192.0, 64.0, 8.0]);
}

#[test]
fn sit_boxes_carry_raw_feet_and_sizes_for_the_simulation() {
    let text = [
        "!ambient sound,track length,weather mask", "3,1000.000000,65535",
        "*** Boxes ***", "1",
        "*********************************************", "ipos", "-10.5,20.25,300.75", "theta,phi,psi", "0.0,0.0,1.5",
        "length,width,height", "12.5,64.4,32.6", "mass", "0.0", "!type,flags", "6,0", "priority", "2",
        "*** Course ***", "c1Count,course_direction", "0,0",
    ]
    .join("\r\n");
    let sit = openphotex::mtm::sit::parse_mtm_sit_text(&text, "T.SIT", 8192.0);
    let b = sit.boxes.iter().find(|b| b.box_type == 6.0).unwrap();
    assert_eq!(b.position_ft, Some([8181.5, 20.25, 300.75]));
    assert_eq!(b.size_ft, Some([12.5, 64.4, 32.6]));
    assert_eq!(b.length, 13.0);
    assert_eq!(b.priority, Some(2.0));
}

#[test]
fn sit_trucks_carry_raw_feet() {
    let text = [
        "!ambient sound,track length,weather mask", "3,1000.000000,65535",
        "*** Course ***", "c1Count,course_direction", "0,0",
        "*** Vehicles ***", "1", "*********************************************",
        "truckFile", "bigfoot.trk", "ipos", "-12.5,106,3383.3125", "theta,phi,psi", "0,0,1.5",
    ]
    .join("\r\n");
    let sit = openphotex::mtm::sit::parse_mtm_sit_text(&text, "T.SIT", 8192.0);
    let grid: Vec<_> = sit.trucks.iter().filter(|t| t.player_slot != Some(true)).collect();
    assert!(!grid.is_empty());
    assert_eq!(grid[0].position_ft, Some([8179.5, 106.0, 3383.3125]));
}

#[test]
fn type_0_boxes_in_a_checkpoints_footprint_become_type_11() {
    let cps = build_checkpoints(&[cp_box(100.0, 100.0, PI / 2.0, SIZE)], None);
    let at = |x: f64, y: f64, z: f64, t: i32| checkpoint_footprint_type(t, Some(&[x, y, z]), &cps);
    assert_eq!(CHECKPOINT_FOOTPRINT_TYPE, 11);
    assert_eq!(at(115.0, 50.0, 100.0, 0), 11);
    assert_eq!(at(125.0, 50.0, 100.0, 0), 0);
    assert_eq!(at(100.0, 50.0, 160.0, 0), 11);
    assert_eq!(at(100.0, 50.0, 205.0, 0), 0);
    assert_eq!(at(120.0, 50.0, 100.0, 0), 0);
    assert_eq!(at(100.0, 5000.0, 100.0, 0), 11);
    assert_eq!(at(100.0, 50.0, 100.0, 1), 1);
    assert_eq!(checkpoint_footprint_type(0, None, &cps), 0);
    assert_eq!(checkpoint_footprint_type(0, Some(&[100.0, 50.0, 100.0]), &[]), 0);
    assert!(in_checkpoint_footprint(&cps[0].gate, &[100.0, 50.0, 100.0]));
}

#[test]
fn a_computer_truck_does_not_bring_in_type_11_or_model_less_boxes_unless_in_a_network_game() {
    assert!(listed_by_computer_truck(0, true, 0.0));
    assert!(listed_by_computer_truck(10, true, 0.0));
    assert!(!listed_by_computer_truck(11, true, 0.0));
    assert!(!listed_by_computer_truck(0, false, 0.0));
    assert!(listed_by_computer_truck(11, true, 1.0));
    assert!(listed_by_computer_truck(0, false, 1.0));
}
