//! Port of test/sim-mtm2-dynamics.test.ts: MTM2 truck dynamics (OpenMTM2 docs/MTM2_PHYSICS.md §14): invariants on
//! synthetic ground. These check behaviour the rules imply (free fall, settling, staying put, determinism); they are
//! not tuned against recordings.

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::mtm2::*;
use std::f64::consts::PI;

struct Rig<'a> {
    params: Mtm2TruckParams,
    state: Mtm2TruckState,
    ground: &'a TerrainGround,
}

impl<'a> Rig<'a> {
    fn new(ground: &'a TerrainGround, pos: T3, heading: f64) -> Self {
        let params = params_with(&scrape_points());
        let state = create_truck_state(&pos, heading, gear::FIRST, Some(&params));
        Rig { params, state, ground }
    }

    fn run(&mut self, seconds: f64, dt: f64, held: KeyInput) {
        let steps = js_round(seconds / dt) as usize;
        let ctx = ctx(self.ground, true);
        for _ in 0..steps {
            let cc = ControlContext {
                dt,
                auto_shift: true,
                forward_speed: self.state.bvel[2],
                drag_mode: false,
                segments: 0.0,
                ..Default::default()
            };
            apply_keyboard(&mut self.state.controls, &held, &cc);
            step_truck(&mut self.state, &self.params, &ctx, dt);
            post_step_truck(&mut self.state, &self.params, self.ground, dt);
        }
    }
}

const NONE: KeyInput = KeyInput { accelerate: false, brake: false, left: false, right: false, shift_up: false, shift_down: false };

#[test]
fn free_fall_velocity_grows_at_g_no_contacts() {
    let g = flat_ground(50);
    let mut t = Rig::new(&g, [4000.0, 300.0, 4000.0], 0.0);
    t.run(0.5, 1.0 / 60.0, NONE);
    assert!((t.state.bvel[1] + 32.174 * 0.5).abs() < 0.2, "{}", t.state.bvel[1]);
    assert_eq!(t.state.contact_count, 0);
    assert!(t.state.tires.iter().all(|x| !x.on_ground));
}

#[test]
fn a_dropped_truck_lands_on_its_wheels_and_comes_to_rest() {
    let g = flat_ground(50);
    let mut t = Rig::new(&g, [4000.0, 108.0, 4000.0], 0.0);
    t.run(8.0, 1.0 / 60.0, NONE);
    let s = &t.state;
    assert!(finite(s));
    assert_eq!(s.bvel, [0.0; 3]);
    assert!(s.tires.iter().all(|x| x.on_ground));
    for j in 0..12 {
        assert!(s.depths[j] < -0.25, "hull point {j}: {}", s.depths[j]);
    }
    for x in &s.tires {
        assert!(x.compression > 0.6 && x.compression < 1.4, "{}", x.compression);
    }
    assert!(s.pos[1] > 105.0 && s.pos[1] < 107.0, "{}", s.pos[1]);
    assert!(s.euler[0].abs() < 0.02 && s.euler[1].abs() < 0.02);
    let y = s.pos[1];
    t.run(2.0, 1.0 / 60.0, NONE);
    assert_eq!(t.state.pos[1], y, "stays put");
}

#[test]
fn full_throttle_speed_builds_the_gearbox_shifts_up_the_engine_stays_under_its_limit() {
    let g = flat_ground(50);
    let mut t = Rig::new(&g, [1000.0, 106.2, 1000.0], 0.0);
    t.run(1.0, 1.0 / 60.0, NONE);
    let mut gears = Vec::new();
    let mut last = 0.0;
    for i in 0..8 {
        t.run(1.0, 1.0 / 60.0, KeyInput { accelerate: true, ..NONE });
        let speed = t.state.bvel[2];
        assert!(speed > last, "second {i}: {speed} <= {last}");
        last = speed;
        gears.push(t.state.controls.gear);
        assert!(t.state.rpm <= 8500.0);
    }
    let mut seen: Vec<i32> = Vec::new();
    for g in &gears {
        if !seen.contains(g) {
            seen.push(*g);
        }
    }
    let expected: Vec<i32> = [gear::FIRST, gear::SECOND, gear::THIRD].into_iter().filter(|g| gears.contains(g)).collect();
    assert_eq!(seen, expected);
    assert_eq!(*gears.last().unwrap(), gear::THIRD);
    assert!((t.state.pos[0] - 1000.0).abs() < 1.0);
}

#[test]
fn steering_right_turns_the_heading_towards_x_braking_stops_the_truck() {
    let g = flat_ground(50);
    let mut t = Rig::new(&g, [1000.0, 106.2, 1000.0], 0.0);
    t.run(4.0, 1.0 / 60.0, KeyInput { accelerate: true, ..NONE });
    t.run(1.5, 1.0 / 60.0, KeyInput { accelerate: true, right: true, ..NONE });
    assert!(t.state.euler[2] > 0.3 && t.state.euler[2] < PI, "{}", t.state.euler[2]);
    t.run(4.0, 1.0 / 60.0, KeyInput { brake: true, ..NONE });
    // Holding brake once stopped selects Reverse and backs up, as the game does.
    assert_eq!(t.state.controls.gear, gear::REVERSE);
}

#[test]
fn deterministic_two_runs_give_identical_states() {
    let go = || {
        let g = flat_ground(50);
        let mut t = Rig::new(&g, [1000.0, 108.0, 1000.0], 0.3);
        t.run(3.0, 1.0 / 60.0, KeyInput { accelerate: true, left: true, ..NONE });
        t.state
    };
    let (a, b) = (go(), go());
    assert_eq!(a.pos, b.pos);
    assert_eq!(a.rates, b.rates);
}

#[test]
fn no_nan_on_rough_ground_from_many_starting_poses() {
    let seed = std::cell::Cell::new(3u32);
    let rnd = || {
        let s = js_lcg(seed.get());
        seed.set(s);
        s as f64 / 4294967296.0
    };
    let mut heights = vec![0u8; 65536];
    for r in 0..256 {
        for c in 0..256 {
            heights[r * 256 + c] = (50.0 + js_round(6.0 * (r as f64 / 3.0).sin() * (c as f64 / 4.0).cos())) as u8;
        }
    }
    let g = ground_of(create_terrain_256(heights, None).unwrap());
    for k in 0..20 {
        let pos = [2000.0 + rnd() * 2000.0, 130.0 + rnd() * 40.0, 2000.0 + rnd() * 2000.0];
        let mut t = Rig::new(&g, pos, rnd() * 6.0);
        t.state.euler[0] = (rnd() - 0.5) * 2.0;
        t.state.euler[1] = (rnd() - 0.5) * 3.0;
        t.state.rates[2] = (rnd() - 0.5) * 4.0;
        let (acc, left) = (rnd() > 0.5, rnd() > 0.7);
        t.run(4.0, 1.0 / 60.0, KeyInput { accelerate: acc, left, ..NONE });
        assert!(finite(&t.state), "pose {k}");
        for j in 0..16 {
            assert!(t.state.depths[j] < 3.0, "pose {k} point {j}: {}", t.state.depths[j]);
        }
    }
}

// The game zeroes the motion below 0.1 ft/s (§14.9), which freezes the settling bounce at a point that depends on the
// step length; a few tenths of a foot apart is that rule, not drift.
#[test]
fn rest_height_agrees_across_step_lengths() {
    let heights: Vec<f64> = [1.0 / 30.0, 1.0 / 60.0, 1.0 / 120.0]
        .iter()
        .map(|&dt| {
            let g = flat_ground(50);
            let mut t = Rig::new(&g, [4000.0, 108.0, 4000.0], 0.0);
            t.run(8.0, dt, NONE);
            t.state.pos[1]
        })
        .collect();
    let (lo, hi) = heights.iter().fold((f64::INFINITY, f64::NEG_INFINITY), |(a, b), &h| (a.min(h), b.max(h)));
    assert!(hi - lo < 0.6, "{heights:?}");
}
