//! 4x4 Evolution's world files (`evo::sit`, `smf`, `lvl`, `tex`, `veg`, `vegetation`, `ai_line`, `script`, `lte`)
//! against the TypeScript library's fixtures (scripts/rust-fixtures/evo-world.mjs). Synthetic kinds are
//! "<handler>--<case>", game kinds "evo-<handler>". A TS error is matched by its message.
mod common;

use common::Fixture;
use openphotex::evo::ai_line::*;
use openphotex::evo::lte::*;
use openphotex::evo::lvl::*;
use openphotex::evo::script::*;
use openphotex::evo::sit::*;
use openphotex::evo::smf::*;
use openphotex::evo::tex::*;
use openphotex::evo::veg::*;
use openphotex::evo::vegetation::*;
use serde_json::{json, Value};

const GROUP: &str = "evo-world";

fn to_json<T: serde::Serialize>(v: T) -> Value {
    serde_json::to_value(v).unwrap()
}

/// Every fixture of `kind`: a TS result must match, a TS error must be a Rust error with the same message.
fn check_kind(kind: &str, run: &mut dyn FnMut(&Fixture) -> Result<Value, String>) -> usize {
    let list = common::load(GROUP, kind);
    for f in &list {
        match (run(f), f.error()) {
            (Ok(v), None) => common::assert_matches(&v, f.result().unwrap(), &f.name()),
            (Err(m), Some(_)) => assert_eq!(Some(m.as_str()), f.json["message"].as_str(), "{}: different error", f.name()),
            (Ok(_), Some(_)) => panic!("{}: TS threw {}, Rust decoded it", f.name(), f.json["message"]),
            (Err(m), None) => panic!("{}: Rust failed with {m}, TS decoded it", f.name()),
        }
    }
    list.len()
}

/// The synthetic kinds whose handler is `handler`, then the game kind.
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
        n += check_kind(k, &mut run);
    }
    let n = n + game.map_or(0, |g| check_kind(g, &mut run));
    eprintln!("{handler}: {n} fixtures");
    n
}

fn bytes(f: &Fixture) -> &[u8] {
    f.bytes.as_deref().unwrap_or(&[])
}
fn name(f: &Fixture) -> String {
    f.options()["name"].as_str().unwrap_or("").to_string()
}

#[test]
fn evo_sit() {
    check("sit", Some("evo-sit"), |f| {
        let b = bytes(f);
        let is = is_evo_sit(b);
        let sit = if is { Some(parse_evo_sit(b, &name(f))?) } else { None };
        Ok(json!({ "isEvo": is, "sit": to_json(sit) }))
    });
    check("track-type", None, |f| {
        Ok(to_json(f.options()["input"].as_array().unwrap().iter().map(|t| evo_track_type_name(t.as_f64().unwrap())).collect::<Vec<_>>()))
    });
}

#[test]
fn evo_smf() {
    check("smf", Some("evo-smf"), |f| {
        let b = bytes(f);
        let model = parse_smf(b, &name(f))?;
        let textures: Vec<_> = model.groups.iter().map(|g| smf_texture_reference(Some(g.material.texture_name.as_str()))).collect();
        Ok(json!({ "isSmf": is_smf_model(b), "model": to_json(&model), "textures": textures }))
    });
    check("smf-texture", None, |f| {
        Ok(to_json(f.options()["input"].as_array().unwrap().iter().map(|v| smf_texture_reference(v.as_str())).collect::<Vec<_>>()))
    });
}

#[test]
fn evo_lvl_wat_tex() {
    check("lvl", Some("evo-lvl"), |f| parse_evo_lvl(bytes(f), &name(f)).map(to_json));
    check("wat", Some("evo-wat"), |f| Ok(to_json(parse_evo_wat(bytes(f), &name(f)))));
    check("tex", Some("evo-tex"), |f| parse_evo_tex(bytes(f), &name(f)).map(to_json));
}

#[test]
fn evo_veg() {
    check("veg", Some("evo-veg"), |f| {
        let veg = parse_evo_veg(bytes(f), &name(f));
        let first = &veg.trees[..veg.trees.len().min(50)];
        let yaw: Vec<f64> = first.iter().map(|t| evo_tree_yaw(t.value)).collect();
        let slot: Vec<usize> = first.iter().map(|t| evo_tree_slot(t.index)).collect();
        Ok(json!({ "veg": to_json(&veg), "yaw": yaw, "slot": slot }))
    });
}

#[test]
fn evo_rtd_sdw() {
    check("rtd", Some("evo-rtd"), |f| {
        let rtd = parse_evo_rtd(bytes(f));
        let probes: Vec<[f64; 2]> = (0..64).map(|k| [(k as f64 * 977.3) % 9000.0 - 300.0, (k as f64 * 613.7) % 8500.0]).collect();
        let shade = rtd.as_ref().map(|r| probes.iter().map(|p| evo_shade_at(r, p[0], p[1])).collect::<Vec<_>>());
        Ok(json!({ "rtd": to_json(&rtd), "shade": shade, "probes": probes }))
    });
    check("sdw", Some("evo-sdw"), |f| Ok(to_json(parse_evo_sdw(bytes(f)))));
}

struct Field {
    unblocked: bool,
}
impl EvoTreeField for Field {
    fn height_at(&self, x: f64, z: f64) -> f64 {
        (x * 0.01 + z * 0.02) % 300.0
    }
    fn veg_class_at(&self, x: f64, z: f64) -> f64 {
        ((x / 32.0).floor() + (z / 32.0).floor()) % 4.0
    }
    fn blocked(&self, x: f64, _z: f64) -> bool {
        !self.unblocked && x > 4000.0 && x < 4200.0
    }
}

#[test]
fn evo_grass_rand_trees() {
    check("rand", None, |f| {
        let mut r = EvoRand::new(f.options()["input"].as_u64().unwrap() as u32);
        Ok(to_json((0..20).map(|_| r.next_value()).collect::<Vec<_>>()))
    });
    check("grass", None, |f| {
        let input = &f.options()["input"];
        let sizes: Vec<GrassSize> = input["sizes"]
            .as_array()
            .unwrap()
            .iter()
            .map(|s| GrassSize { min: s["min"].as_f64().unwrap(), max: s["max"].as_f64().unwrap() })
            .collect();
        Ok(to_json(evo_grass_pattern(&sizes, input["seed"].as_u64().unwrap() as u32)))
    });
    check("grass-count", None, |_| {
        Ok(to_json((0..6).flat_map(|c| [evo_grass_count(c, false), evo_grass_count(c, true)]).collect::<Vec<_>>()))
    });
    check("grass-index", None, |_| {
        Ok(to_json([(0, 0, 0), (5, 9, 17), (31, 7, 7), (3, -1, -9)].iter().map(|&(t, x, z)| evo_grass_index(t, x, z)).collect::<Vec<_>>()))
    });
    check("trees", None, |f| {
        let input = &f.options()["input"];
        let v = &input["values"];
        let m = &v["minDistanceSquared"];
        let values = EvoTreeFieldValues {
            water_level_ft: v["waterLevelFt"].as_f64(),
            max_trees: v["maxTrees"].as_f64().unwrap(),
            tree_line: v["treeLine"].as_f64().unwrap(),
            min_distance_squared: EvoMinDistanceSquared {
                sparse: m["sparse"].as_f64().unwrap(),
                medium: m["medium"].as_f64().unwrap(),
                dense: m["dense"].as_f64().unwrap(),
            },
            bias_y: v["biasY"].as_array().unwrap().iter().map(|b| b.as_f64().unwrap()).collect(),
        };
        let field = Field { unblocked: input["unblocked"].as_bool().unwrap_or(false) };
        Ok(to_json(evo_generate_trees(&field, &values, input["seed"].as_u64().unwrap() as u32)))
    });
}

struct Run {
    start: Vec<f64>,
    end: Vec<f64>,
}
impl CourseRun for Run {
    fn run_start(&self) -> &[f64] {
        &self.start
    }
    fn run_end(&self) -> &[f64] {
        &self.end
    }
}

fn floats(v: &Value) -> Vec<f64> {
    v.as_array().unwrap().iter().map(|x| x.as_f64().unwrap()).collect()
}

#[test]
fn evo_ai_lines() {
    check("aiLine", Some("evo-ai-line"), |f| Ok(to_json(parse_evo_ai_line(bytes(f)))));
    check("ai-name", None, |f| {
        Ok(to_json(
            f.options()["input"]
                .as_array()
                .unwrap()
                .iter()
                .map(|c| match_evo_ai_line_name(c[0].as_str().unwrap(), c[1].as_str().unwrap()).map(|(cl, sk)| json!({ "truckClass": cl, "line": sk })))
                .collect::<Vec<_>>(),
        ))
    });
    check("lap-runs", None, |f| {
        let input = &f.options()["input"];
        let runs: Vec<Run> =
            input["runs"].as_array().unwrap().iter().map(|r| Run { start: floats(&r["start"]), end: floats(&r["end"]) }).collect();
        let points: Vec<Vec<[f64; 3]>> = input["lines"]
            .as_array()
            .unwrap()
            .iter()
            .map(|l| l["points"].as_array().unwrap().iter().map(|p| { let p = floats(p); [p[0], p[1], p[2]] }).collect())
            .collect();
        let lines: Vec<&[[f64; 3]]> = points.iter().map(|p| p.as_slice()).collect();
        Ok(json!([lap_runs(&runs, &lines).len(), lap_runs(&runs, &[]).len(), lap_runs(&runs[..2], &lines).len()]))
    });
}

#[test]
fn evo_scripts() {
    check("script", Some("evo-script"), |f| Ok(to_json(parse_evo_script(bytes(f), &name(f)))));
}

#[test]
fn evo_lite() {
    check("lte", Some("evo-lte"), |f| {
        let b = bytes(f);
        let is = is_evo_lite(b);
        let n = if name(f).is_empty() { "short.lte".to_string() } else { name(f) };
        let lite = if is { Some(parse_evo_lte(b, &n)?) } else { None };
        Ok(json!({ "isLite": is, "lite": to_json(lite) }))
    });
    check("lzw", None, |f| decode_evo_lzw(bytes(f)).map(to_json));
}
