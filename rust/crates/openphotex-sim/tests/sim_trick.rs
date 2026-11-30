//! Port of test/sim-trick.test.ts: the optional trick handling shared by the vehicle models (mtm2/truck/trick.rs): none
//! set is each game's handling.

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

use openphotex_sim::mtm2::*;

#[test]
fn trick_handling_neutral_without_rules_scaled_with_them() {
    assert_eq!(trick_damping(None, true), [1.0, 1.0]);
    let r = TrickRules { air_rotation_damping: Some(0.25), ground_yaw_damping: Some(0.5), ..Default::default() };
    assert_eq!(trick_damping(Some(&r), true), [0.25, 0.25]);
    assert_eq!(trick_damping(Some(&r), false), [1.0, 0.5]);
    assert_eq!(trick_pitch_moment(None, true, 1.0, 0.0, 0.0, 5000.0), 0.0);
    let pitch = TrickRules { air_pitch_control: Some(5.0), ..Default::default() };
    assert_eq!(trick_pitch_moment(Some(&pitch), false, 1.0, 0.0, 0.0, 5000.0), 0.0);
    assert_eq!(trick_pitch_moment(Some(&pitch), true, 1.0, 0.0, 0.0, 5000.0), -25000.0, "throttle: nose up");
    assert_eq!(trick_pitch_moment(Some(&pitch), true, 0.0, 1.0, 1.0, 5000.0), 25000.0, "brakes: nose down");
}

/// The TS test reads each vehicle model's step source: MTM2's, 4x4 Evolution's and CPR's, all ported.
#[test]
fn trick_handling_every_vehicle_model_step_takes_it() {
    let base = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("src");
    for f in ["mtm2/truck/dynamics.rs", "evo/step.rs", "cpr/step.rs"] {
        let src = std::fs::read_to_string(base.join(f)).unwrap_or_else(|e| panic!("{f}: {e}"));
        assert!(src.contains("trick_damping(") && src.contains("trick_pitch_moment("), "{f}");
    }
}
