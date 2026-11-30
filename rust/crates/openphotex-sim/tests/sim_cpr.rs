//! Port of test/sim-cpr.test.ts: CART Precision Racing's setups and car model (OpenMTM2 docs/CPR_PHYSICS.md 14.1,
//! 16.2).

use openphotex::cpr::garage::{cpr_default_setup, parse_cpr_garage_text, write_cpr_garage, CprPitStop, CprSetup};
use openphotex_sim::cpr::*;
use openphotex_sim::mtm2::*;

type T3 = [f64; 3];

#[track_caller]
fn near(a: f64, b: f64, eps: f64, what: &str) {
    assert!((a - b).abs() <= eps, "{what} {a} != {b}");
}

#[test]
fn a_gar_setup_reads_and_writes_back_labels_corner_rows_pit_stops_and_mirrors() {
    let mut setup = cpr_default_setup();
    setup.spring_rate = [16800.0, 16800.0, 9600.0, 9600.0];
    setup.wing_angle = [23.0, 12.0];
    setup.pit_stops = vec![CprPitStop { lap_min: 26.0, lap_max: 29.0, fuel: 35.0, stop_type: 0.0 }];
    let text = write_cpr_garage(&setup);
    assert!(text.starts_with("tireCompound\r\n0,0,0,0\r\ntirePressure\r\n26.000000,26.000000,22.000000,22.000000\r\n"));
    assert!(text.contains("wingType\r\n3,3\r\nwingAngle\r\n23.000000,12.000000\r\n"));
    assert!(text.contains("pitStopCount\r\n1\r\npitLapMin,pitLapMax,pitFuelAmount,pitStopType\r\n26,29,35.000000,0\r\n"));
    assert_eq!(parse_cpr_garage_text(&text), Some(setup));
    assert_eq!(parse_cpr_garage_text("nothing here\n"), None);
    let partial = parse_cpr_garage_text("fuelAmount\n12.5\n").unwrap();
    assert_eq!(partial.fuel_amount, 12.5);
    assert_eq!(partial.gear_ratio, cpr_default_setup().gear_ratio, "what a file lacks stays stock");
}

#[test]
fn the_stock_car_and_setup_the_constructors_figures() {
    let d = cpr_default_setup();
    assert_eq!(d.gear_ratio, [19.0, 12.4, 9.3, 7.6, 6.4, 5.5]);
    near(d.spring_rate[0], 14723.37, 0.01, "");
    near(d.spring_rate[2], 20870.38, 0.01, "");
    assert_eq!(d.wing_angle, [12.0, 15.0]);
    let spec = cpr_spec(&anchors(), &scrape(), None);
    near(spec.weight_lb, 1911.25, 1e-9, "1,675 lb and 35 gallons");
    assert_eq!(spec.inertia, [200.0, 400.0, 400.0]);
}

#[test]
fn the_tables_mu_by_load_the_force_curve_dampers_and_the_draft() {
    near(cpr_mu(0.0, true), 2.3 * 1.1875, 1e-9, "");
    near(cpr_mu(1200.0, true), 1.3 * 1.1875, 1e-9, "");
    near(cpr_mu(5000.0, true), 1.22 * 1.1875, 1e-9, "held at the last entry");
    near(cpr_mu(1900.0, false), 1.4 * 1.1875, 1e-9, "");
    near(cpr_force_factor(0.0), 0.0, 1e-12, "");
    near(cpr_force_factor(0.25), 0.245, 1e-9, "");
    near(cpr_force_factor(2.75), 1.0, 1e-9, "");
    near(cpr_force_factor(6.0), 0.941, 1e-9, "");
    assert!(cpr_force_factor(100.0) >= 0.82);
    // The slow line rules at speed, the fast slope near zero.
    near(
        cpr_damper_force(1.0, 3.0, 3.0),
        (60.0f64 + 13.33 * 3.0 + 175.0).min(700.0 + 0.5 * ((60.0 + 13.33 * 3.0 + 30.0) * 2.39981 - 700.0)),
        1e-6,
        "",
    );
    near(cpr_draft(0.0, 0.0), 0.4, 1e-12, "right behind: 40% less drag");
    near(cpr_draft(1.0, 0.0), 1.0, 1e-12, "");
    near(cpr_draft(0.0, 1.0), 1.0, 1e-12, "");
    assert_eq!(cpr_surface_grip(6), 0.6, "grass");
    assert_eq!(cpr_compound_grip(4.0, true), 0.9, "the rain tire in the rain");
}

fn anchors() -> [T3; 4] {
    [[2.87, -0.33, 5.0], [-2.87, -0.33, 5.0], [2.64, -0.33, -5.0], [-2.64, -0.33, -5.0]]
}

fn scrape() -> Vec<T3> {
    let mut out = Vec::new();
    for z in [8.0, -8.0] {
        for x in [-3.17, 3.17] {
            for y in [0.0, 2.3, 4.3] {
                out.push([x, y, z]);
            }
        }
    }
    out
}

struct Car {
    state: CprTruckState,
    params: CprTruckParams,
    ground: TerrainGround,
}

fn flat_car(setup: CprSetup, aids: Option<CprAidsInput>) -> Car {
    let terrain = create_terrain_256(vec![50; 65536], None).unwrap();
    let ground = create_terrain_ground(terrain, None, 0, None, &MTM2_RULES);
    let params = create_cpr_params(
        &cpr_spec(&anchors(), &scrape(), Some(setup)),
        &TireSizeInput { radius_ft: Some(1.15), width_ft: Some(1.2) },
        &CprCarSetup { aids, ..Default::default() },
    );
    let state = create_cpr_truck_state(&[2000.0, 101.5, 2000.0], 0.0, gear::FIRST, &params);
    Car { state, params, ground }
}

impl Car {
    fn step(&mut self) {
        let dt = 1.0 / 60.0;
        let ctx = StepContext::new(&self.ground, true, difficulty::INTERMEDIATE, false);
        step_cpr_truck(&mut self.state, &self.params, &ctx, dt);
        post_step_cpr_truck(&mut self.state.base, &self.params.base, &self.ground, dt);
    }
    fn steps(&mut self, n: usize) {
        for _ in 0..n {
            self.step();
        }
    }
}

fn aids(abs: Option<bool>, traction_control: Option<bool>, grip_scale: Option<f64>) -> Option<CprAidsInput> {
    Some(CprAidsInput { abs, traction_control, grip_scale, offroad_grip: None })
}

#[test]
fn a_car_on_level_ground_settles_on_its_springs_then_accelerates_through_the_gears_to_racing_speeds() {
    let mut car = flat_car(cpr_default_setup(), None);
    car.steps(180);
    assert!(car.state.bvel[1].abs() < 0.5, "settled: {} ft/s up", car.state.bvel[1]);
    car.state.controls.throttle = 1.0;
    let mut t = 0.0;
    let mut at100: Option<f64> = None;
    while t < 20.0 {
        car.state.controls.throttle = 1.0;
        car.step();
        if at100.is_none() && car.state.bvel[2] * 0.681818 >= 100.0 {
            at100 = Some(t);
        }
        assert!(car.state.pos.iter().all(|v| v.is_finite()));
        t += 1.0 / 60.0;
    }
    let mph = car.state.bvel[2] * 0.681818;
    assert!(at100.is_some_and(|t| t < 8.0), "0 to 100 mph in {at100:?} s");
    assert!(mph > 150.0 && mph < 240.0, "{mph:.0} mph after 20 s");
    assert!(car.state.controls.gear >= gear::FIRST + 4, "in gear {}", car.state.controls.gear - gear::FIRST + 1);
    assert!(car.state.cpr.downforce > 1500.0, "{:.0} lb of downforce", car.state.cpr.downforce);
}

#[test]
fn more_wing_is_more_downforce_and_more_drag() {
    let low = cpr_aero(&CprSetup { wing_angle: [4.0, 6.0], ..cpr_default_setup() });
    let high = cpr_aero(&CprSetup { wing_angle: [20.0, 25.0], ..cpr_default_setup() });
    assert!(high.cl > low.cl && high.cd > low.cd);
}

#[test]
fn a_car_steered_at_speed_turns_and_stays_on_its_wheels() {
    let mut car = flat_car(cpr_default_setup(), None);
    car.steps(120);
    car.state.bvel[2] = 120.0;
    for _ in 0..180 {
        car.state.controls.throttle = 0.6;
        car.state.controls.steer = 0.06;
        car.step();
    }
    let heading = car.state.euler[2];
    assert!(heading.abs() > 0.3, "turned {heading:.2} rad");
    assert!(car.state.matrix[4] > 0.9, "upright");
    assert!(car.state.bvel[2] > 60.0, "{:.0} ft/s", car.state.bvel[2]);
}

#[test]
fn a_car_in_gear_with_the_throttle_shut_stays_where_it_stands() {
    let mut car = flat_car(cpr_default_setup(), None);
    car.steps(600);
    assert!(car.state.bvel[0].hypot(car.state.bvel[2]) < 0.1, "rolling at {} ft/s", car.state.bvel[2]);
    let front = car.state.tires[0].compression * car.params.cpr.wheel_rate[0];
    let rear = car.state.tires[2].compression * car.params.cpr.wheel_rate[2];
    let share = front / (front + rear);
    assert!(share > 0.4 && share < 0.5, "front share {share}");
}

#[test]
fn the_aids_abs_holds_a_braked_wheel_to_20_percent_slip_the_skill_grip_scales_mu_computer_cars_brake_with_abs() {
    let brake_from = |a: Option<CprAidsInput>| {
        let mut car = flat_car(cpr_default_setup(), a);
        car.steps(120);
        car.state.bvel[2] = 150.0;
        let mut worst: f64 = 0.0;
        for _ in 0..60 {
            car.state.controls.throttle = 0.0;
            car.state.controls.brake_front = 1.0;
            car.state.controls.brake_rear = 1.0;
            car.step();
            if car.state.bvel[2] > 20.0 {
                worst = car.state.cpr.slip_ratio.iter().fold(worst, |w, &v| w.min(v));
            }
        }
        worst
    };
    let locked = brake_from(aids(Some(false), None, None));
    let held = brake_from(aids(Some(true), None, None));
    assert!(held >= -CPR_ABS_SLIP - 1e-9, "ABS slip {held}");
    assert!(locked < held, "without ABS {locked}, with {held}");
    let cpu = create_cpr_params(
        &cpr_spec(&anchors(), &scrape(), None),
        &TireSizeInput::default(),
        &CprCarSetup { cpu: Some(true), ..Default::default() },
    );
    assert!(cpu.cpr.aids.abs);
    let mut car = flat_car(cpr_default_setup(), aids(None, None, Some(0.8)));
    car.steps(120);
    let mut rookie = flat_car(cpr_default_setup(), None);
    rookie.steps(120);
    near(car.state.tires[0].mu / rookie.state.tires[0].mu, 0.8, 1e-3, "x0.8 above Rookie");
}

#[test]
fn traction_control_a_full_throttle_launch_keeps_the_rear_slip_near_15_percent() {
    let launch = |tc: bool| {
        let mut car = flat_car(cpr_default_setup(), aids(None, Some(tc), None));
        car.steps(120);
        let mut worst: f64 = 0.0;
        for _ in 0..120 {
            car.state.controls.throttle = 1.0;
            car.step();
            worst = worst.max(car.state.cpr.slip_ratio[2]).max(car.state.cpr.slip_ratio[3]);
        }
        worst
    };
    let (off, on) = (launch(false), launch(true));
    assert!(on <= off, "with TC {on}, without {off}");
    assert!(on < CPR_TC_SLIP + 0.12, "with TC {on}");
}

/// Not in the TS test: the session's init payload reads into the inputs; what a setup lacks stays stock.
#[test]
fn the_inputs_read_from_a_session_payload() {
    let input: CprSetupInput = serde_json::from_value(serde_json::json!({
        "wingAngle": [20, 25], "fuelAmount": 10, "pitStops": [{ "lapMin": 3, "lapMax": 5, "fuel": 20, "type": 1 }],
    }))
    .unwrap();
    let setup = input.into_setup();
    assert_eq!(setup.wing_angle, [20.0, 25.0]);
    assert_eq!(setup.fuel_amount, 10.0);
    assert_eq!(setup.pit_stops, vec![CprPitStop { lap_min: 3.0, lap_max: 5.0, fuel: 20.0, stop_type: 1.0 }]);
    assert_eq!(setup.gear_ratio, cpr_default_setup().gear_ratio);
    let car: CprCarSetup =
        serde_json::from_value(serde_json::json!({ "cpu": true, "aids": { "tractionControl": true } })).unwrap();
    let p = create_cpr_params(&cpr_spec(&anchors(), &scrape(), Some(setup)), &TireSizeInput::default(), &car);
    assert!(p.cpr.aids.abs && p.cpr.aids.traction_control);
    assert_eq!(p.cpr.aids.grip_scale, 1.0);
    assert_eq!(p.tire_radius_ft, 1.1);
}
