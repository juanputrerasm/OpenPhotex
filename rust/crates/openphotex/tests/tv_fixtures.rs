//! `tv` level files (lvl, def, nav, hb_nav, coords) against the TypeScript library's fixtures
//! (scripts/rust-fixtures/tv.mjs). Synthetic kinds are "<handler>--<case>", game kinds "tvlvl", "tvdef", "tvnav".
mod common;

use common::Fixture;
use openphotex::tv::coords::*;
use openphotex::tv::def::*;
use openphotex::tv::hb_nav::*;
use openphotex::tv::lvl::*;
use openphotex::tv::nav::*;
use serde_json::{json, Value};

const GROUP: &str = "tv";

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
    let mut n = 0;
    for k in &kinds {
        n += common::check_all(GROUP, k, &mut run);
    }
    match game {
        Some(g) => n + common::check_all(GROUP, g, &mut run),
        None => n,
    }
}

fn bytes(f: &Fixture) -> &[u8] {
    f.bytes.as_deref().unwrap_or(&[])
}

/// A number written as a string by the plugin (so NaN and the infinities survive JSON).
fn num(v: &Value) -> f64 {
    match v {
        Value::Number(n) => n.as_f64().unwrap(),
        Value::String(s) => match s.as_str() {
            "NaN" => f64::NAN,
            "Infinity" => f64::INFINITY,
            "-Infinity" => f64::NEG_INFINITY,
            _ => s.parse().unwrap(),
        },
        _ => f64::NAN,
    }
}

// ---- coords

#[test]
fn coords() {
    let cases = |f: &Fixture| -> Vec<[f64; 4]> {
        f.options()["cases"]
            .as_array()
            .unwrap()
            .iter()
            .map(|c| {
                let c = c.as_array().unwrap();
                [num(&c[0]), num(&c[1]), num(&c[2]), num(&c[3])]
            })
            .collect()
    };
    let n = check("coords", None, |f| {
        let kind = f.json["kind"].as_str().unwrap();
        Ok(match kind {
            "coords--scales" => {
                let cases = cases(f);
                let origins = ["HB", "TV/F3", "hb", ""];
                let ys = [0.0, -1.0, 32768.0, 8388608.0, -65536.0, 98304.5, f64::NAN];
                json!({
                    "unitsPerCell": TV_UNITS_PER_CELL,
                    "unitsPerStep": TV_UNITS_PER_HEIGHT_STEP,
                    "tv": cases.iter().map(|c| tv_placement_to_editor(c[0], c[1], c[2], c[3])).collect::<Vec<_>>(),
                    "hb": cases.iter().map(|c| hb_placement_to_editor(c[0], c[1], c[2], c[3])).collect::<Vec<_>>(),
                    "any": cases.iter().enumerate()
                        .map(|(i, c)| placement_to_editor(c[0], c[1], c[2], c[3], origins[i % 4]))
                        .collect::<Vec<_>>(),
                    "altitude": ys.iter().map(|&y| tv_height_to_altitude(y)).collect::<Vec<_>>(),
                })
            }
            "coords--triples" => {
                let lines = f.options()["lines"].as_array().unwrap();
                json!(lines.iter().map(|l| parse_int_triple(l.as_str())).collect::<Vec<_>>())
            }
            "coords--angle" => json!(TR_ANGLE_TO_RAD),
            other => panic!("unknown kind {other}"),
        })
    });
    assert_eq!(n, 3);
}

// ---- lvl

fn lvl_run(b: &[u8], entry: Option<&str>) -> Value {
    let lvl = parse_tv_lvl(b).unwrap();
    let names = [
        &lvl.briefing_name,
        &lvl.raw_or_tnl_name,
        &lvl.clr_name,
        &lvl.act_name,
        &lvl.tex_name,
        &lvl.pup_name,
        &lvl.ani_name,
        &lvl.tdf_name,
        &lvl.sky_name,
        &lvl.sky_act_name,
        &lvl.def_name,
        &lvl.nav_name,
        &lvl.lte_name,
    ];
    let nulls: Vec<bool> = names.iter().map(|n| is_null_asset_name(n.as_deref())).collect();
    json!({ "lvl": lvl, "nulls": nulls, "fallback": entry.map(tv_lvl_fallback_name) })
}

#[test]
fn lvl() {
    let n = check("lvl", Some("tvlvl"), |f| {
        let kind = f.json["kind"].as_str().unwrap();
        Ok(match kind {
            "lvl--nulls" => {
                let names = f.options()["names"].as_array().unwrap();
                json!(names.iter().map(|n| is_null_asset_name(n.as_str())).collect::<Vec<_>>())
            }
            "lvl--fallback" => {
                let entries = f.options()["entries"].as_array().unwrap();
                json!(entries.iter().map(|e| tv_lvl_fallback_name(e.as_str().unwrap())).collect::<Vec<_>>())
            }
            "lvl--detect" => {
                let lists = f.options()["lines"].as_array().unwrap();
                json!(lists
                    .iter()
                    .map(|l| {
                        let lines: Vec<&str> = l.as_array().unwrap().iter().map(|s| s.as_str().unwrap()).collect();
                        detect_tv_lvl_origin(&lines).as_str()
                    })
                    .collect::<Vec<_>>())
            }
            "tvlvl" => {
                let entry = f.json["entry"].as_str().or(f.json["file"].as_str());
                lvl_run(bytes(f), entry)
            }
            _ => lvl_run(bytes(f), None),
        })
    });
    assert!(n > 20, "{n}");
}

// ---- def

fn def_run(b: &[u8], scales: &[(f64, &str)]) -> Value {
    let Some(def) = parse_def(b) else { return json!({ "def": null, "editor": null }) };
    let editor: Vec<Value> = scales
        .iter()
        .map(|&(grid, origin)| {
            let at: Vec<Option<[f64; 3]>> = def
                .placements
                .iter()
                .map(|pl| {
                    // definitions[pl.defIndex]: only a whole, in-range index names one.
                    let i = pl.def_index;
                    let d = (i >= 0.0 && i.fract() == 0.0).then(|| def.definitions.get(i as usize)).flatten();
                    d.map(|d| def_placement_to_editor(pl, d, grid, origin))
                })
                .collect();
            json!({ "grid": grid, "origin": origin, "at": at })
        })
        .collect();
    json!({ "def": def, "editor": editor })
}

#[test]
fn def() {
    let synthetic = [(256.0, "TV/F3"), (128.0, "HB"), (0.0, "TV/F3"), (0.0, "HB"), (100.0, "tv"), (3.5, "HB")];
    let n = check("def", Some("tvdef"), |f| {
        Ok(if f.json["kind"] == "tvdef" {
            def_run(bytes(f), &synthetic[..2])
        } else {
            def_run(bytes(f), &synthetic)
        })
    });
    assert!(n > 20, "{n}");
}

// ---- nav and hb_nav

fn nav_run(b: &[u8]) -> Value {
    let tv = parse_nav_points(b, 256.0);
    let start = find_start_point(&tv).map(|p| p.index);
    json!({
        "tv": tv,
        "tv0": parse_nav_points(b, 0.0),
        "tv100": parse_nav_points(b, 100.0),
        "hb": parse_hb_nav_points(b, 128.0),
        "hb0": parse_hb_nav_points(b, 0.0),
        "start": start,
    })
}

/// A TS `Record<number, string>` as JSON: an object keyed by the index.
fn record(names: &[&str]) -> Value {
    Value::Object(names.iter().enumerate().map(|(i, n)| (i.to_string(), json!(n))).collect())
}

#[test]
fn nav() {
    let n = check("nav", Some("tvnav"), |f| {
        Ok(match f.json["kind"].as_str().unwrap() {
            "nav--names" => json!({ "tv": record(&NAV_TYPE_NAMES), "hb": record(&HBNAV_TYPE_NAMES) }),
            _ => nav_run(bytes(f)),
        })
    });
    assert!(n > 20, "{n}");
}

#[test]
fn type_names_and_constants() {
    assert_eq!(nav_type_name(NAV_START_POINT), Some("Start point"));
    assert_eq!(nav_type_name(-0.0), Some("Target list"));
    assert_eq!(nav_type_name(7.0), None);
    assert_eq!(nav_type_name(1.5), None);
    assert_eq!(hb_nav_type_name(HBNAV_PURSUE), Some("Pursue"));
    assert_eq!(hb_nav_type_name(15.0), None);
    assert_eq!(TV_UNITS_PER_CELL, (1u32 << 20) as f64);
    assert_eq!(TV_UNITS_PER_HEIGHT_STEP, (1u32 << 15) as f64);
    assert_eq!(TvLvlOrigin::Hb.as_str(), "HB");
    assert_eq!(TvLvlOrigin::TvF3.as_str(), "TV/F3");
}
