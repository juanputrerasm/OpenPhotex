//! Port of test/sim-mtm2-wheel-hook.test.ts: the host's wheel hook (docs/SIM_MTM2.md "A wheel hook").

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::mtm2::*;
use std::cell::Cell;

struct Hook<B: Fn(&mut WheelDrive), A: Fn(&WheelDrive, &mut WheelForce)>(B, A);
impl<B: Fn(&mut WheelDrive), A: Fn(&WheelDrive, &mut WheelForce)> WheelHook for Hook<B, A> {
    fn before_drive(&self, w: &mut WheelDrive) {
        (self.0)(w)
    }
    fn after_drive(&self, w: &WheelDrive, f: &mut WheelForce) {
        (self.1)(w, f)
    }
}

fn run(hook: Option<&dyn WheelHook>, y: f64, steps: usize, throttle: f64, brake: f64) -> Mtm2TruckState {
    let heights = (0..65536).map(|k| (60.0 + 5.0 * ((k % 256) as f64 * 0.5).sin() + 5.0 * ((k >> 8) as f64 * 0.37).cos()) as u8).collect();
    let g = ground_of(create_terrain_256(heights, None).unwrap());
    let p = params_with(&scrape_points());
    let mut s = create_truck_state(&[4000.0, y, 4000.0], 0.3, gear::FIRST, Some(&p));
    for i in 0..steps {
        s.controls.throttle = throttle;
        s.controls.brake_front = brake;
        s.controls.brake_rear = brake;
        s.controls.steer = (i as f64 / 40.0).sin() * 0.3;
        let c = StepContext { wheel_hook: hook, ..ctx(&g, true) };
        step_truck(&mut s, &p, &c, 1.0 / 60.0);
        post_step_truck(&mut s, &p, &g, 1.0 / 60.0);
    }
    s
}

#[test]
fn a_hook_that_changes_nothing_leaves_the_step_as_it_was() {
    let idle = Hook(|_: &mut WheelDrive| {}, |_: &WheelDrive, _: &mut WheelForce| {});
    // Debug writes a float's shortest exact form: equal text is equal bits.
    assert_eq!(format!("{:?}", run(Some(&idle), 140.0, 600, 1.0, 0.0)), format!("{:?}", run(None, 140.0, 600, 1.0, 0.0)));
}

#[test]
fn before_drive_is_called_for_every_wheel_and_after_drive_follows_it_on_the_ground() {
    let (last, air, pending) = (Cell::new(3), Cell::new(0), Cell::new(0));
    let h = Hook(
        |w: &mut WheelDrive| {
            assert_eq!(w.wheel, (last.get() + 1) % 4);
            last.set(w.wheel);
            if w.on_ground { pending.set(pending.get() + 1) } else { air.set(air.get() + 1) }
            assert_eq!((w.torque_rpm, w.torque_scale), (w.rpm, 1.0));
        },
        |w: &WheelDrive, f: &mut WheelForce| {
            assert_eq!(w.wheel, last.get());
            assert!(w.on_ground && f.force.abs() <= f.limit + 1e-9 && f.grip_scale == 1.0);
            pending.set(pending.get() - 1);
        },
    );
    run(Some(&h), 140.0, 600, 1.0, 0.0);
    assert!(air.get() > 0);
    assert_eq!(pending.get(), 0);
}

#[test]
fn what_the_hook_gives_back_is_used() {
    let none = Hook(|w: &mut WheelDrive| w.torque_scale = 0.0, |_: &WheelDrive, _: &mut WheelForce| {});
    assert!(run(Some(&none), 140.0, 200, 1.0, 0.0).bvel[2] < run(None, 140.0, 200, 1.0, 0.0).bvel[2] / 2.0);
    let set = Hook(|_: &mut WheelDrive| {}, |_: &WheelDrive, f: &mut WheelForce| (f.force, f.spin, f.grip_scale) = (0.0, 7.0, 0.0));
    let s = run(Some(&set), 140.0, 200, 1.0, 0.0);
    assert!(s.tires.iter().any(|t| t.on_ground));
    assert!(s.tires.iter().filter(|t| t.on_ground).all(|t| t.spin == 7.0 && t.grip == 0.0));
}

#[test]
fn a_brake_in_the_air_slows_the_engine_as_the_game_s_own_does() {
    let h = Hook(|w: &mut WheelDrive| w.brake = 1.0, |_: &WheelDrive, _: &mut WheelForce| {});
    assert_eq!(run(Some(&h), 4000.0, 30, 0.0, 0.0).rpm, run(None, 4000.0, 30, 0.0, 1.0).rpm);
}
