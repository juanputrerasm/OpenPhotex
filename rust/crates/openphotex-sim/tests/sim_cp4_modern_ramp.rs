//! Port of `test/sim-cp4-modern-ramp.test.ts`: Community Patch 4 beta 0.55's modern ramps. The jumps' figures are the
//! TypeScript's own, so the two ports give one flight.

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::cp4::modern_ramp::*;
use openphotex_sim::mtm2::*;

struct Left {
    pitch: f64,
    rate: f64,
    up: f64,
}

/// A truck sent up a 64 ft long, 16 ft high ramp at 60 ft/s over flat ground: how it leaves, and whether it was held.
fn jump(modern_ramp: Option<T3>) -> (Option<Left>, bool) {
    let mut ground = flat_ground(50);
    let params = params_with(&scrape_points());
    let ramp = create_ramp(&RampSource { position_ft: Some([1000.0, 100.0, 1100.0]), size_ft: Some([64.0, 40.0, 16.0]), modern_ramp, ..Default::default() }, None).unwrap();
    ground.ramps.push(ramp.clone());
    let ramps = [ramp];
    let mut s = create_truck_state(&[1000.0, 106.0, 1000.0], 0.0, gear::FIRST, Some(&params));
    let (mut m, dt) = (ModernRampState::default(), 1.0 / 60.0);
    let ctx = StepContext::new(&ground, true, difficulty::INTERMEDIATE, false);
    let step = |s: &mut Mtm2TruckState, m: &mut ModernRampState| {
        step_truck(s, &params, &ctx, dt);
        post_step_truck(s, &params, &ground, dt);
        step_modern_ramps(m, s, &params, &ramps, |x, z| ground.height(x, z), dt, 8192.0);
    };
    for _ in 0..120 {
        step(&mut s, &mut m);
    }
    s.bvel[2] = 60.0;
    let (mut left, mut held) = (None, false);
    for _ in 0..400 {
        let was = m.held.is_some();
        step(&mut s, &mut m);
        held |= m.held.is_some();
        if was && m.held.is_none() && s.tires.iter().all(|t| !(t.compression > 0.0)) {
            left = Some(Left { pitch: -s.euler[0], rate: -s.rates[1], up: body_to_world(&s.matrix, &s.bvel)[1] });
            break;
        }
    }
    (left, held)
}

#[test]
fn a_ramp_with_no_m_block_never_holds_the_truck() {
    let (left, held) = jump(None);
    assert!(left.is_none() && !held);
}

#[test]
fn the_flights_are_the_typescripts() {
    for (values, pitch, rate, up) in FLIGHTS {
        let (left, held) = jump(Some(values));
        let left = left.expect("it lets go in the air");
        assert!(held);
        near(left.pitch, pitch, 1e-9);
        near(left.rate, rate, 1e-9);
        near(left.up, up, 1e-9);
    }
}

#[test]
fn the_launchs_arithmetic() {
    assert_eq!(modern_ramp_launch(&[100.0; 3], 5.0, 5.0, -8.0, 8.0, 10.0), None);
    assert_eq!(modern_ramp_launch(&[150.0, 100.0, 100.0], 5.0, 5.0, -8.0, 8.0, 0.0), None);
    assert_eq!(modern_ramp_launch(&[150.0, 100.0, 100.0], 5.0, 5.0, -8.0, 8.0, 10.0), Some((7.5, -5.0 / 16.0)));
    assert_eq!(modern_ramp_launch(&[100.0, 150.0, 100.0], 5.0, 5.0, -8.0, 8.0, 10.0), Some((10.0, 0.0)));
}

/// Front, centre and rear; the nose, its rate and the speed upward as the ramp lets go.
const FLIGHTS: [(T3, f64, f64, f64); 4] = [
    ([100.0, 100.0, 100.0], 0.2444239544972267, 0.011171467649154021, 7.674123757480417),
    ([130.0, 100.0, 100.0], 0.2444239544972267, 0.4456261816983487, 8.939737471661036),
    ([100.0, 150.0, 100.0], 0.2444239544972267, 0.011171467649154021, 14.46794918940173),
    ([90.0, 120.0, 140.0], 0.2444239544972267, -0.7129197224328371, 13.717358085484959),
];
