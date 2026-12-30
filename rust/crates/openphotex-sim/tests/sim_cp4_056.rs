//! Community Patch 4 beta 0.56's rules, as `test/sim-cp4-rules.test.ts` checks them in the TS.
use openphotex_sim::cp4::rules::cp4_triangle_rules;
use openphotex_sim::mtm2::collide::box_step::{post_step_box, step_box};
use openphotex_sim::mtm2::collide::r#box::{create_box, SimBox, Sunk};
use openphotex_sim::mtm2::constants::{Mtm2Rules, MTM2_RULES};
use openphotex_sim::mtm2::truck::drivetrain::{delivered_torque, engine_torque, TorqueDriver};
use openphotex_sim::mtm2::world::ground::create_terrain_ground;
use openphotex_sim::mtm2::world::terrain::create_terrain_256;

#[test]
fn no_automatic_gearbox_penalty_and_a_floor_in_reverse() {
    let cp4 = cp4_triangle_rules();
    assert_eq!((cp4.auto_shift_torque, cp4.reverse_torque_rpm, cp4.sunk_props), (Some(1.0), Some(800.0), Some(true)));
    let auto = TorqueDriver { human: true, auto_shift: true, difficulty: 1, auto_shift_torque: cp4.auto_shift_torque, ..Default::default() };
    assert_eq!(delivered_torque(2000.0, 1.0, &auto), engine_torque(2000.0));
    let floor = TorqueDriver { human: true, difficulty: 1, floor_rpm: Some(800.0), ..Default::default() };
    assert_eq!(delivered_torque(6000.0, 0.5, &floor), 0.5 * engine_torque(800.0));
    assert_eq!(delivered_torque(2000.0, 1.0, &floor), engine_torque(2000.0));
}

fn push(rules: &Mtm2Rules, sunk_ft: f64) -> (Vec<f64>, SimBox) {
    let ground = create_terrain_ground(create_terrain_256(vec![50u8; 65536], None).unwrap(), None, 0, None, rules);
    let mut b = create_box(&[1000.0, 102.0 - sunk_ft, 1000.0], &[4.0, 4.0, 4.0], 10.0, &[0.0; 3]);
    let mut y = Vec::new();
    for _ in 0..120 {
        b.bvel[0] = 20.0;
        b.vel[0] = 20.0;
        b.rates = [0.0; 3];
        step_box(&mut b, &ground, 1.0 / 60.0);
        post_step_box(&mut b, &ground);
        y.push(b.pos[1] - 100.0);
    }
    (y, b)
}

#[test]
fn a_sunk_prop_comes_out_as_it_travels() {
    let cp4 = cp4_triangle_rules();
    let old = push(&MTM2_RULES, 1.5).0;
    let (now, b) = push(&cp4, 1.5);
    assert!(old[0] > 1.5, "{}", old[0]);
    assert!(now[0] < 0.8 && now[5] < 1.6 && now[5] > now[0] && now[119] > 1.5, "{now:?}");
    assert_eq!(b.sunk, Sunk::Free);
    let on = Mtm2Rules { sunk_props: Some(true), ..MTM2_RULES.clone() };
    assert_eq!(push(&on, 0.1).0, push(&MTM2_RULES, 0.1).0);
}
