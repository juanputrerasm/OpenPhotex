//! Port of test/sim-mtm2-wrap.test.ts: the world as a torus (mtm2/world/wrap.rs; OpenMTM2
//! docs/MONSTER_EXE_ANALYSIS.md "The wrapping world").

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::mtm2::*;
use std::f64::consts::PI;

const W: f64 = 8192.0;

fn truck(pos: T3, heading: f64) -> (Mtm2TruckState, Mtm2TruckParams) {
    let p = params_with(&TRK_HULL);
    (create_truck_state(&pos, heading, gear::NEUTRAL, Some(&p)), p)
}

#[test]
fn coordinates_and_differences_on_the_torus() {
    assert_eq!(wrap_coord(8200.0, W), 8.0);
    assert_eq!(wrap_coord(-8.0, W), 8184.0);
    assert_eq!(wrap_coord(100.0, W), 100.0);
    assert_eq!(wrap_delta(8190.0 - 5.0, W), -7.0, "the short way round");
    assert_eq!(wrap_delta(5.0 - 8190.0, W), 7.0);
    assert_eq!(wrap_delta(300.0, W), 300.0);
    assert_eq!(nearest_shift(5.0, 8190.0, W), 8192.0, "the copy of 5 nearest 8190 is 8197");
    assert_eq!(nearest_shift(8190.0, 5.0, W), -8192.0);
    assert_eq!(nearest_shift(4000.0, 4100.0, W), 0.0);
}

#[test]
fn a_truck_is_wrapped_as_the_game_wraps_it() {
    let (mut s, _) = truck([8195.0, 106.0, -3.0], 0.0);
    s.bvel = [1.0, 2.0, 30.0];
    assert_eq!(wrap_truck(&mut s, W), [-8192.0, 8192.0]);
    assert_eq!(s.pos, [3.0, 106.0, 8189.0]);
    assert_eq!(s.prev_pos, [3.0, 106.0, 8189.0], "its last position goes with it");
    assert_eq!(s.bvel, [1.0, 2.0, 30.0]);
    assert_eq!(wrap_truck(&mut s, W), [0.0, 0.0]);
    let (mut edge, _) = truck([8192.0, 106.0, 0.0], 0.0);
    assert_eq!(wrap_truck(&mut edge, W), [0.0, 0.0]);
}

#[test]
fn two_trucks_either_side_of_the_seam_collide_as_two_side_by_side_do() {
    let ground = flat_ground(50);
    let c = ctx(&ground, false);
    let dt = 1.0 / 60.0;
    let meet = |ax: f64, bx: f64| {
        let (mut a, mut b) = (truck([ax, 106.0, 1000.0], 0.0), truck([bx, 106.0, 1000.0], 0.0));
        for _ in 0..90 {
            for t in [&mut a, &mut b] {
                step_truck(&mut t.0, &t.1, &c, dt);
                post_step_truck(&mut t.0, &t.1, &ground, dt);
            }
        }
        for t in [&mut a, &mut b] {
            t.0.bvel = [0.0; 3];
            t.0.rates = [0.0; 3];
            t.0.ext_force = [0.0; 3];
            t.0.ext_moment = [0.0; 3];
        }
        a.0.pos[0] = ax;
        b.0.pos[0] = bx;
        a.0.pos[2] = 1000.0;
        b.0.pos[2] = 1000.0;
        b.0.bvel[0] = -5.0;
        let met = collide_trucks(TruckBody { s: &mut a.0, p: &a.1 }, TruckBody { s: &mut b.0, p: &b.1 }, dt, &MTM2_RULES, W);
        (met, a.0.ext_force[0], b.0.ext_force[0], b.0.pos[0])
    };
    let (inside, across) = (meet(1000.0, 1006.0), meet(8189.0, 3.0));
    assert!(inside.0.hull || inside.0.wheels, "side by side they meet");
    assert_eq!(across.0, inside.0);
    assert!((across.1 - inside.1).abs() < 1e-6 && (across.2 - inside.2).abs() < 1e-6, "forces {} and {}", across.1, inside.1);
    assert!(across.3 < 100.0, "b stays on its own side of the seam, at {}", across.3);
    assert_eq!(meet(1000.0, 5000.0).0, TruckContact { hull: false, wheels: false });
}

#[test]
fn ground_boxes_are_placed_beside_the_truck_across_the_maps_edge() {
    let (ra0, mut ra1) = (vec![50u8; 65536], vec![50u8; 65536]);
    ra1[5 * 256] = 60; // a box in column 0
    let around = |x: f64| {
        let mut out = Vec::new();
        ground_boxes_around(&ra0, &ra1, x, 5.0 * 32.0 + 16.0, &mut out, 2.0, 256, 0.0).unwrap();
        out
    };
    let boxes = around(8190.0);
    assert_eq!(boxes.len(), 1);
    assert_eq!(boxes[0].pos[0], 8192.0 + 16.0, "beside a truck at the far edge, not a world away");
    assert_eq!(around(20.0)[0].pos[0], 16.0);
    assert_eq!(around(8192.0 + 20.0)[0].pos[0], 8192.0 + 16.0);
}

#[test]
fn a_road_or_a_deck_over_the_terrain_is_the_same_a_world_away() {
    let base = flat_ground(50);
    let positions = [0.0, 110.0, 0.0, 0.0, 110.0, 64.0, 64.0, 110.0, 64.0, 0.0, 110.0, 0.0, 64.0, 110.0, 64.0, 64.0, 110.0, 0.0];
    let road = create_road_ground(base, RoadTriangles { positions: &positions, surface_values: &[100, 100] });
    assert_eq!(road.height(10.0, 10.0), 110.0);
    assert_eq!(road.height(8192.0 + 10.0, 10.0), 110.0);
    assert_eq!(road.height(10.0, -8192.0 + 10.0), 110.0);
    assert_eq!(road.height(-10.0, 10.0), 100.0, "off the road");
}

#[test]
fn a_truck_against_a_box_across_the_seam_by_the_copy_nearest_the_box() {
    let mut b = create_box(&[4.0, 106.0, 1000.0], &[8.0, 12.0, 40.0], 0.0, &[0.0; 3]);
    let (mut s, p) = truck([8186.0, 106.0, 1000.0], PI / 2.0);
    s.bvel[2] = 30.0;
    let before = s.pos;
    let hit = |s: &mut Mtm2TruckState, b: &mut SimBox| {
        collide_truck_immovable_box(s, &p, b, 1.0 / 60.0, None);
        s.depths.iter().any(|&d| d > 0.0)
    };
    assert!(!hit(&mut s, &mut b), "by their numbers they are a world apart");
    s.depths = [-1e9; 16];
    let (bx, bz) = (b.pos[0], b.pos[2]);
    assert!(with_nearest(&mut s, bx, bz, W, |s| hit(s, &mut b)), "as the nearest copy, the hull is in the box");
    assert_eq!(s.pos, before, "and the truck is back where it was");
}
