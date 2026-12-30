//! Port of test/sim-mtm2-driveline-hook.test.ts: the host's own driveline (docs/SIM_MTM2.md).

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::mtm2::*;

struct Drive<F: Fn(&mut TruckDriveline)>(F);
impl<F: Fn(&mut TruckDriveline)> DrivelineHook for Drive<F> {
    fn drive(&self, t: &mut TruckDriveline) {
        (self.0)(t)
    }
}

fn run(hook: &dyn DrivelineHook, steps: usize, slope: usize) -> Mtm2TruckState {
    let heights = (0..65536).map(|k| (60 + slope * (k >> 8) / 4) as u8).collect();
    let g = ground_of(create_terrain_256(heights, None).unwrap());
    let p = params_with(&scrape_points());
    let mut s = create_truck_state(&[4000.0, g.height(4000.0, 4000.0) + 5.0, 4000.0], 0.0, gear::FIRST, Some(&p));
    for _ in 0..steps {
        s.controls.throttle = 1.0;
        let c = StepContext { driveline: Some(hook), ..ctx(&g, true) };
        step_truck(&mut s, &p, &c, 1.0 / 60.0);
        post_step_truck(&mut s, &p, &g, 1.0 / 60.0);
    }
    s
}

#[test]
fn a_driveline_takes_the_place_of_the_gearbox_the_engine_and_the_tires_forces() {
    let coast = run(&Drive(|_| {}), 300, 0);
    assert_eq!(coast.controls.gear, gear::FIRST);
    assert!(coast.bvel[0].hypot(coast.bvel[2]) < 0.5);
    let driven = run(
        &Drive(|t| {
            (t.gear, t.rpm, t.driving) = (8, 4321.0, true);
            for w in &mut t.wheels {
                w.spin = 9.0;
                w.force = if w.on_ground { 500.0 } else { 0.0 };
            }
        }),
        300,
        0,
    );
    assert_eq!((driven.controls.gear, driven.rpm), (8, 4321.0));
    assert!(driven.tires.iter().all(|t| t.spin == 9.0));
    assert!(driven.bvel[2] > 15.0 && driven.bvel[2] < 35.0, "{}", driven.bvel[2]);
}

#[test]
fn on_a_slope_the_wheels_are_told_the_speed_the_step_would_end_with() {
    let away = |s: &Mtm2TruckState| (s.pos[0] - 4000.0).hypot(s.pos[2] - 4000.0);
    let hold = Drive(|t| {
        let down = t.wheels.iter().filter(|w| w.on_ground).count() as f64;
        let k = t.mass_slug / t.dt / down;
        for w in t.wheels.iter_mut().filter(|w| w.on_ground) {
            (w.force, w.side_force) = (-w.road_speed * k, -w.side_speed * k);
        }
    });
    assert!(away(&run(&Drive(|_| {}), 240, 8)) > 5.0);
    assert!(away(&run(&hold, 240, 8)) < 1.0);
}
