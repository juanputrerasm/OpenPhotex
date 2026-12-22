//! `evo::parts`, `evo::trk`, `truck::manifest` and `cpr::garage` against the TypeScript library's fixtures
//! (scripts/rust-fixtures/evo.mjs). Synthetic kinds are "<handler>--<case>", game kinds the handler's name.
mod common;

use common::Fixture;
use openphotex::cpr::garage::*;
use openphotex::evo::parts::{parse_evo_parts, parse_evo_parts_text};
use openphotex::evo::trk::{is_evo_trk, parse_evo_trk};
use openphotex::truck::common::{truck_manifest_lines, truck_manifest_text_lines};
use openphotex::truck::manifest::*;
use serde_json::{json, Value};

const GROUP: &str = "evo";

/// Every synthetic kind of this group whose handler is `handler`, then the game kind `game`.
fn check(handler: &str, game: Option<&str>, mut run: impl FnMut(&Fixture) -> Result<Value, String>) -> usize {
    let mut list = Vec::new();
    common::walk(&common::fixtures().join("synthetic").join(GROUP), &mut list);
    let mut kinds: Vec<String> = list
        .iter()
        .filter_map(|p| p.file_stem()?.to_str().map(String::from))
        .filter(|k| k.split("--").next() == Some(handler))
        .collect();
    kinds.sort();
    kinds.dedup();
    assert!(!kinds.is_empty(), "no synthetic {handler} fixtures: run scripts/rust-fixtures.mjs");
    let mut n = 0;
    for k in &kinds {
        n += common::check_all(GROUP, k, &mut run);
    }
    n + game.map_or(0, |g| common::check_all(GROUP, g, &mut run))
}

fn bytes(f: &Fixture) -> &[u8] {
    f.bytes.as_deref().unwrap_or(&[])
}
fn text(f: &Fixture) -> Option<&str> {
    f.options()["text"].as_str()
}
fn to_json<T: serde::Serialize>(v: T) -> Value {
    serde_json::to_value(v).unwrap()
}
fn nums<const N: usize>(v: &Value) -> [f64; N] {
    std::array::from_fn(|i| v[i].as_f64().unwrap_or(0.0))
}

#[test]
fn evo_parts() {
    let n = check("parts", Some("evo-parts"), |f| {
        Ok(to_json(match text(f) {
            Some(t) => parse_evo_parts_text(t),
            None => parse_evo_parts(bytes(f)),
        }))
    });
    assert!(n >= 6);
}

#[test]
fn evo_trk() {
    let n = check("trk", Some("evo-trk"), |f| {
        let name = f.options()["name"].as_str().unwrap();
        let is_evo = is_evo_trk(bytes(f));
        // A plain TS Error: the fixture records its name.
        parse_evo_trk(bytes(f), name).map(|trk| json!({ "isEvo": is_evo, "trk": trk })).map_err(|_| "Error".into())
    });
    assert!(n >= 9);
}

#[test]
fn truck_manifests() {
    let n = check("manifest", Some("truck-manifest"), |f| {
        let name = f.options()["name"].as_str();
        let (lines, manifest) = match text(f) {
            Some(t) => (truck_manifest_text_lines(t), parse_truck_manifest_text(t, Some("TEXT.TRK"))),
            None => (truck_manifest_lines(bytes(f)), parse_truck_manifest(bytes(f), name)),
        };
        // A plain TS Error: the fixture records its name.
        let manifest = manifest.map_err(|_| "Error".to_string())?;
        Ok(json!({ "detected": detect_truck_manifest(&lines), "manifest": manifest }))
    });
    assert!(n >= 9);
}

fn garage_run(setup: Option<CprSetup>) -> Value {
    let written = setup.as_ref().map(write_cpr_garage);
    let reparsed = written.as_deref().and_then(parse_cpr_garage_text);
    json!({ "setup": setup, "written": written, "reparsed": reparsed })
}

#[test]
fn cpr_garage() {
    let n = check("garage", Some("cpr-garage"), |f| {
        Ok(garage_run(match text(f) {
            Some(t) => parse_cpr_garage_text(t),
            None => parse_cpr_garage(bytes(f)),
        }))
    });
    assert!(n >= 4);
}

#[test]
fn cpr_garage_write() {
    let n = check("garage-write", None, |f| {
        let s = &f.options()["setup"];
        let setup = CprSetup {
            tire_compound: nums(&s["tireCompound"]),
            tire_pressure: nums(&s["tirePressure"]),
            tire_stagger: nums(&s["tireStagger"]),
            brake_proportioning: s["brakeProportioning"].as_f64().unwrap(),
            spring_rate: nums(&s["springRate"]),
            damping_fast_bump: nums(&s["dampingFastBump"]),
            damping_slow_bump: nums(&s["dampingSlowBump"]),
            damping_fast_rebound: nums(&s["dampingFastRebound"]),
            damping_slow_rebound: nums(&s["dampingSlowRebound"]),
            camber: nums(&s["camber"]),
            installation_ratio: nums(&s["installationRatio"]),
            third_spring_rate: nums(&s["thirdSpringRate"]),
            third_spring_free_play: nums(&s["thirdSpringFreePlay"]),
            anti_roll_bar: nums(&s["antiRollBar"]),
            steering_lock: s["steeringLock"].as_f64().unwrap(),
            toe_in: nums(&s["toeIn"]),
            wing_type: nums(&s["wingType"]),
            wing_angle: nums(&s["wingAngle"]),
            gurney_flap_size: nums(&s["gurneyFlapSize"]),
            static_ride_height: nums(&s["staticRideHeight"]),
            fuel_amount: s["fuelAmount"].as_f64().unwrap(),
            ballast_position: s["ballastPosition"].as_f64().unwrap(),
            gear_ratio: nums(&s["gearRatio"]),
            final_drive_ratio: s["finalDriveRatio"].as_f64().unwrap(),
            differential_type: s["differentialType"].as_f64().unwrap(),
            pit_stops: s["pitStops"]
                .as_array()
                .unwrap()
                .iter()
                .map(|p| CprPitStop {
                    lap_min: p["lapMin"].as_f64().unwrap(),
                    lap_max: p["lapMax"].as_f64().unwrap(),
                    fuel: p["fuel"].as_f64().unwrap(),
                    stop_type: p["type"].as_f64().unwrap(),
                })
                .collect(),
            mirror_angles: nums(&s["mirrorAngles"]),
        };
        if f.json["kind"] == "garage-write--stock" {
            assert_eq!(setup, cpr_default_setup());
        }
        Ok(Value::String(write_cpr_garage(&setup)))
    });
    assert_eq!(n, 2);
}
