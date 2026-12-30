//! Port of test/sim-mtm2-truck.test.ts: MTM2 truck parameters, drivetrain and keyboard controls (OpenMTM2
//! docs/MTM2_PHYSICS.md §3, §5.2; MONSTER_EXE_ANALYSIS.md §7, §8.4, §8.5), hand-computed.

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

mod mtm2_common;
use mtm2_common::near;
use openphotex_sim::mtm2::*;
use std::f64::consts::PI;

fn setup(difficulty: Option<i32>, cpu: Option<bool>, auto_shift: Option<bool>, sonic: Option<bool>) -> Mtm2TruckSetup {
    Mtm2TruckSetup { difficulty, cpu, auto_shift, sonic_track: sonic, ..Default::default() }
}

#[test]
fn defaults_10000_lb_310_8_slug_default_anchors_and_soft_springs() {
    let p = create_truck_params(&Mtm2TruckGeometry::default(), &Mtm2TruckSetup::default());
    assert_eq!(p.weight_lb, 10000.0);
    near(p.mass_slug, 310.81, 0.01);
    assert_eq!(p.hubs, default_wheel_anchors());
    assert_eq!(p.front_axle_z, 5.67);
    assert_eq!(p.rear_axle_z, -4.0);
    near(p.spring[0], 2068.2523, 1e-3);
    near(p.spring[1], 5.67 / 9.67 * 5000.0, 1e-6);
    near(p.damper[0], 3.5 * p.spring[0].sqrt(), 1e-6);
    assert_eq!(p.transfer_ratio, 1.185);
    assert_eq!(p.grip_k, 1.75);
    assert_eq!(p.torque_gain, 0.9);
}

#[test]
fn wheelbase_clamp_per_side_half_the_excess_each_never_across_z_0() {
    let hubs = clamp_wheelbase(&[[4.0, -4.0, 7.0], [-4.0, -4.0, 5.0], [4.0, -4.0, -6.0], [-4.0, -4.0, -4.0]]);
    near(hubs[0][2], 6.3, 1e-6);
    near(hubs[2][2], -5.3, 1e-6);
    assert_eq!(hubs[1][2], 5.0);
    assert_eq!(hubs[3][2], -4.0);
    let odd = clamp_wheelbase(&[[4.0, -4.0, 1.0], [-4.0, -4.0, 1.0], [4.0, -4.0, -14.0], [-4.0, -4.0, -14.0]]);
    assert_eq!(odd[0][2], 0.0);
    near(odd[2][2], -14.0 + 1.7, 1e-6);
    let drawn = vec![[4.0, -4.0, 7.0], [-4.0, -4.0, 7.0], [4.0, -4.0, -6.0], [-4.0, -4.0, -6.0]];
    let p = create_truck_params(
        &Mtm2TruckGeometry { wheel_anchors: Some(drawn.clone()), ..Default::default() },
        &Mtm2TruckSetup::default(),
    );
    assert_eq!(p.draw_hubs.to_vec(), drawn);
    near(p.front_axle_z, 6.3, 1e-6);
}

#[test]
fn suspension_sag_soft_1_medium_0_75_hard_0_5_ft_anything_else_soft() {
    for (setting, sag) in [(0, 1.0), (1, 0.75), (2, 0.5), (7, 1.0)] {
        let r = suspension_rates(5.67, -4.0, 10000.0, setting);
        assert_eq!(r.sag, sag);
        near(r.spring[0], (4.0 / 9.67) * 5000.0 / sag, 1e-6);
    }
}

#[test]
fn transfer_ratio_table_by_hundreds_clamped_scaled_by_difficulty() {
    assert_eq!(transfer_ratio(1500.0, difficulty::INTERMEDIATE), 1.185);
    assert_eq!(transfer_ratio(1599.0, difficulty::INTERMEDIATE), 1.185);
    assert_eq!(transfer_ratio(600.0, difficulty::INTERMEDIATE), 1.682);
    assert_eq!(transfer_ratio(5000.0, difficulty::INTERMEDIATE), 1.0);
    assert_eq!(transfer_ratio(300.0, difficulty::INTERMEDIATE), 0.0);
    near(transfer_ratio(1500.0, difficulty::ROOKIE), 1.185 * 1.25, 1e-6);
    near(transfer_ratio(1500.0, difficulty::PROFESSIONAL), 1.185 * 0.75, 1e-6);
}

#[test]
fn grip_and_torque_gains_by_driver() {
    let g = Mtm2TruckGeometry::default();
    let cpu_sonic_pro = create_truck_params(&g, &setup(Some(difficulty::PROFESSIONAL), Some(true), None, Some(true)));
    assert_eq!(cpu_sonic_pro.grip_k, 2.0);
    assert_eq!(cpu_sonic_pro.torque_gain, 1.1);
    assert_eq!(create_truck_params(&g, &setup(Some(difficulty::PROFESSIONAL), Some(true), None, None)).grip_k, 1.75);
    assert_eq!(create_truck_params(&g, &setup(None, None, Some(false), None)).torque_gain, 1.0);
    assert_eq!(create_truck_params(&g, &setup(None, Some(true), None, None)).torque_gain, 1.0);
}

fn driver(human: bool, auto_shift: bool, difficulty: i32, sonic_track: bool, ai_speed: Option<f64>) -> TorqueDriver {
    TorqueDriver { human, auto_shift, difficulty, sonic_track, ai_speed, ..Default::default() }
}

#[test]
fn engine_torque_curve_and_gains() {
    near(engine_torque(2000.0), 1700.0 * (-2.367e-8 * 4e6 + 9.467e-5 * 2000.0 + 0.905), 1e-9);
    near(engine_torque(2000.0), 1699.4, 0.1);
    near(engine_torque(6000.0), 1055.53, 0.01);
    let human = driver(true, true, 1, false, None);
    near(delivered_torque(2000.0, 0.5, &human), 0.5 * engine_torque(2000.0) * 0.9, 1e-6);
    near(delivered_torque(2000.0, 1.0, &driver(true, false, 1, false, None)), engine_torque(2000.0), 1e-6);
    near(delivered_torque(2000.0, 1.0, &driver(false, true, 2, true, None)), engine_torque(2000.0) * 1.1, 1e-6);
}

#[test]
fn cp3_ai_speed_scales_computer_trucks_torque_only() {
    let cpu = driver(false, true, 2, true, Some(0.7));
    near(delivered_torque(2000.0, 1.0, &cpu), engine_torque(2000.0) * 1.1 * 0.7, 1e-6);
    near(delivered_torque(2000.0, 1.0, &TorqueDriver { difficulty: 1, ai_speed: Some(1.3), ..cpu }), engine_torque(2000.0) * 1.3, 1e-6);
    near(delivered_torque(2000.0, 1.0, &TorqueDriver { difficulty: 1, ai_speed: None, ..cpu }), engine_torque(2000.0), 1e-6);
    near(delivered_torque(2000.0, 1.0, &driver(true, false, 1, false, Some(1.3))), engine_torque(2000.0), 1e-6);
}

#[test]
fn gear_ratios_and_drive_force() {
    assert_eq!([1, 2, 3, 4, 5, 6].map(gear_ratio), [0.0, -60.0, 0.0, 40.467, 24.017, 16.45]);
    near(drive_force(1.185, gear::FIRST, 1000.0, 3.0, 0.8), 1.185 * 40.467 * (1000.0 / 3.0) * 0.8 * 0.5, 1e-6);
    assert_eq!(drive_force(1.185, gear::NEUTRAL, 1000.0, 3.0, 0.8), 0.0);
}

#[test]
fn rpm_targets_ground_from_speed_with_an_800_floor_air_from_wheel_spin_wound_by_the_brake() {
    near(ground_target_rpm(1.185, gear::FIRST, 30.0, 3.0, 0.0), 1.185 * 40.467 * 30.0 * 60.0 / (6.0 * PI), 1e-6);
    near(ground_target_rpm(1.185, gear::REVERSE, -2.0, 3.0, 0.0), 800.0, 1e-6);
    near(ground_target_rpm(1.185, gear::NEUTRAL, 30.0, 3.0, 0.5), 4250.0, 1e-6);
    near(ground_target_rpm(1.185, gear::PARK, 30.0, 3.0, 0.0), 800.0, 1e-6);
    let spin_rpm = 10.0 * 24.017 * 1.185 * 60.0 / (2.0 * PI);
    near(air_target_rpm(1.185, gear::SECOND, 10.0, 0.0, 0.0, 0.1), spin_rpm - 320.0, 1e-6);
    near(air_target_rpm(1.185, gear::SECOND, 10.0, 1.0, 0.0, 0.1), 8500.0 - 320.0, 1e-6);
    near(air_target_rpm(1.185, gear::SECOND, 0.0, 0.0, 1.0, 0.1), 0.0, 1e-6);
    near(wheel_spin_from_rpm(spin_rpm, 1.185, gear::SECOND).unwrap(), 10.0, 1e-6);
    assert_eq!(wheel_spin_from_rpm(3000.0, 1.185, gear::NEUTRAL), None);
    near(chase_rpm(1000.0, 3000.0, 0.1, true), 1200.0, 1e-6);
    near(chase_rpm(8400.0, 20000.0, 0.1, true), 8500.0, 1e-6);
    near(chase_rpm(8400.0, 20000.0, 0.1, false), 9560.0, 1e-6);
}

fn gbox(gear: i32, shift_request: i32) -> ControlState {
    ControlState { gear, shift_request, ..create_control_state(gear) }
}

fn gctx(rpm: f64, auto_shift: bool, forward_speed: f64, drag_staging: bool) -> GearboxContext {
    GearboxContext { rpm, auto_shift, forward_speed, drag_staging }
}

#[test]
fn gearbox_automatic_thresholds_manual_requests_park_brakes_drag_staging() {
    let run = |gear: i32, req: i32, c: GearboxContext| {
        let mut b = gbox(gear, req);
        step_gearbox(&mut b, &c);
        b
    };
    assert_eq!(run(gear::FIRST, 0, gctx(7001.0, true, 10.0, false)).gear, gear::SECOND);
    assert_eq!(run(gear::FIRST, 0, gctx(7000.0, true, 10.0, false)).gear, gear::FIRST);
    assert_eq!(run(gear::THIRD, 0, gctx(8000.0, true, 10.0, false)).gear, gear::THIRD);
    assert_eq!(run(gear::SECOND, 0, gctx(3499.0, true, 10.0, false)).gear, gear::FIRST);
    assert_eq!(run(gear::FIRST, 0, gctx(900.0, true, 10.0, false)).gear, gear::FIRST);
    // Requests are ignored with automatic shifting, and always cleared.
    let b = run(gear::FIRST, 1, gctx(4000.0, true, 10.0, false));
    assert_eq!(b.gear, gear::FIRST);
    assert_eq!(b.shift_request, 0);
    // Manual.
    assert_eq!(run(gear::SECOND, 1, gctx(4000.0, false, 10.0, false)).gear, gear::THIRD);
    assert_eq!(run(gear::THIRD, 1, gctx(4000.0, false, 10.0, false)).gear, gear::THIRD);
    // Down to any gear at any speed (OpenMetalCrush PR, och-dx), Park only when stopped.
    assert_eq!(run(gear::FIRST, -1, gctx(4000.0, false, 5.0, false)).gear, gear::NEUTRAL);
    assert_eq!(run(gear::REVERSE, -1, gctx(800.0, false, 5.0, false)).gear, gear::REVERSE);
    assert_eq!(run(gear::REVERSE, -1, gctx(800.0, false, 0.0, false)).gear, gear::PARK);
    assert_eq!(run(gear::FIRST, -1, gctx(4000.0, false, 0.0, false)).gear, gear::NEUTRAL);
    assert_eq!(run(gear::PARK, 1, gctx(800.0, false, 10.0, false)).gear, gear::REVERSE);
    assert_eq!(run(gear::PARK, 1, gctx(800.0, false, 0.0, true)).gear, gear::NEUTRAL);
    let b = run(gear::NEUTRAL, -1, gctx(800.0, false, 0.0, true));
    assert_eq!(b.gear, gear::PARK);
    assert_eq!(b.brake_front, 1.0);
    assert_eq!(b.brake_rear, 1.0);
}

fn keys(accelerate: bool, brake: bool, left: bool, right: bool) -> KeyInput {
    KeyInput { accelerate, brake, left, right, ..Default::default() }
}

fn cctx(dt: f64, auto_shift: bool, forward_speed: f64, drag_mode: bool, segments: f64) -> ControlContext {
    ControlContext { dt, auto_shift, forward_speed, drag_mode, segments, ..Default::default() }
}

#[test]
fn keyboard_pedals_ramp_at_half_their_stored_rates() {
    let ctx = cctx(0.1, true, 10.0, false, 0.0);
    let mut c = create_control_state(gear::FIRST);
    apply_keyboard(&mut c, &keys(true, false, false, false), &ctx);
    near(c.throttle, 3.5 * 0.1 * KEY_DT_SCALE, 1e-6);
    apply_keyboard(&mut c, &keys(false, false, false, false), &ctx);
    assert_eq!(c.throttle, 0.0);
    // Braking while rolling forward brakes and clears the throttle.
    c.throttle = 0.6;
    apply_keyboard(&mut c, &keys(false, true, false, false), &ctx);
    assert_eq!(c.throttle, 0.0);
    near(c.brake_front, 0.35 * KEY_DT_SCALE, 1e-6);
    // Stopped: the brake key selects Reverse and drives.
    let mut r = create_control_state(gear::FIRST);
    apply_keyboard(&mut r, &keys(false, true, false, false), &ControlContext { forward_speed: 0.0, ..ctx });
    assert_eq!(r.gear, gear::REVERSE);
    near(r.throttle, 0.35 * KEY_DT_SCALE, 1e-6);
    apply_keyboard(&mut r, &keys(true, false, false, false), &ControlContext { forward_speed: -3.0, ..ctx });
    assert_eq!(r.gear, gear::FIRST);
    // Manual shifting: the throttle falls when the key is released too (OpenMetalCrush PR, och-dx; the game holds it).
    let mut m = create_control_state(gear::FIRST);
    m.throttle = 0.5;
    apply_keyboard(&mut m, &keys(false, false, false, false), &ControlContext { auto_shift: false, ..ctx });
    assert!(m.throttle < 0.5);
    // In a drag race the brake only brakes until 4 segments are passed.
    let mut d = create_control_state(gear::FIRST);
    apply_keyboard(
        &mut d,
        &keys(false, true, false, false),
        &ControlContext { forward_speed: 0.0, drag_mode: true, segments: 2.0, ..ctx },
    );
    assert_eq!(d.gear, gear::FIRST);
}

#[test]
fn keyboard_steering_linear_in_the_stick_shaped_by_the_exponent_0_45_lock() {
    let ctx = cctx(0.1, true, 0.0, false, 0.0);
    let dtp = 0.1 * KEY_DT_SCALE;
    let mut c = create_control_state(gear::FIRST);
    apply_keyboard(&mut c, &keys(false, false, false, true), &ctx);
    near(c.steer_exponent, 1.25, 1e-6);
    near(c.steer, 0.45 * (dtp / 0.45).powf(1.25), 1e-6);
    near(c.rear_steer, -0.33 * c.steer, 1e-6);
    apply_keyboard(&mut c, &keys(false, false, false, true), &ControlContext { forward_speed: 50.0, ..ctx });
    near(c.steer_exponent, 1.25 * 1.1, 1e-6);
    near(c.steer, 0.45 * ((2.0 * dtp) / 0.45).powf(1.375), 1e-6);
    for _ in 0..40 {
        apply_keyboard(&mut c, &keys(false, false, false, true), &ctx);
    }
    near(c.steer, 0.45, 1e-6);
    apply_keyboard(&mut c, &keys(false, false, false, false), &ctx);
    near(c.steer, 0.45 * ((0.45 - 4.0 * dtp) / 0.45).powf(1.25), 1e-6);
    near(rear_steer(0.4, true), -0.33 * 0.4 * 1.25, 1e-6);
}

#[test]
fn a_new_truck_state() {
    let s = create_truck_state(&[100.0, 50.0, 200.0], 1.5, gear::FIRST, None);
    assert_eq!(s.pos, [100.0, 50.0, 200.0]);
    assert_eq!(s.euler[2], 1.5);
    assert_eq!(s.controls.gear, gear::FIRST);
    assert_eq!(s.rpm, 800.0);
    assert_eq!(s.clone().pos, s.pos);
}

fn joy(x: f64, y: f64, dead_zone: Option<f64>) -> JoystickInput {
    JoystickInput { x, y, dead_zone, ..Default::default() }
}

#[test]
fn joystick_dead_zone_1_11_gain_power_curve_and_rookie_scale_on_steering() {
    let ctx = cctx(1.0 / 60.0, true, 0.0, false, 0.0);
    let mut c = create_control_state(gear::FIRST);
    apply_joystick(&mut c, &joy(0.5, 0.0, None), &ctx);
    assert!((c.steer - 0.45 * (0.555f64).powf(3.0)).abs() < 1e-12);
    assert!((c.rear_steer - c.steer * -0.33).abs() < 1e-12);
    apply_joystick(&mut c, &joy(-0.95, 0.0, None), &ctx);
    assert_eq!(c.steer, -0.45);
    apply_joystick(&mut c, &joy(0.05, 0.0, Some(0.1)), &ctx);
    assert_eq!(c.steer, 0.0);
    apply_joystick(&mut c, &joy(0.55, 0.0, Some(0.1)), &ctx);
    assert!((c.steer - 0.45 * (0.5f64 * 1.11).powf(3.0)).abs() < 1e-12);
    apply_joystick(&mut c, &joy(0.5, 0.0, None), &ControlContext { difficulty: Some(0), ..ctx });
    assert!((c.steer - 0.45 * (0.375f64 * 1.11).powf(3.0)).abs() < 1e-12);
    apply_joystick(&mut c, &joy(0.5, 0.0, None), &ControlContext { forward_speed: 60.0, ..ctx });
    assert!((c.steer - 0.45 * (0.555f64).powf(3.3)).abs() < 1e-12);
}

#[test]
fn joystick_community_patch_3_steering_response_range_and_expo() {
    let ctx = cctx(1.0 / 60.0, true, 0.0, false, 0.0);
    let n = |a: f64, b: f64| assert!((a - b).abs() < 1e-12, "{a} vs {b}");
    n(joystick_steer(0.5, &ControlContext { steering_response: Some(2.0), ..ctx }), (0.555f64).powf(5.0));
    n(joystick_steer(0.5, &ControlContext { steer_range: Some(90.0), ..ctx }), (0.5 * (100.0 / 90.0f64)).powf(3.0));
    n(joystick_steer(0.5, &ControlContext { steer_range: Some(50.0), ..ctx }), 1.0);
    let expo = ControlContext {
        steer_curve_mode: Some(1),
        steer_range: Some(100.0),
        steer_expo: Some(100.0),
        steer_speed_sens: Some(35.0),
        ..ctx
    };
    n(joystick_steer(0.5, &expo), 0.125);
    n(joystick_steer(0.5, &ControlContext { steer_expo: Some(0.0), ..expo }), 0.5);
    n(joystick_steer(0.5, &ControlContext { steer_expo: Some(50.0), ..expo }), 0.5 * 0.125 + 0.5 * 0.5);
    n(joystick_steer(-0.5, &expo), 0.125);
    n(joystick_steer(1.0, &ControlContext { forward_speed: 88.0, ..expo }), 1.0 - 0.35 * 0.6);
    n(joystick_steer(1.0, &ControlContext { forward_speed: -176.0, steer_speed_sens: Some(100.0), ..expo }), 0.4);
    let mut c = create_control_state(gear::FIRST);
    apply_joystick(&mut c, &joy(-0.5, 0.0, None), &expo);
    n(c.steer, -0.45 * 0.125);
}

#[test]
fn joystick_pedals_throttle_forward_brake_back_reverse_when_stopped_first_again() {
    let ctx = cctx(1.0 / 60.0, true, 10.0, false, 0.0);
    let mut c = create_control_state(gear::FIRST);
    apply_joystick(&mut c, &joy(0.0, -0.7, None), &ctx);
    assert_eq!(c.throttle, 0.7);
    assert_eq!(c.brake_front, 0.0);
    apply_joystick(&mut c, &joy(0.0, 0.6, None), &ctx);
    assert_eq!((c.throttle, c.brake_front, c.brake_rear), (0.0, 0.6, 0.6));
    assert_eq!(c.gear, gear::FIRST);
    apply_joystick(&mut c, &joy(0.0, 0.6, None), &ControlContext { forward_speed: 0.0, ..ctx });
    assert_eq!((c.gear, c.throttle, c.brake_front), (gear::REVERSE, 0.6, 0.0));
    apply_joystick(&mut c, &joy(0.0, 0.2, None), &ControlContext { forward_speed: -5.0, ..ctx });
    assert_eq!((c.throttle, c.brake_front), (0.0, 0.2));
    apply_joystick(&mut c, &joy(0.0, -0.3, None), &ControlContext { forward_speed: -5.0, ..ctx });
    assert_eq!((c.gear, c.throttle), (gear::FIRST, 0.3));
    // In a drag race the gear stays until three segments are passed.
    let mut d = create_control_state(gear::FIRST);
    apply_joystick(&mut d, &joy(0.0, 0.8, None), &ControlContext { forward_speed: 0.0, drag_mode: true, ..ctx });
    assert_eq!((d.gear, d.brake_front), (gear::FIRST, 0.8));
}

#[test]
fn auto_override_takes_a_request_holds_the_gear_to_the_redline_then_shifts_on_its_own_again() {
    let mut b = ControlState { auto_override: true, ..gbox(gear::SECOND, -1) };
    let at = |rpm: f64| gctx(rpm, true, 30.0, false);
    step_gearbox(&mut b, &at(6000.0));
    assert_eq!(b.gear, gear::FIRST);
    assert!(b.shift_hold);
    step_gearbox(&mut b, &at(7500.0));
    assert_eq!(b.gear, gear::FIRST);
    step_gearbox(&mut b, &at(8500.0));
    assert_eq!(b.gear, gear::SECOND);
    assert!(!b.shift_hold);
    // Without auto_override a request in automatic is ignored, as the game's.
    let mut plain = gbox(gear::SECOND, -1);
    step_gearbox(&mut plain, &at(6000.0));
    assert_eq!(plain.gear, gear::SECOND);
}
