//! Loops of boxes, the edge limit and the modern ramp changes of Community Patch 4 beta 0.56, as
//! `test/sim-cp4-box-loops.test.ts` checks them in the TS; the figures are the TypeScript's own.

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::cp4::box_loops::*;
use openphotex_sim::cp4::modern_ramp::*;
use openphotex_sim::cp4::rules::cp4_rules;
use openphotex_sim::mtm2::collide::edges::{create_edge_state, edge_against_truck, EdgeContext, EdgeObstacle};
use openphotex_sim::mtm2::collide::r#box::{create_box, SimBox};
use openphotex_sim::mtm2::collide::truck_box::collide_truck_immovable_box;
use openphotex_sim::mtm2::*;

const R: f64 = 45.0;
const CY: f64 = 100.0 + R;
const CZ: f64 = 1000.0;

/// Plates 1 ft thick around a level axis along x, the first `from` degrees from the floor, facing in.
fn ring(count: usize, from: f64, step: f64) -> Vec<SimBox> {
    let long = 2.0 * (R + 1.0) * (step.to_radians() / 2.0).tan() + 0.4;
    (0..count)
        .map(|i| {
            let mut b = create_box(&[0.0; 3], &[60.0, 1.0, long], 0.0, &[(from + i as f64 * step).to_radians(), 0.0, 0.0]);
            b.box_type = 0;
            b.pos = [1000.0, CY - b.matrix[4] * (R + 0.5), CZ - b.matrix[7] * (R + 0.5)];
            b
        })
        .collect()
}
fn marked(mut boxes: Vec<SimBox>) -> usize {
    mark_box_loops(&mut boxes, |_| true).len()
}

#[test]
fn a_closed_ring_of_flat_boxes_is_a_loop_marked_on_its_inner_side() {
    let mut boxes = ring(24, 0.0, 15.0);
    assert_eq!(mark_box_loops(&mut boxes, |_| true), (0..24).collect::<Vec<_>>());
    for b in &boxes {
        let n = [b.matrix[1], b.matrix[4], b.matrix[7]];
        assert!(on_loop_side(b, &n) && !on_loop_side(b, &n.map(|v| -v)) && !on_loop_side(b, &[1.0, 0.0, 0.0]));
    }
}

#[test]
fn what_is_no_loop_is_not_marked() {
    assert_eq!(marked(ring(13, 90.0, 15.0)), 0, "an arch has no floor");
    assert_eq!(marked(ring(7, -45.0, 15.0)), 0, "a dip has no roof");
    assert_eq!(marked(ring(8, 0.0, 45.0)), 0, "turned 45 degrees");
    let with = |f: fn(&mut SimBox)| {
        let mut boxes = ring(24, 0.0, 15.0);
        boxes.iter_mut().for_each(f);
        marked(boxes)
    };
    assert_eq!(with(|b| b.box_type = 10), 0, "moving objects");
    assert_eq!(with(|b| b.mass = 10.0), 0, "pushable boxes");
    assert_eq!(mark_box_loops(&mut ring(24, 0.0, 15.0), |i| i % 2 == 0).len(), 0, "gaps");
}

fn drive(mark: bool) -> f64 {
    let ground = flat_ground(50);
    let params = params_with(&scrape_points());
    let mut boxes = ring(24, 0.0, 15.0);
    if mark {
        mark_box_loops(&mut boxes, |_| true);
    }
    let mut s = create_truck_state(&[1000.0, 106.0, 1000.0], 0.0, gear::FIRST, Some(&params));
    let ctx = StepContext::new(&ground, true, difficulty::INTERMEDIATE, false);
    let dt = 1.0 / 60.0;
    let mut step = |s: &mut Mtm2TruckState| {
        step_truck(s, &params, &ctx, dt);
        for b in &mut boxes {
            collide_truck_immovable_box(s, &params, b, dt, None);
        }
        post_step_truck(s, &params, &ground, dt);
    };
    for _ in 0..60 {
        step(&mut s);
    }
    s.bvel[2] = 130.0;
    let mut best = 0.0_f64;
    for _ in 0..240 {
        step(&mut s);
        if !s.tires.iter().any(|t| t.support_source == Some(2)) {
            continue;
        }
        let at = (s.pos[2] - CZ).atan2(CY - s.pos[1]).to_degrees();
        if (at - best).abs() < 90.0 {
            best = best.max(at);
        }
    }
    best
}

#[test]
fn a_marked_loop_carries_a_truck_over_its_top() {
    near(drive(true), 179.34149437402118, 1e-6);
    near(drive(false), 136.5761610912032, 1e-6);
}

#[test]
fn the_cameras_line_stops_where_it_enters_a_marked_box() {
    let mut plates = ring(24, 0.0, 15.0);
    mark_box_loops(&mut plates, |_| true);
    let hit = |a: [f64; 3], b: [f64; 3]| loop_plates_hit(&plates, &a, &b, 8192.0);
    near(hit([1000.0, CY, CZ], [1000.0, CY - 2.0 * R, CZ]).unwrap(), 0.5, 1e-9);
    near(hit([9192.0, CY, CZ], [9192.0, CY - 2.0 * R, CZ]).unwrap(), 0.5, 1e-9);
    assert_eq!(hit([1000.0, CY, CZ], [1000.0, CY - R * 0.9, CZ]), None);
    assert_eq!(hit([1000.0, CY - R - 0.5, CZ], [1000.0, CY - R - 20.0, CZ]), None, "from inside a plate");
}

#[test]
fn commpatch4s_rules_look_for_loops_and_limit_the_edges() {
    let (full, classic) = (cp4_rules(false), cp4_rules(true));
    assert_eq!((full.box_loops, full.edge_depth_radii), (Some(true), Some(2.0)));
    assert_eq!((classic.box_loops, classic.edge_depth_radii), (Some(false), Some(2.0)));
    assert_eq!((MTM2_RULES.box_loops, MTM2_RULES.edge_depth_radii), (None, None));
}

#[test]
fn an_edge_met_at_a_glancing_angle_moves_the_wheel_no_more_than_two_tire_radii() {
    let params = params_with(&scrape_points());
    let r = params.tire_radius_ft;
    let moved = |max_depth_radii: Option<f64>| {
        let mut s = create_truck_state(&[0.0; 3], 0.0, gear::FIRST, Some(&params));
        for i in 0..4 {
            s.tires[i].hub = params.hubs[i];
        }
        s.bvel = [21.0, -0.02, -21.0];
        let h = params.hubs[0];
        let y = h[1] - r * 0.95;
        let o = EdgeObstacle { pos: [0.0; 3], matrix: [1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0], vel: [0.0; 3], rates: [0.0; 3] };
        let up = |_: f64, _: f64| [0.0, 1.0, 0.0];
        let ctx = EdgeContext { ground_normal: &up, dt: 1.0 / 60.0, max_depth_radii };
        edge_against_truck(&[h[0] - 4.0, y, h[2] - 4.0], &[h[0] + 4.0, y, h[2] + 4.0], &o, &mut s, &params, &create_edge_state(), &ctx);
        (s.pos[0] * s.pos[0] + s.pos[1] * s.pos[1] + s.pos[2] * s.pos[2]).sqrt()
    };
    assert!(moved(None) > 2.0 * r + 0.2);
    near(moved(Some(2.0)), 2.0 * r + 0.2, 1e-9);
}

/// A truck in the air over the lip of a ramp 64 ft long and 16 ft high, falling nose: held, speed upward, pitch rate.
fn over_lip(values: T3, rear_on: bool, y: f64, pitch: f64) -> (bool, f64, f64) {
    let params = params_with(&scrape_points());
    let ramp = create_ramp(&RampSource { position_ft: Some([1000.0, 100.0, 1000.0]), size_ft: Some([64.0, 40.0, 16.0]), modern_ramp: Some(values), ..Default::default() }, None).unwrap();
    let z = 1032.0 + params.tire_radius_ft + 1.0 - params.hubs[2][2];
    let mut s = create_truck_state(&[1000.0, y, z], 0.0, gear::FIRST, Some(&params));
    if pitch != 0.0 {
        euler_to_matrix(pitch, 0.0, 0.0, &mut s.matrix);
    }
    let (v, m) = ([0.0, 5.0, 60.0], s.matrix);
    for k in 0..3 {
        s.bvel[k] = m[k] * v[0] + m[3 + k] * v[1] + m[6 + k] * v[2];
    }
    s.rates[1] = 0.5;
    for t in &mut s.tires {
        t.compression = 0.0;
    }
    if rear_on {
        s.tires[2].compression = 0.2;
    }
    let mut state = ModernRampState { held: Some(0), over_foot: true, rate: None };
    step_modern_ramps(&mut state, &mut s, &params, &[ramp], |_, _| 100.0, 1.0 / 60.0, 8192.0);
    (state.held.is_some(), body_to_world(&s.matrix, &s.bvel)[1], s.rates[1])
}

#[test]
fn modern_ramps_leave_from_something_level_with_the_lip_and_not_standing_on_end() {
    let own = [100.0, 150.0, 100.0];
    let check = |got: (bool, f64, f64), up: f64, rate: f64| {
        assert!(!got.0);
        near(got.1, up, 1e-9);
        near(got.2, rate, 1e-9);
    };
    check(over_lip(own, false, 125.0, 0.0), 12.5, 0.0);
    check(over_lip(own, true, 125.0, 0.0), 12.5, 0.0);
    check(over_lip([100.0; 3], true, 125.0, 0.0), 5.0, 0.5);
    check(over_lip(own, true, 112.0, 0.0), 5.0, 0.5);
    check(over_lip(own, false, 140.0, -1.3), 5.0, 0.5);
    check(over_lip([120.0, 100.0, 90.0], false, 125.0, 0.0), 5.361427094105481, -0.46535677352637006);
}

#[test]
fn the_slope_is_read_from_the_tires_where_they_stand_on_something_the_ground_does_not_know() {
    let params = params_with(&scrape_points());
    let rate = |raised: f64, rear_down: bool| {
        let base = 100.0 + raised;
        let ramp = create_ramp(&RampSource { position_ft: Some([1000.0, base, 1000.0]), size_ft: Some([64.0, 40.0, 16.0]), modern_ramp: Some([100.0; 3]), ..Default::default() }, None).unwrap();
        let mut s = create_truck_state(&[1000.0, base, 969.0 - params.hubs[0][2]], 0.0, gear::FIRST, Some(&params));
        s.pos[1] = base + params.tire_radius_ft - s.axles[0].travel;
        s.bvel[2] = 60.0;
        for t in &mut s.tires {
            t.compression = 0.0;
        }
        s.tires[0].compression = 0.2;
        if rear_down {
            s.tires[2].compression = 0.2;
        }
        let mut m = ModernRampState::default();
        let ramps = [ramp];
        step_modern_ramps(&mut m, &mut s, &params, &ramps, |x, z| ramp_height_at(&ramps[0], x, z).unwrap_or(100.0), 1.0 / 60.0, 8192.0);
        assert!(m.over_foot);
        m.rate.unwrap()
    };
    let even = rate(0.0, true);
    assert!((0.0..1.5).contains(&even));
    near(rate(10.0, true), even, 1e-6);
    near(rate(10.0, false), even, 1e-6);
}
