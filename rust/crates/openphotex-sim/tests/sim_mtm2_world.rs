//! Port of test/sim-mtm2-world.test.ts: MTM2 simulation foundations: rotations, fixed-point time and the terrain
//! sampler, against hand-computed values (OpenMTM2 docs/MTM2_PHYSICS.md §1, §2.1, §2.2).

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::mtm2::*;
use std::f64::consts::PI;

#[test]
fn m_is_ry_rx_rz_forward_column_yaw_to_x_pitch_nose_down() {
    let m = euler_matrix(0.0, 0.0, PI / 2.0);
    near_vec(&body_to_world(&m, &[0.0, 0.0, 1.0]), &[1.0, 0.0, 0.0], 1e-9);
    // Positive theta turns the nose down (forward column y = -sin theta).
    let m = euler_matrix(0.3, 0.0, 0.0);
    near_vec(&body_to_world(&m, &[0.0, 0.0, 1.0]), &[0.0, -(0.3f64).sin(), (0.3f64).cos()], 1e-9);
    // Positive phi raises the body x axis: world y = sin phi.
    let m = euler_matrix(0.0, 0.2, 0.0);
    near_vec(&body_to_world(&m, &[1.0, 0.0, 0.0]), &[(0.2f64).cos(), (0.2f64).sin(), 0.0], 1e-9);
    // The general forward column.
    let (t, p, s) = (0.4f64, -0.7f64, 2.1f64);
    let m = euler_matrix(t, p, s);
    near_vec(&body_to_world(&m, &[0.0, 0.0, 1.0]), &[t.cos() * s.sin(), -t.sin(), t.cos() * s.cos()], 1e-9);
}

#[test]
fn the_matrix_is_orthonormal_world_to_body_inverts_it_and_the_angles_come_back() {
    for [t, p, s] in [[0.1, 0.2, 0.3], [-1.2, 2.5, -3.0], [1.5, -0.1, 0.0]] {
        let m = euler_matrix(t, p, s);
        let b = world_to_body(&m, &body_to_world(&m, &[1.5, -2.0, 3.25]));
        near_vec(&b, &[1.5, -2.0, 3.25], 1e-9);
        near_vec(&matrix_to_euler(&m), &[t, p, s], 1e-9);
    }
}

#[test]
fn angle_helpers() {
    near(wrap_pi(3.0 * PI / 2.0), -PI / 2.0, 1e-9);
    near(wrap_pi(-3.0 * PI / 2.0), PI / 2.0, 1e-9);
    near(wrap_two_pi(-PI / 2.0), 3.0 * PI / 2.0, 1e-9);
    near(heading(1.0, 0.0), PI / 2.0, 1e-9);
    near(heading(0.0, 1.0), 0.0, 1e-9);
}

#[test]
fn fixed_point_time_16_16() {
    assert_eq!(seconds_to_fixed(1.0), 65536.0);
    assert_eq!(seconds_to_fixed(3.0), 196608.0);
    assert_eq!(seconds_to_fixed(1.0 / 3.0), 21845.0);
    near(fixed_to_seconds(98304.0), 1.5, 1e-9);
}

/// A terrain whose corner (row, col) is set from a function of both, in 2 ft steps.
fn terrain_from(f: impl Fn(usize, usize) -> u8, water: Option<f64>) -> Mtm2Terrain {
    let mut h = vec![0u8; 65536];
    for r in 0..256 {
        for c in 0..256 {
            h[r * 256 + c] = f(r, c);
        }
    }
    create_terrain_256(h, water).unwrap()
}

#[test]
fn terrain_rows_follow_z_and_columns_follow_x() {
    let t = terrain_from(|r, c| if r == 3 && c == 5 { 10 } else { 0 }, None);
    assert_eq!(terrain_height_at(&t, 5.0 * 32.0, 3.0 * 32.0), 20.0);
    assert_eq!(terrain_height_at(&t, 3.0 * 32.0, 5.0 * 32.0), 0.0);
}

#[test]
fn checkerboard_split() {
    assert!(cell_splits_main_diagonal(0, 0));
    assert!(!cell_splits_main_diagonal(0, 1));
    assert!(cell_splits_main_diagonal(7, 3));
    let even = terrain_from(|r, c| if r == 1 && c == 0 { 4 } else { 0 }, None);
    near(terrain_height_at(&even, 0.25 * 32.0, 0.75 * 32.0), 4.0, 1e-9);
    near(terrain_height_at(&even, 0.75 * 32.0, 0.25 * 32.0), 0.0, 1e-9);
    let odd = terrain_from(|r, c| if r == 1 && c == 1 { 4 } else { 0 }, None);
    near(terrain_height_at(&odd, 32.0 + 0.25 * 32.0, 0.5 * 32.0), 4.0, 1e-9);
    near(terrain_height_at(&odd, 32.0 + 0.75 * 32.0, 0.75 * 32.0), 2.0, 1e-9);
}

#[test]
fn terrain_matches_each_corner_and_is_continuous_across_the_diagonals() {
    let seed = std::cell::Cell::new(7u32);
    let rnd = || {
        let s = js_lcg(seed.get());
        seed.set(s);
        (s >> 8) & 0xff
    };
    let mut h = vec![0u8; 65536];
    for r in 0..256 {
        for c in 0..256 {
            h[r * 256 + c] = rnd() as u8;
        }
    }
    let t = create_terrain_256(h, None).unwrap();
    for (r, c) in [(0usize, 0usize), (10, 11), (200, 3), (255, 255)] {
        near(terrain_height_at(&t, c as f64 * 32.0, r as f64 * 32.0), t.heights[r * 256 + c] as f64 * 2.0, 1e-9);
    }
    for _ in 0..200 {
        let (r, c, f) = (rnd() as i32, rnd() as i32, (rnd() as f64 + 0.5) / 256.0);
        let (x0, z0) = (c as f64 * 32.0, r as f64 * 32.0);
        let a = if cell_splits_main_diagonal(r, c) { [x0 + f * 32.0, z0 + f * 32.0] } else { [x0 + f * 32.0, z0 + (1.0 - f) * 32.0] };
        let eps = 1.0 / 64.0;
        near(terrain_height_at(&t, a[0] + eps, a[1]), terrain_height_at(&t, a[0], a[1] + eps), 1.0);
    }
}

#[test]
fn terrain_wraps_at_8192_ft_negative_positions_included() {
    let t = terrain_from(|r, c| ((r * 7 + c * 3) & 0xff) as u8, None);
    near(terrain_height_at(&t, 100.5, 300.25), terrain_height_at(&t, 100.5 + 8192.0, 300.25 - 8192.0), 1e-9);
    near(terrain_height_at(&t, -10.0, -20.0), terrain_height_at(&t, 8182.0, 8172.0), 1e-9);
    let edge = terrain_from(|r, c| if r == 0 && c == 0 { 5 } else { 0 }, None);
    near(terrain_height_at(&edge, 8191.5, 0.0), 10.0 - 10.0 * (0.5 / 32.0), 1e-9);
}

#[test]
fn positions_are_truncated_to_1_256_ft() {
    let t = terrain_from(|_r, c| c as u8, None);
    near(terrain_height_at(&t, 1.0 + 1.0 / 1024.0, 0.0), terrain_height_at(&t, 1.0, 0.0), 1e-9);
}

#[test]
fn normals_flat_x_slope_and_z_slope_per_triangle() {
    near_vec(&ground_normal(&terrain_from(|_, _| 10, None), 50.0, 50.0, false), &[0.0, 1.0, 0.0], 1e-9);
    let len = (2.0f64).hypot(32.0);
    near_vec(&ground_normal(&terrain_from(|_r, c| c as u8, None), 40.0, 70.0, false), &[-2.0 / len, 32.0 / len, 0.0], 1e-9);
    near_vec(&ground_normal(&terrain_from(|r, _| r as u8, None), 70.0, 40.0, false), &[0.0, 32.0 / len, -2.0 / len], 1e-9);
    let t = terrain_from(|r, c| if r == 1 && c == 0 { 4 } else { 0 }, None);
    let l2 = hypot3(8.0, 32.0, 8.0);
    near_vec(&ground_normal(&t, 8.0, 24.0, false), &[8.0 / l2, 32.0 / l2, -8.0 / l2], 1e-9);
    near_vec(&ground_normal(&t, 24.0, 8.0, false), &[0.0, 1.0, 0.0], 1e-9);
}

#[test]
fn snow_freezes_water_ground_floors_at_the_water_level_flat() {
    let t = terrain_from(|_r, c| c as u8, Some(20.0));
    near(ground_height_at(&t, 5.0 * 32.0, 0.0, false), 10.0, 1e-9);
    near(ground_height_at(&t, 5.0 * 32.0, 0.0, true), 20.0, 1e-9);
    near(ground_height_at(&t, 15.0 * 32.0, 0.0, true), 30.0, 1e-9);
    near_vec(&ground_normal(&t, 5.0 * 32.0, 0.0, true), &[0.0, 1.0, 0.0], 1e-9);
    assert_ne!(ground_normal(&t, 15.0 * 32.0 + 4.0, 4.0, true)[0], 0.0);
    near(ground_height_at(&terrain_from(|_, _| 0, None), 5.0, 5.0, true), 0.0, 1e-9);
}
