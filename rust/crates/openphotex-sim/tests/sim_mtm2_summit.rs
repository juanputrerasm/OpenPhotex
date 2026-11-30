//! Port of test/sim-mtm2-summit.test.ts: Summit Rumble scoring (race/summit.rs).

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

use openphotex_sim::mtm2::*;

fn boxes() -> (SimBox, SimBox) {
    (
        create_box(&[100.0, 50.0, 100.0], &[64.0, 92.0, 64.0], 0.0, &[0.0; 3]),
        create_box(&[100.0, 40.0, 100.0], &[128.0, 42.0, 128.0], 0.0, &[0.0; 3]),
    )
}
const ZONE: [f64; 3] = [100.0, 50.0, 100.0];
const ON: [f64; 3] = [150.0, 40.0, 100.0];
const OFF: [f64; 3] = [400.0, 50.0, 100.0];

fn run(s: &mut Summit, positions: &[[f64; 3]], seconds: f64, dt: f64) {
    let mut t = 0.0;
    while t < seconds {
        summit_tick(s, positions, dt);
        t += dt;
    }
}

fn summit(n: usize) -> Summit {
    let (zone, top) = boxes();
    create_summit(n, zone, top, false, 1.0)
}

#[test]
fn summit_rumble_10_per_whole_second_in_the_zone_nothing_on_the_summit_minus_1_per_second_outside() {
    let mut s = summit(3);
    run(&mut s, &[ZONE, ON, OFF], 10.5, 1.0 / 60.0);
    assert_eq!(s.trucks.iter().map(|t| t.state).collect::<Vec<_>>(), [2, 1, 0]);
    assert_eq!(s.trucks[0].score, 100.0);
    assert_eq!(s.trucks[1].score, 0.0);
    assert_eq!(s.trucks[2].score, -10.0);
}

#[test]
fn summit_rumble_leaving_the_summit_costs_50_once_per_2_s_cooldown() {
    let mut s = summit(1);
    run(&mut s, &[ON], 0.1, 1.0 / 60.0);
    summit_tick(&mut s, &[OFF], 1.0 / 60.0);
    assert_eq!(s.trucks[0].score, -50.0);
    assert!((s.trucks[0].cooldown - 2.0).abs() < 1e-9);
    summit_tick(&mut s, &[ON], 1.0 / 60.0);
    summit_tick(&mut s, &[OFF], 1.0 / 60.0);
    assert_eq!(s.trucks[0].score, -50.0);
    run(&mut s, &[ON], 2.1, 1.0 / 60.0);
    summit_tick(&mut s, &[OFF], 1.0 / 60.0);
    assert_eq!(s.trucks[0].score, -100.0);
}

#[test]
fn summit_rumble_the_boxes_are_tested_without_their_angles_strictly_inside_the_half_extents() {
    let mut s = summit(1);
    summit_tick(&mut s, &[[100.0 + 32.0, 50.0, 100.0]], 1.0 / 60.0);
    assert_eq!(s.trucks[0].state, 1);
    summit_tick(&mut s, &[[100.0 + 31.9, 50.0, 100.0]], 1.0 / 60.0);
    assert_eq!(s.trucks[0].state, 2);
}
