//! Not a TS port: the inputs a session's init payload carries deserialize straight into this crate's types
//! (OpenMetalCrush's recorded fixtures, `fixtures/sim/*/init.json`; skipped cleanly when they are absent). Set
//! OPENMETALCRUSH_FIXTURES to their folder; by default `~/dev/OpenMetalCrush/fixtures/sim`.

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

use openphotex_sim::mtm2::*;
use serde::Deserialize;
use serde_json::Value;
use std::path::PathBuf;

fn fixtures() -> PathBuf {
    std::env::var_os("OPENMETALCRUSH_FIXTURES").map(PathBuf::from).unwrap_or_else(|| {
        PathBuf::from(std::env::var_os("HOME").unwrap_or_default()).join("dev/OpenMetalCrush/fixtures/sim")
    })
}

fn parse<T: for<'de> Deserialize<'de>>(v: &Value, what: &str) -> T {
    serde_json::from_value(v.clone()).unwrap_or_else(|e| panic!("{what}: {e}"))
}

#[test]
fn init_payload_inputs_deserialize() {
    let Ok(dirs) = std::fs::read_dir(fixtures()) else {
        eprintln!("no OpenMetalCrush fixtures: skipped");
        return;
    };
    let mut checked = 0;
    let mut list: Vec<PathBuf> = dirs.flatten().map(|d| d.path().join("init.json")).filter(|p| p.exists()).collect();
    list.sort();
    for path in list {
        let init: Value = serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap();
        let name = path.display().to_string();
        let boxes: Vec<LevelBoxSource> = parse(&init["boxes"], &name);
        let bounds: Vec<Option<ModelBounds>> =
            init["boxes"].as_array().unwrap().iter().map(|b| parse(&b["bounds"], &name)).collect();
        for (b, bd) in boxes.iter().zip(&bounds) {
            assert!(create_level_box(b, bd.as_ref()).is_some(), "{name}: a box without a position");
        }
        let course: Vec<SitStraightInput> = parse(&init["course"], &name);
        let built = build_course(&course, &|_, _| 0.0, &CourseBuildOptions::default());
        assert_eq!(built.len(), course.len() * 2);
        let ramps: Vec<RampSource> = parse(&init["ramps"], &name);
        for (r, v) in ramps.iter().zip(init["ramps"].as_array().unwrap()) {
            let bd: Option<ModelBounds> = parse(&v["bounds"], &name);
            assert!(create_ramp(r, bd.as_ref()).is_some());
        }
        let crush: Vec<TopCrushSource> = parse(&init["topCrush"], &name);
        for (c, v) in crush.iter().zip(init["topCrush"].as_array().unwrap()) {
            let (b1, b2): (Option<ModelBounds>, Option<ModelBounds>) = (parse(&v["bodyBounds"], &name), parse(&v["cabBounds"], &name));
            let car = create_top_crush(c, b1.as_ref(), b2.as_ref(), 8192.0);
            assert!(car.radius.is_finite());
        }
        let gates: Vec<Mtm2Checkpoint> = parse(&init["checkpointGates"], &name);
        let race_cps: Vec<Mtm2Checkpoint> = parse(&init["race"]["checkpoints"], &name);
        assert_eq!(race_checkpoints(&race_cps).len(), race_cps.len());
        assert!(gates.iter().all(|g| g.detector.radius > 0.0));
        for t in init["trucks"].as_array().unwrap() {
            let spec: TruckSpecInput = parse(&t["truck"], &name);
            let p = create_truck_params(&spec.geometry(), &Mtm2TruckSetup::default());
            assert_eq!(p.scrape_points.len(), 12, "{name}");
        }
        checked += 1;
    }
    eprintln!("{checked} init payloads checked");
}
