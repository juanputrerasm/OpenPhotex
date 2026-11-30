//! Port of test/sim-mtm2-water-drag.test.ts: MTM2 water drag areas (OpenMTM2 docs/MTM2_PHYSICS.md §14.7.1),
//! hand-computed.

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::mtm2::*;
use std::f64::consts::PI;

#[test]
fn wheel_areas_segment_chord_and_depth_full_circle_past_the_diameter_none_when_dry() {
    assert_eq!(wheel_water_areas(0.0, 3.0, 2.0), [0.0; 3]);
    assert_eq!(wheel_water_areas(-1.0, 3.0, 2.0), [0.0; 3]);
    let half = wheel_water_areas(3.0, 3.0, 2.0);
    near(half[0], PI * 9.0 / 2.0, 1e-9);
    near(half[1], 12.0, 1e-9);
    near(half[2], 6.0, 1e-9);
    let a = (0.5f64).acos();
    let q = wheel_water_areas(1.5, 3.0, 2.0);
    near(q[0], 9.0 * a - 1.5 * 3.0 * a.sin(), 1e-9);
    near(q[1], 2.0 * 3.0 * a.sin() * 2.0, 1e-9);
    near(q[2], 3.0, 1e-9);
    let t = wheel_water_areas(4.5, 3.0, 2.0);
    near(t[0], PI * 9.0 - q[0], 1e-9);
    near(t[1], 12.0, 1e-9);
    near(t[2], 9.0, 1e-9);
    let deep = wheel_water_areas(20.0, 3.0, 2.0);
    near(deep[0], PI * 9.0, 1e-9);
    near(deep[2], 12.0, 1e-9);
}

fn points() -> Vec<T3> {
    let mut out = Vec::new();
    for z in [9.0, -9.0] {
        for x in [-4.0, 4.0] {
            for y in [0.0, 3.0, -1.0] {
                out.push([x, y, z]);
            }
        }
    }
    out
}

fn setup(water: Option<f64>) -> (TerrainGround, Mtm2TruckParams, Mtm2TruckState) {
    let terrain = create_terrain_256(vec![5; 65536], None).unwrap();
    let surface = create_surface_map(vec![0; 65536], vec![200], 256).unwrap();
    let ground = create_terrain_ground(terrain, Some(surface), 0, water, &MTM2_RULES);
    let params = params_with(&points());
    let state = create_truck_state(&[100.0, 20.0, 100.0], 0.0, gear::FIRST, Some(&params));
    (ground, params, state)
}

#[test]
fn dry_truck_rho_a_is_the_aero_area_at_air_density() {
    let (g, p, s) = setup(None);
    let f = fluid_areas(&s, &p, &g);
    near(f.rho_a[0], 125.0 * 0.002377, 1e-9);
    near(f.rho_a[1], 150.0 * 0.002377, 1e-9);
    near(f.rho_a[2], 75.0 * 0.002377, 1e-9);
    assert!(!f.splash);
}

#[test]
fn hull_faces_a_fully_wet_front_face_and_bottom_face_move_area_from_air_to_water() {
    let (g, p, mut s) = setup(Some(30.0));
    s.water_depths = [2.0; 16];
    s.bvel[2] = 20.0;
    let f = fluid_areas(&s, &p, &g);
    let pp = &s.points;
    let fz = ((pp[7 * 3] - pp[0]) * (pp[7 * 3 + 1] - pp[1])).abs();
    let fy = ((pp[11 * 3] - pp[0]) * (pp[11 * 3 + 2] - pp[2])).abs();
    near(f.rho_a[2], fz * 0.15 + (75.0 - fz).max(0.0) * 0.002377, 1e-9);
    near(f.rho_a[1], fy * 0.15 + (150.0 - fy).max(0.0) * 0.002377, 1e-9);
    near(f.rho_a[0], 125.0 * 0.002377, 1e-9);
    assert!(f.splash);
}

#[test]
fn hull_face_with_one_wet_corner_half_the_product_of_its_legs() {
    let (g, _, mut s) = setup(Some(30.0));
    s.water_depths = [0.0; 16];
    s.water_depths[0] = 2.0;
    s.normals[0..3].copy_from_slice(&[0.6, 0.8, 0.0]);
    let (area, density) = hull_face_water_area(&s, &g, &[1, 2, 7, 8], 2);
    near(area, 0.5 * (2.0f64 * 0.6 * 2.0 * 0.8).abs(), 1e-9);
    assert_eq!(density, 0.15);
}

#[test]
fn wheels_in_water_add_their_areas_at_water_density() {
    let (g, p, mut s) = setup(Some(30.0));
    s.water_depths = [0.0; 16];
    for t in s.tires.iter_mut() {
        t.water_depth = p.tire_radius_ft;
        t.water_point = [100.0, 10.0, 100.0];
    }
    let f = fluid_areas(&s, &p, &g);
    let w = wheel_water_areas(p.tire_radius_ft, p.tire_radius_ft, p.tire_width_ft);
    near(f.rho_a[0], 2.0 * w[0] * 0.15 + (125.0 - 2.0 * w[0]) * 0.002377, 1e-9);
    near(f.rho_a[1], 4.0 * w[1] * 0.15 + (150.0 - 4.0 * w[1]) * 0.002377, 1e-9);
    near(f.rho_a[2], 2.0 * w[2] * 0.15 + (75.0 - 2.0 * w[2]) * 0.002377, 1e-9);
}

#[test]
fn a_truck_driving_into_deep_water_slows_far_more_than_on_land() {
    let run = |level: Option<f64>| {
        let (g, p, mut s) = setup(level);
        s.pos[1] = 12.0;
        let c = ctx(&g, true);
        s.bvel[2] = 40.0;
        for _ in 0..120 {
            step_truck(&mut s, &p, &c, 1.0 / 60.0);
            post_step_truck(&mut s, &p, &g, 1.0 / 60.0);
        }
        s.bvel[2]
    };
    let (land, water) = (run(None), run(Some(14.0)));
    assert!(water < land - 5.0, "water {water} vs land {land}");
}
