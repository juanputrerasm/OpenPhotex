//! `cp4::falls`, `cp4::fall_sheet` and `cp4::fall_droplets` against the TypeScript library's fixtures
//! (scripts/rust-fixtures/falls.mjs). Synthetic kinds are "<handler>--<case>"; "build" cases walk the named grounds
//! and waters below (the plugin's GROUNDS and WATERS), "grid" cases a height grid and lake map from their .bin.
#[path = "../../openphotex/tests/common/mod.rs"]
mod common;

use common::Fixture;
use openphotex::mtm::heights::{
    decode_mtm2_heights, decode_mtm2_v6_heights, mtm2_v6_heights_h128, Mtm2TerrainMode, Mtm2V6HeightOptions, Mtm2V6Mode,
};
use openphotex::mtm::sit::parse_mtm_lvl;
use openphotex::mtm::wfl::{WflFall, WflPoint};
use openphotex::mtm::wtr::parse_wtr;
use openphotex_sim::cp4::fall_droplets::*;
use openphotex_sim::cp4::fall_sheet::{fall_count_back, fall_ribbon_width, fall_slab_thickness, SlabInput};
use openphotex_sim::cp4::falls::*;
use serde_json::{json, Value};

const GROUP: &str = "falls";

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

fn to_json<T: serde::Serialize>(v: T) -> Value {
    serde_json::to_value(v).unwrap()
}
fn num(v: &Value) -> f64 {
    v.as_f64().unwrap_or(f64::NAN)
}
fn opt_num(v: &Value) -> Option<f64> {
    v.as_f64()
}
fn cells(v: &Value) -> Option<usize> {
    v.as_u64().map(|c| c as usize)
}

/// A WflFall from its JSON (a parseWfl record, or the TS test's `rec`).
fn wfl_fall(v: &Value) -> WflFall {
    let s = |k: &str| v[k].as_str().unwrap_or("").to_string();
    WflFall {
        id: num(&v["id"]) as u8,
        source: num(&v["source"]) as u8,
        flags: num(&v["flags"]) as u16,
        freeze: v["freeze"].as_bool().unwrap_or(false),
        splash: v["splash"].as_bool().unwrap_or(false),
        sound: v["sound"].as_bool().unwrap_or(false),
        speed: num(&v["speed"]) as u16,
        speed_ft_per_sec: num(&v["speedFtPerSec"]),
        height: num(&v["height"]) as i64,
        height_ft: num(&v["heightFt"]),
        points: v["points"].as_array().unwrap().iter().map(|p| WflPoint { x: num(&p["x"]) as u32, z: num(&p["z"]) as u32 }).collect(),
        opacity: num(&v["opacity"]) as u8,
        mist: num(&v["mist"]) as u8,
        volume: num(&v["volume"]) as u8,
        mist_depth: num(&v["mistDepth"]) as u8,
        mist_height: num(&v["mistHeight"]) as u8,
        rough_from: v["roughFrom"].as_f64().unwrap_or(0.0) as u8,
        sound_name: s("soundName"),
        texture_name: s("textureName"),
    }
}

fn falls_of(v: &Value) -> Vec<WflFall> {
    v.as_array().unwrap().iter().map(wfl_fall).collect()
}

fn height_range(v: &Value) -> Option<FallHeightRange> {
    if v.is_null() {
        return None;
    }
    let alt = (!v["alt"].is_null()).then(|| FallHeightWindow { min: num(&v["alt"]["min"]), max: num(&v["alt"]["max"]) });
    Some(FallHeightRange { min: num(&v["min"]), max: num(&v["max"]), alt })
}

fn lakes_of(v: &Value) -> Vec<FallLake> {
    v.as_array().map_or(Vec::new(), |a| a.iter().map(|k| FallLake { id: num(&k["id"]), height: num(&k["height"]) }).collect())
}

// ---- The plugin's scenes

fn ground_of(name: &str) -> Box<dyn Fn(f64, f64) -> f64> {
    match name {
        "shelf" => Box::new(|_x, z| if z >= 1000.0 { 100.0 } else { 20.0 }),
        "slope" => Box::new(|_x, z| {
            if z >= 2000.0 {
                100.0
            } else if z >= 1960.0 {
                100.0 - (2000.0 - z)
            } else {
                60.0
            }
        }),
        "flat" => Box::new(|_x, _z| 0.0),
        "cliff" => Box::new(|_x, z| if z >= 4000.0 { 175.0 } else { 0.0 }),
        "channel" => Box::new(|x: f64, z| {
            if z >= 1000.0 {
                100.0
            } else if (x - 1020.0).abs() < 1.0 {
                100.0 - (1000.0 - z) * 0.6
            } else {
                99.7
            }
        }),
        "ridge" => Box::new(|x: f64, z| {
            if z >= 1000.0 {
                100.0
            } else {
                100.0 - (1000.0 - z) * 0.6 + (12.0 - (x - 1020.0).abs()).max(0.0) * 3.0
            }
        }),
        "terraces" => Box::new(|_x, z: f64| if z >= 1000.0 { 100.0 } else { 100.0 - 10.0 * ((1000.0 - z) / 15.0).floor() }),
        "funnel" => Box::new(|x: f64, z| if z >= 1000.0 { 100.0 } else { 100.0 - (1000.0 - z) * 0.5 + (x - 1020.0).abs() * 0.4 }),
        _ => panic!("unknown ground {name}"),
    }
}

fn water_of(name: &str, h: f64) -> Box<dyn Fn(f64, f64, u8) -> Option<f64>> {
    match name {
        "dry" => Box::new(|_, _, _| None),
        "const" => Box::new(move |_, _, _| Some(h)),
        "twoPools" => Box::new(|x, _, _| (x < 1012.0 || x > 1028.0).then_some(50.0)),
        "stripes" => Box::new(|x: f64, _, _| ((x / 6.0).floor() % 2.0 == 0.0).then_some(50.0)),
        "below" => Box::new(move |_, z, _| (z < 990.0).then_some(h)),
        _ => panic!("unknown water {name}"),
    }
}

/// The plugin's `report`: the meshes, fall 0's debug columns, mists, sounds and a droplet run.
/// Fall 0's debug columns at a spacing.
type Debug<'a> = &'a dyn Fn(&WflFall, f64) -> Option<Vec<FallDebugColumn>>;

fn report(meshes: &FallMeshes, falls: &[WflFall], o: &Value, debug: Option<Debug>) -> Value {
    let mut out = json!({ "meshes": meshes });
    if let Some(debug) = debug {
        if o["debug"] != json!(false) {
            if let Some(f) = meshes.falls.first() {
                out["debug"] = to_json(debug(&falls[f.index], f.spacing));
            }
        }
    }
    let m = &o["mists"];
    out["mists"] = to_json(fall_mists(&meshes.falls, cells(&m["sitFogVolumes"]), opt_num(&m["waterfallMistPct"])));
    out["recordMists"] = meshes
        .falls
        .iter()
        .map(|f| match f.streams.len() {
            0 => Value::Null,
            n => to_json(fall_mist(f, Some((&falls[f.index]).into()), Some(50.0), Some(n - 1))),
        })
        .collect();
    out["sounds"] = meshes
        .falls
        .iter()
        .map(|f| json!([fall_sound(f, None, false), fall_sound(f, Some((&falls[f.index]).into()), true)]))
        .collect();
    if let Some(steps) = o["droplets"].as_array() {
        if meshes.falls.first().is_some_and(|f| !f.streams.is_empty()) {
            let mut drop_falls = meshes.falls.clone();
            if let Some(flags) = o["dropletFlags"].as_u64() {
                for f in &mut drop_falls {
                    f.flags = flags as u16;
                }
            }
            let s0 = meshes.falls[0].streams[0];
            let mut state = create_fall_droplets(&drop_falls);
            let runs: Vec<Value> = steps
                .iter()
                .map(|s| {
                    let step = FallDropletStep {
                        dt: num(&s["dt"]),
                        player: [s0.x + num(&s["player"][0]), s0.z + num(&s["player"][1])],
                        enabled: s["enabled"].as_bool().unwrap(),
                        weather: s["weather"].as_u64().map(|w| w as u32),
                        droplets_pct: opt_num(&s["dropletsPct"]),
                    };
                    let bursts = step_fall_droplets(&mut state, &drop_falls, &step);
                    json!({ "bursts": bursts, "budget": state.budget })
                })
                .collect();
            out["droplets"] = Value::Array(runs);
            out["dropletState"] = to_json(&state);
        }
    }
    out
}

fn options<'a>(o: &Value, lakes: FallLakes<'a>, ground: FallGround<'a>, water: FallWater<'a>) -> FallBuildOptions<'a> {
    FallBuildOptions {
        lakes,
        ground,
        water,
        height_range: height_range(&o["heightRange"]),
        wf_depth_scale: opt_num(&o["wfDepthScale"]),
        waterfall_bulk: opt_num(&o["waterfallBulk"]),
    }
}

// ---- Tests

#[test]
fn read_fall_files() {
    let n = check("read", None, |f| {
        let file = read_fall_file(f.bytes.as_deref().unwrap(), cells(&f.options()["cells"]));
        let check = check_fall_records(&file.falls, cells(&f.options()["cells"]), None);
        Ok(json!({ "file": file, "check": check }))
    });
    assert!(n >= 28);
}

#[test]
fn record_checks() {
    let n = check("records", None, |f| {
        let o = f.options();
        Ok(to_json(check_fall_records(&falls_of(&o["falls"]), cells(&o["cells"]), height_range(&o["heightRange"]))))
    });
    assert_eq!(n, 5);
}

#[test]
fn validation() {
    let n = check("validate", None, |f| {
        let o = f.options();
        if f.json["kind"] == "validate--v6" {
            let fall = wfl_fall(&o["fall"]);
            let lakes = lakes_of(&o["lakes"]);
            let mut map = vec![0u8; 512 * 512];
            for tx in 0..512 {
                map[4 * 512 + tx] = 3;
            }
            let at = |map: &[u8], cells: Option<usize>| validate_fall(&fall, &FallLakes { lakes: &lakes, tile_map: Some(map), cells });
            return Ok(json!([at(&map, Some(512)), at(&map, None), at(&map[..100], Some(512))]));
        }
        let mut map = vec![0u8; 65536];
        for e in o["ctx"]["tileMap"].as_array().unwrap() {
            map[num(&e[0]) as usize] = num(&e[1]) as u8;
        }
        let lakes = lakes_of(&o["ctx"]["lakes"]);
        let full = FallLakes { lakes: &lakes, tile_map: Some(&map), cells: None };
        let empty = FallLakes::default();
        Ok(o["cases"]
            .as_array()
            .unwrap()
            .iter()
            .map(|c| to_json(validate_fall(&wfl_fall(&c["fall"]), if c["ctx"] == json!(true) { &full } else { &empty })))
            .collect())
    });
    assert_eq!(n, 2);
}

#[test]
fn builds() {
    let n = check("build", None, |f| {
        let o = f.options();
        let falls = falls_of(&o["falls"]);
        let ground = ground_of(o["scene"]["ground"].as_str().unwrap());
        let water = water_of(o["scene"]["water"].as_str().unwrap(), o["scene"]["h"].as_f64().unwrap_or(0.0));
        let lakes = lakes_of(&o["lakes"]["lakes"]);
        let table = FallLakes { lakes: &lakes, tile_map: None, cells: cells(&o["lakes"]["cells"]) };
        let meshes = build_fall_meshes(&falls, &options(o, table, &*ground, &*water));
        let debug = |fall: &WflFall, sp: f64| fall_debug_columns(fall, sp, &*ground, &*water, table.cells);
        let with_debug = o["debug"] == json!(true);
        Ok(report(&meshes, &falls, o, if with_debug { Some(&debug) } else { None }))
    });
    assert!(n >= 20);
}

#[test]
fn grid_builds() {
    let n = check("grid", None, |f| {
        let o = f.options();
        let bytes = f.bytes.as_deref().unwrap();
        let layout = &o["layout"];
        let count = num(&layout["count"]) as usize;
        let (u16s, i32s): (Vec<u16>, Vec<i32>) = if layout["type"] == "i32" {
            (Vec::new(), bytes[..4 * count].chunks_exact(4).map(|c| i32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect())
        } else {
            (bytes[..2 * count].chunks_exact(2).map(|c| u16::from_le_bytes([c[0], c[1]])).collect(), Vec::new())
        };
        let samples = if layout["type"] == "i32" { FallSamples::I32(&i32s) } else { FallSamples::U16(&u16s) };
        let map_at = num(&layout["mapOffset"]) as usize;
        let map = &bytes[map_at..map_at + num(&layout["mapCount"]) as usize];
        let mode = match o["mode"].as_str().unwrap() {
            "classic8" => Mtm2TerrainMode::Classic8,
            "classic16" => Mtm2TerrainMode::Classic16,
            "spline" => Mtm2TerrainMode::Spline,
            _ => Mtm2TerrainMode::Fine,
        };
        let fine = o["fine"] == json!(true);
        let heights = FallHeights { mode, coarse: (!fine).then_some(samples), fine: fine.then_some(samples) };
        let n_cells = cells(&o["cells"]);
        let lakes = lakes_of(&o["lakeTable"]);
        let table = FallLakes { lakes: &lakes, tile_map: Some(map), cells: n_cells };
        let ground = fall_ground(&heights, n_cells, o["h128"] == json!(true))?;
        let water = fall_water(Some(&table), opt_num(&o["lvlWaterFt"]));
        let at: Vec<Value> = o["probes"]
            .as_array()
            .unwrap()
            .iter()
            .map(|p| json!([ground(num(&p[0]), num(&p[1])), water(num(&p[0]), num(&p[1]), num(&p[2]) as u8)]))
            .collect();
        let falls = falls_of(&o["falls"]);
        let meshes = build_fall_meshes(&falls, &options(o, table, &ground, &water));
        let debug = |fall: &WflFall, sp: f64| fall_debug_columns(fall, sp, &ground, &water, n_cells);
        let mut opts = o.clone();
        if opts["debug"].is_null() {
            opts["debug"] = json!(o["name"] == "classic");
        }
        let mut out = report(&meshes, &falls, &opts, Some(&debug));
        out["at"] = Value::Array(at);
        Ok(out)
    });
    assert_eq!(n, 5);
}

#[test]
fn ground_and_water() {
    let n = check("ground", None, |f| {
        let o = f.options();
        match f.json["kind"].as_str().unwrap() {
            "ground--bad" => {
                let coarse = vec![0u16; 65536];
                let h = FallHeights { mode: Mtm2TerrainMode::Classic16, coarse: Some(FallSamples::U16(&coarse)), fine: None };
                fall_ground(&h, cells(&o["cells"]), false).map(|_| Value::Null)
            }
            "ground--no-fine" => {
                let coarse = vec![0u16; 65536];
                let h = FallHeights { mode: Mtm2TerrainMode::Spline, coarse: Some(FallSamples::U16(&coarse)), fine: None };
                fall_ground(&h, None, false).map(|_| Value::Null)
            }
            _ => {
                let (mut coarse, mut c16, mut fine) = (vec![0u16; 65536], vec![0u16; 65536], vec![0u16; 1024 * 1024]);
                coarse[num(&o["corners"][0][0]) as usize] = num(&o["corners"][0][1]) as u16;
                c16[num(&o["corners"][1][0]) as usize] = num(&o["corners"][1][1]) as u16;
                for e in o["fine"].as_array().unwrap() {
                    fine[num(&e[0]) as usize] = num(&e[1]) as u16;
                }
                let zero = vec![0u16; 65536];
                let mk = |mode, c: &[u16], f: Option<&[u16]>| {
                    let h = FallHeights { mode, coarse: Some(FallSamples::U16(c)), fine: f.map(FallSamples::U16) };
                    fall_ground(&h, None, false).unwrap()
                };
                let g = mk(Mtm2TerrainMode::Classic8, &coarse, None);
                let g16 = mk(Mtm2TerrainMode::Classic16, &c16, None);
                let gf = mk(Mtm2TerrainMode::Fine, &zero, Some(&fine));
                let xs: [(f64, f64); 15] = [
                    (0.0, 0.0), (32.0, 0.0), (16.0, 0.0), (3.0, 0.0), (1.01, 0.0), (-16.0, 0.0), (8192.0 - 16.0, 0.0),
                    (16.0 + 8192.0, 0.0), (16.0, 8.0), (8.0, 16.0), (40.0, 0.0), (8.0, 0.0), (4.0, 0.0), (60.0, 30.0), (-1e-9, 5.0),
                ];
                let half: Vec<i32> = fine.iter().map(|&v| (v >> 1) as i32).collect();
                Ok(json!({
                    "g": xs.map(|(x, z)| g(x, z)), "g16": xs.map(|(x, z)| g16(x, z)), "gf": xs.map(|(x, z)| gf(x, z)),
                    "direct": fall_terrain_height(&half, 1024, 4.0, 0.0, 4.0),
                    "h128": fall_terrain_height(&[0, 256, 0, 0], 2, 1.0, 1.0, 2.0),
                }))
            }
        }
    });
    assert_eq!(n, 3);
    let n = check("water", None, |_| {
        let mut map = vec![0u8; 65536];
        map[3 * 256 + 2] = 1;
        map[3 * 256 + 3] = 7;
        let lakes = [
            FallLake { id: 1.0, height: 300.0 },
            FallLake { id: 0.0, height: 5.0 },
            FallLake { id: 256.0, height: 5.0 },
            FallLake { id: 2.5, height: 9.0 },
        ];
        let wtr = FallLakes { lakes: &lakes, tile_map: Some(&map), cells: None };
        let w = fall_water(Some(&wtr), Some(20.0));
        let pts = [(70.0, 100.0, 0), (70.0, 100.0, 1), (10.0, 10.0, 1), (110.0, 100.0, 0), (70.0 - 8192.0, 100.0 + 8192.0, 0), (10.0, 10.0, 0)];
        let one = [FallLake { id: 1.0, height: 3.0 }];
        Ok(json!({
            "w": pts.map(|(x, z, s)| w(x, z, s)),
            "low": fall_water(Some(&wtr), Some(1.0 / 512.0))(10.0, 10.0, 0),
            "edge": fall_water(Some(&wtr), Some(1.0 / 256.0))(10.0, 10.0, 0),
            "none": fall_water(None, None)(70.0, 100.0, 0),
            "noMap": fall_water(Some(&FallLakes { lakes: &one, tile_map: None, cells: None }), Some(7.0))(70.0, 100.0, 1),
            "short": fall_water(Some(&FallLakes { lakes: &one, tile_map: Some(&map[..50]), cells: None }), Some(7.0))(70.0, 100.0, 0),
        }))
    });
    assert_eq!(n, 1);
}

#[test]
fn small_functions() {
    let n = check("misc", None, |_| {
        let base = SlabInput { v0: 6.0, v_e: 6.0, air: 1.0, drop: 50.0, s: 10.0, l_end: 100.0, a: 5.0, b: 5.0, columns: 21.0, ..Default::default() };
        let slabs = [
            base,
            SlabInput { air: 0.0, v_e: 3.0, ..base },
            SlabInput { air: 0.0, v_e: 60.0, ..base },
            SlabInput { air: 0.5, ..base },
            SlabInput { v0: 16.0, v_e: 16.0, drop: 200.0, ..base },
            SlabInput { a: 1.0, b: 3.0, ..base },
            SlabInput { a: 0.0, b: 6.0, ..base },
            SlabInput { s: 0.5, ..base },
            SlabInput { s: 99.0, ..base },
            SlabInput { columns: 2.0, ..base },
            SlabInput { air: 0.0, k: Some(2.0), ..base },
            SlabInput { ds: Some(2.0), ..base },
            SlabInput { air: 0.0, v_e: 60.0, bulk: Some(3.0), ..base },
            SlabInput { bulk: Some(3.0), ..base },
            SlabInput { v_e: 0.0, ..base },
            SlabInput { v_e: 0.0, v0: 0.0, ..base },
            SlabInput { a: 0.0, b: 0.0, ..base },
            SlabInput { ds: Some(-1.0), bulk: Some(0.0), ..base },
            SlabInput { air: 2.0, drop: -5.0, ..base },
        ];
        let cb = |rows: &[usize], air: &[(usize, usize)]| {
            let flags: Vec<Vec<u8>> = rows
                .iter()
                .enumerate()
                .map(|(c, &n)| {
                    let mut a = vec![0u8; n];
                    for &(cc, r) in air {
                        if cc == c {
                            a[r] = 1;
                        }
                    }
                    a
                })
                .collect();
            fall_count_back(rows, &flags)
        };
        let mut looks = Vec::new();
        for water_realism in [false, true] {
            for enhanced_water in [false, true] {
                for weather in [0, 5] {
                    for flags in [0, 1] {
                        for gpu in [0, 1, 4, 5] {
                            looks.push(fall_look(&FallLookInput { water_realism, enhanced_water, weather, flags, gpu }));
                        }
                    }
                }
            }
        }
        let range = |major: u16, step: Option<f64>, base: Option<f64>, si3: bool| fall_height_range(major, step, base, si3);
        let r1 = range(1, Some(64.0), Some(10.0), true);
        let r2 = range(2, Some(1.0), Some(-300.0), false);
        Ok(json!({
            "slabs": slabs.iter().map(fall_slab_thickness).collect::<Vec<_>>(),
            "countBack": [cb(&[3, 3, 3], &[]), cb(&[3, 3, 3], &[(1, 1)]), cb(&[3, 3], &[(1, 1)]), cb(&[2, 4, 2], &[(1, 3)]), cb(&[5, 2, 4, 1], &[(0, 4), (2, 3), (3, 0)])],
            "ribbons": ([(1.0, 2.0), (10.0, 2.0), (2.0, 8.0), (0.5, 3.0), (0.0, 2.0)].map(|(w, s)| fall_ribbon_width(w, s))),
            "ranges": [range(1, None, None, false), range(1, None, None, true), range(2, None, None, false), r2, range(0, Some(64.0), Some(10.0), true)],
            "fits": ([0.0, 1.0, 4096.0, 4097.0, 9000.0, 21.0, -599.0].map(|h| [fall_height_fits(h, &r1), fall_height_fits(h, &r2)])),
            "looks": looks,
            "ripple": ([0.0, 0.24, 0.25, 1.0, 3.4, 3.5, 100.0, -0.1, -3.6].map(fall_ripple_frame)),
            "textures": (["", "WATER", "WATER.RAW", "A.B.C", "falls"].map(fall_texture_name)),
            "gains": [
                fall_sound_gain(1.0, 1.0, 0.0, None), fall_sound_gain(1.0, 1.0, 250.0, None), fall_sound_gain(0.5, 2.0, 999.0, None),
                fall_sound_gain(1.0, 1.0, 1000.0, None), fall_sound_gain(1.0, 1.0, -4.0, None), fall_sound_gain(2.0, 1.5, 10.0, Some(100.0)),
            ],
            "slots": ([(0, 0), (63, 0), (63, 1), (10, 54), (64, 0)].map(|(a, b)| fall_mist_slot_free(a, b))),
            "hashes": ([0u32, 1, 0x9e3779b1, 0xffffffff, 123456789].map(|h| [fall_droplet_hash(h), fall_spray_hash(h)])),
        }))
    });
    assert_eq!(n, 1);
}

/// A companion entry of a game fixture's archive.
fn companion(f: &Fixture, name: &str) -> Option<Vec<u8>> {
    let data = std::fs::read(common::games_base().join(f.json["pod"].as_str()?)).ok()?;
    let archive = openphotex::pod::parse_pod(&data).ok()?;
    let e = archive.entries.iter().find(|e| e.name.eq_ignore_ascii_case(name))?;
    Some(openphotex::pod::read_pod_entry(&data, e.offset, e.length).ok()?.to_vec())
}

#[test]
fn game_tracks() {
    common::check_all(GROUP, "falls-track", |f| {
        let o = f.options();
        let n_cells = cells(&o["cells"]).unwrap();
        let file = read_fall_file(f.bytes.as_deref().unwrap(), Some(n_cells));
        let grid = o["terrainGrid"].as_str();
        let heights_bytes = companion(f, o["heights"].as_str().unwrap()).unwrap();
        let (mode, coarse, fine, h128): (Mtm2TerrainMode, Vec<i32>, Option<Vec<i32>>, bool);
        let (u16_coarse, u16_fine);
        if !o["v6"].is_null() {
            let h = decode_mtm2_v6_heights(
                &heights_bytes,
                &Mtm2V6HeightOptions {
                    name: o["heights"].as_str().unwrap().to_string(),
                    cells: n_cells as f64,
                    step: opt_num(&o["v6"]["step"]),
                    base: opt_num(&o["v6"]["base"]),
                    terrain_grid: grid.map(String::from),
                },
            )?;
            coarse = mtm2_v6_heights_h128(&h.coarse, h.step, h.base)?;
            fine = h.fine.as_ref().map(|s| mtm2_v6_heights_h128(s, h.step, h.base)).transpose()?;
            mode = match (h.fine.is_some(), h.mode) {
                (false, _) => Mtm2TerrainMode::Classic16,
                (true, Mtm2V6Mode::Fine) => Mtm2TerrainMode::Fine,
                (true, _) => Mtm2TerrainMode::Spline,
            };
            h128 = true;
            (u16_coarse, u16_fine) = (Vec::new(), None);
        } else {
            let h = decode_mtm2_heights(&heights_bytes, grid)?;
            mode = h.mode;
            (coarse, fine, h128) = (Vec::new(), None, false);
            (u16_coarse, u16_fine) = (h.coarse, h.fine);
        }
        let heights = if h128 {
            FallHeights { mode, coarse: Some(FallSamples::I32(&coarse)), fine: fine.as_deref().map(FallSamples::I32) }
        } else {
            FallHeights { mode, coarse: Some(FallSamples::U16(&u16_coarse)), fine: u16_fine.as_deref().map(FallSamples::U16) }
        };
        let wtr = companion(f, o["wtr"].as_str().unwrap()).map(|b| parse_wtr(&b, Some(n_cells as u32))).transpose()?;
        let lvl = companion(f, o["lvl"].as_str().unwrap()).and_then(|b| parse_mtm_lvl(&b));
        let lakes: Vec<FallLake> = wtr
            .as_ref()
            .map_or(Vec::new(), |w| w.lakes.iter().map(|k| FallLake { id: k.id as f64, height: k.height as f64 }).collect());
        let table = FallLakes { lakes: &lakes, tile_map: wtr.as_ref().and_then(|w| w.tile_map.as_deref()), cells: Some(n_cells) };
        let lvl_water_ft = lvl.and_then(|l| l.water_height).map(|h| h * 0.5);
        let ground = fall_ground(&heights, Some(n_cells), h128)?;
        let water = fall_water(Some(&table), lvl_water_ft);
        let range = if o["v6"].is_null() {
            fall_height_range(file.major, None, None, false)
        } else {
            fall_height_range(file.major, opt_num(&o["v6"]["step"]), opt_num(&o["v6"]["base"]), true)
        };
        let opts = FallBuildOptions { lakes: table, ground: &ground, water: &water, height_range: Some(range), wf_depth_scale: None, waterfall_bulk: None };
        let meshes = build_fall_meshes(&file.falls, &opts);
        let debug = |fall: &WflFall, _sp: f64| fall_debug_columns(fall, 8.0, &ground, &water, Some(n_cells));
        let steps: Value = serde_json::from_str(STEPS6).unwrap();
        let mut out = report(&meshes, &file.falls, &json!({ "droplets": steps }), Some(&debug));
        out["file"] = to_json(&file);
        out["lvlWaterFt"] = to_json(lvl_water_ft);
        Ok(out)
    });
}

/// The plugin's STEPS.slice(0, 6), the droplet run on a track.
const STEPS6: &str = r#"[
  { "dt": 0.016666666666666666, "player": [0, 0], "enabled": true }, { "dt": 0.03333333333333333, "player": [3, -2], "enabled": true },
  { "dt": 0.25, "player": [0, 0], "enabled": true, "dropletsPct": 250 }, { "dt": 10, "player": [0, 0], "enabled": true },
  { "dt": 0.016666666666666666, "player": [400, 0], "enabled": true }, { "dt": 0.1, "player": [8192, 0], "enabled": true }
]"#;
