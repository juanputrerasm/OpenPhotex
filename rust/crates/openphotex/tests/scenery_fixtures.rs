//! `mtm` scenery files and `terrain::ground_boxes` against the TypeScript library's fixtures
//! (scripts/rust-fixtures/scenery.mjs). Synthetic kinds are "<handler>--<case>", game kinds the handler's name.
mod common;

use common::Fixture;
use openphotex::mtm::cockpit::{parse_cockpit_layout, parse_cockpit_sections};
use openphotex::mtm::cpt::parse_cpt;
use openphotex::mtm::loc::parse_loc;
use openphotex::mtm::sound::{
    parse_klp, parse_mtm_ambient_sounds, weather_mask_includes, write_klp, KlpLoop,
};
use openphotex::mtm::sun::parse_mtm_sun;
use openphotex::mtm::veg::*;
use openphotex::mtm::wfl::*;
use openphotex::mtm::wtr::*;
use openphotex::terrain::ground_boxes::*;
use openphotex::tv::ani::*;
use serde_json::{json, Value};
use std::collections::HashMap;

const GROUP: &str = "scenery";

/// Every synthetic kind of this group whose handler is `handler`, then the game kind of that name.
fn check(handler: &str, mut run: impl FnMut(&Fixture) -> Result<Value, String>) -> usize {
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
    n + common::check_all(GROUP, handler, &mut run)
}

fn bytes(f: &Fixture) -> &[u8] {
    f.bytes.as_deref().unwrap()
}
fn num(v: &Value) -> f64 {
    match v {
        Value::Number(n) => n.as_f64().unwrap(),
        Value::String(s) => s.parse().unwrap(),
        _ => f64::NAN,
    }
}
fn opt_num(v: &Value) -> Option<f64> {
    (!v.is_null()).then(|| num(v))
}
fn cells(o: &Value) -> Option<u32> {
    o["cells"].as_u64().map(|c| c as u32)
}
fn to_json<T: serde::Serialize>(v: T) -> Value {
    serde_json::to_value(v).unwrap()
}
fn window(v: &Value) -> Option<V6HeightWindow> {
    (!v.is_null()).then(|| V6HeightWindow {
        step: num(&v["step"]),
        base: num(&v["base"]),
    })
}

/// A game fixture's companion entry (same pod) or loose file.
#[derive(Default)]
struct Companions {
    pods: HashMap<String, (Vec<u8>, openphotex::pod::PodArchive)>,
}

impl Companions {
    fn read(&mut self, f: &Fixture, name: &str) -> Vec<u8> {
        let base = common::games_base();
        match f.json["pod"].as_str() {
            Some(pod) => {
                let (data, archive) = self.pods.entry(pod.to_string()).or_insert_with(|| {
                    let data = std::fs::read(base.join(pod)).unwrap();
                    let archive = openphotex::pod::parse_pod(&data).unwrap();
                    (data, archive)
                });
                let e = archive.entries.iter().find(|e| e.name == name).unwrap();
                openphotex::pod::read_pod_entry(data, e.offset, e.length)
                    .unwrap()
                    .to_vec()
            }
            None => std::fs::read(base.join(name)).unwrap(),
        }
    }
}

// ---- WTR

fn wtr_run(b: &[u8], o: &Value) -> Result<Value, String> {
    let wtr = parse_wtr(b, cells(o))?;
    let at: Vec<u8> = o["at"]
        .as_array()
        .unwrap()
        .iter()
        .map(|p| wtr_lake_at(wtr.tile_map.as_deref(), num(&p[0]), num(&p[1])))
        .collect();
    Ok(json!({ "wtr": wtr, "lakeAt": at }))
}

fn wtr_lakes(v: &Value) -> Vec<WtrWriteLake> {
    v.as_array()
        .unwrap()
        .iter()
        .map(|k| WtrWriteLake {
            flags: num(&k["flags"]),
            height: num(&k["height"]),
            seeds: k["seeds"]
                .as_array()
                .unwrap()
                .iter()
                .map(|s| (num(&s["x"]), num(&s["z"])))
                .collect(),
            bbox: ["minX", "minZ", "maxX", "maxZ"].map(|n| num(&k["box"][n])),
            tile_count: num(&k["tileCount"]),
        })
        .collect()
}

#[test]
fn wtr() {
    check("wtr", |f| wtr_run(bytes(f), f.options()));
    check("wtr-rewrite", |f| {
        let w = parse_wtr(bytes(f), None)?;
        let lakes: Vec<WtrWriteLake> = w
            .lakes
            .iter()
            .map(|k| WtrWriteLake {
                flags: k.flags as f64,
                height: k.height as f64,
                seeds: k.seeds.iter().map(|s| (s.x as f64, s.z as f64)).collect(),
                bbox: [k.bbox.min_x, k.bbox.min_z, k.bbox.max_x, k.bbox.max_z].map(f64::from),
                tile_count: k.tile_count as f64,
            })
            .collect();
        let opts = WtrWriteOptions {
            edge_rule: w.edge_rule,
            ..Default::default()
        };
        write_wtr(&lakes, w.tile_map.as_deref().unwrap(), opts).map(to_json)
    });
    check("wtr-write", |f| {
        let o = f.options();
        let map = match o["fill"].as_str() {
            Some("map256") => {
                let mut m = vec![0u8; 65536];
                m[0..10].fill(1);
                m[300..305].fill(2);
                m
            }
            Some("map512") => {
                let mut m = vec![0u8; 512 * 512];
                m[1000..1100].fill(1);
                m
            }
            _ => {
                let mut m: Vec<u8> = o["tileMap"]
                    .as_array()
                    .unwrap()
                    .iter()
                    .map(|v| v.as_u64().unwrap() as u8)
                    .collect();
                m.resize(o["mapSize"].as_u64().unwrap() as usize, 0);
                m
            }
        };
        let opts = WtrWriteOptions {
            version: o["opts"]["version"].as_u64().map(|v| v as u16),
            edge_rule: o["opts"]["edgeRule"].as_bool().unwrap_or(false),
            height_window: window(&o["opts"]["heightWindow"]),
        };
        write_wtr(&wtr_lakes(&o["lakes"]), &map, opts).map(to_json)
    });
    check("wtr-height", |f| {
        let o = f.options();
        let (h, w) = (num(&o["height"]), window(&o["window"]));
        let (step, base) = w.map_or((128.0, 0.0), |w| (w.step, w.base));
        Ok(json!({
            "ok": wtr_v1_height_ok(h, w), "wfl": wfl_fall_fits_v1(h, w),
            "range": wtr_height_range(2, step, base), "range1": wtr_height_range(1, 128.0, 0.0),
        }))
    });
}

// ---- WFL

fn wfl_run(b: &[u8], o: &Value) -> Result<Value, String> {
    let wfl = parse_wfl(b, cells(o))?;
    let pts: Vec<_> = wfl.falls.iter().map(wfl_points_ft).collect();
    Ok(json!({ "wfl": wfl, "pointsFt": pts }))
}

#[test]
fn wfl() {
    check("wfl", |f| wfl_run(bytes(f), f.options()));
    check("wfl-rewrite", |f| {
        let w = parse_wfl(bytes(f), None)?;
        let falls: Vec<WflWriteFall> = w
            .falls
            .iter()
            .map(|x| WflWriteFall {
                source: x.source as f64,
                flags: x.flags as f64,
                speed: x.speed as f64,
                height: x.height as f64,
                points: x.points.iter().map(|p| (p.x as f64, p.z as f64)).collect(),
                opacity: x.opacity as f64,
                mist: x.mist as f64,
                volume: x.volume as f64,
                mist_depth: Some(x.mist_depth as f64),
                mist_height: Some(x.mist_height as f64),
                rough_from: Some(x.rough_from as f64),
                sound_name: Some(x.sound_name.clone()),
                texture_name: Some(x.texture_name.clone()),
            })
            .collect();
        write_wfl(&falls, Some(w.cells as f64), None).map(to_json)
    });
    check("wfl-write", |f| {
        let o = f.options();
        let falls: Vec<WflWriteFall> = o["falls"]
            .as_array()
            .unwrap()
            .iter()
            .map(|x| WflWriteFall {
                source: num(&x["source"]),
                flags: num(&x["flags"]),
                speed: num(&x["speed"]),
                height: num(&x["height"]),
                points: x["points"]
                    .as_array()
                    .unwrap()
                    .iter()
                    .map(|p| (num(&p["x"]), num(&p["z"])))
                    .collect(),
                opacity: num(&x["opacity"]),
                mist: num(&x["mist"]),
                volume: num(&x["volume"]),
                mist_depth: opt_num(&x["mistDepth"]),
                mist_height: opt_num(&x["mistHeight"]),
                rough_from: opt_num(&x["roughFrom"]),
                sound_name: x["soundName"].as_str().map(String::from),
                texture_name: x["textureName"].as_str().map(String::from),
            })
            .collect();
        write_wfl(
            &falls,
            opt_num(&o["opts"]["cells"]),
            window(&o["opts"]["heightWindow"]),
        )
        .map(to_json)
    });
}

// ---- VEG

fn veg_run(b: &[u8]) -> Result<Value, String> {
    let veg = parse_mtm2_veg(b)?;
    let t = veg.trees.count as i64;
    let mut idx: Vec<i64> = Vec::new();
    for i in [0, 1, t / 2, t - 1] {
        if !idx.contains(&i) {
            idx.push(i);
        }
    }
    let trees: Vec<Value> = idx
        .into_iter()
        .filter(|&i| i >= 0 && i < t)
        .map(|i| json!({ "i": i, "at": veg_tree_at(&veg.trees, i as usize) }))
        .collect();
    let c = &veg.clumps;
    let n = c.tiles.len() as i64;
    let mut clumps = Vec::new();
    for k in [0, n / 2, n - 1] {
        let Some(tile) = usize::try_from(k).ok().and_then(|k| c.tiles.get(k)) else {
            continue;
        };
        if tile.count > 0 && tile.first < c.count {
            clumps.push(json!({ "tile": k, "i": tile.first, "at": veg_clump_at(c, tile, tile.first as usize) }));
        }
    }
    Ok(json!({ "veg": veg, "trees": trees, "clumps": clumps }))
}

fn arr<T: TryFrom<i64>>(v: &Value) -> Vec<T>
where
    T::Error: std::fmt::Debug,
{
    v.as_array()
        .unwrap()
        .iter()
        .map(|x| T::try_from(x.as_i64().unwrap()).unwrap())
        .collect()
}

fn pair(v: &Value) -> Option<[u16; 2]> {
    v.as_array()
        .map(|a| [a[0].as_u64().unwrap() as u16, a[1].as_u64().unwrap() as u16])
}

#[test]
fn veg() {
    check("veg", |f| veg_run(bytes(f)));
    check("veg-rewrite", |f| {
        let v = parse_mtm2_veg(bytes(f))?;
        write_mtm2_veg(
            &VegWrite {
                species: v.species,
                trees: v.trees,
                clumps: v.clumps,
                rule: v.rule,
                info: None,
            },
            None,
        )
        .map(to_json)
    });
    check("veg-write", |f| {
        let raw = &f.options()["raw"];
        let species = raw["species"]
            .as_array()
            .unwrap()
            .iter()
            .map(|s| VegSpecies {
                model: s["model"].as_str().unwrap().into(),
                far_model: s["farModel"].as_str().unwrap().into(),
                kind: s["kind"].as_u64().unwrap() as u8,
                collide: s["collide"].as_u64().unwrap() as u8,
                flags: s["flags"].as_u64().unwrap() as u8,
                trunk_diameter: s["trunkDiameter"].as_u64().unwrap() as u16,
                trunk_height: s["trunkHeight"].as_u64().unwrap() as u16,
                model_fade: pair(&s["modelFade"]),
                card_band: pair(&s["cardBand"]),
                grass_distance: s["grassDistance"].as_u64().map(|d| d as u32),
                name: s["name"].as_str().map(String::from),
            })
            .collect();
        let t = &raw["trees"];
        let trees = VegTrees {
            count: t["count"].as_u64().unwrap() as u32,
            position: arr(&t["position"]),
            species: arr(&t["species"]),
            heading: arr(&t["heading"]),
            scale: arr(&t["scale"]),
            tint: arr(&t["tint"]),
            tier: arr(&t["tier"]),
        };
        let c = &raw["clumps"];
        let clumps = VegClumps {
            count: c["count"].as_u64().unwrap() as u32,
            tiles: c["tiles"]
                .as_array()
                .unwrap()
                .iter()
                .map(|t| VegGrassTile {
                    tx: t["tx"].as_u64().unwrap() as u16,
                    tz: t["tz"].as_u64().unwrap() as u16,
                    first: t["first"].as_u64().unwrap() as u32,
                    count: t["count"].as_u64().unwrap() as u32,
                })
                .collect(),
            species: arr(&c["species"]),
            offset: arr(&c["offset"]),
            y: arr(&c["y"]),
            heading: arr(&c["heading"]),
            scale: arr(&c["scale"]),
            tint: arr(&c["tint"]),
        };
        let veg = VegWrite {
            species,
            trees,
            clumps,
            rule: raw["rule"].as_str().map(String::from),
            info: raw["info"].as_str().map(String::from),
        };
        write_mtm2_veg(&veg, cells(&f.options()["opts"])).map(to_json)
    });
}

// ---- Text formats

#[test]
fn text_formats() {
    check("loc", |f| Ok(to_json(parse_loc(bytes(f)))));
    check("sun", |f| Ok(to_json(parse_mtm_sun(bytes(f)))));
    check("cpt", |f| Ok(to_json(parse_cpt(bytes(f)))));
    check("cockpit", |f| {
        Ok(
            json!({ "sections": parse_cockpit_sections(bytes(f)), "layout": parse_cockpit_layout(bytes(f)) }),
        )
    });
    check("klp", |f| {
        let klp = parse_klp(bytes(f));
        let written = klp.as_ref().map(|k| write_klp(k.kind, &k.loops));
        Ok(json!({ "klp": klp, "written": written }))
    });
    check("klp-write", |f| {
        let o = f.options();
        let loops: Vec<KlpLoop> = o["loops"]
            .as_array()
            .unwrap()
            .iter()
            .map(|l| KlpLoop {
                start: num(&l["start"]),
                end: opt_num(&l["end"]),
            })
            .collect();
        Ok(to_json(write_klp(num(&o["type"]), &loops)))
    });
    check("ambient", |f| {
        let sounds = parse_mtm_ambient_sounds(bytes(f));
        let masks: Vec<Vec<bool>> = sounds
            .one_shots
            .iter()
            .map(|s| s.weather_mask)
            .chain(sounds.loops.iter().map(|s| s.weather_mask))
            .map(|m| (0..9).map(|w| weather_mask_includes(m, w as f64)).collect())
            .collect();
        Ok(json!({ "sounds": sounds, "masks": masks }))
    });
    check("weather", |f| {
        Ok(json!(weather_mask_includes(
            num(&f.options()["mask"]),
            num(&f.options()["weather"])
        )))
    });
    check("text-stress", |f| {
        let b = bytes(f);
        Ok(json!({
            "cpt": parse_cpt(b), "sun": parse_mtm_sun(b), "ambient": parse_mtm_ambient_sounds(b),
            "loc": parse_loc(b), "klp": parse_klp(b),
        }))
    });
}

// ---- Animated textures (tv/ani)

fn ani_run(b: &[u8]) -> Value {
    let animations = parse_animations(b);
    let written = write_animations(&animations);
    json!({ "animations": animations, "written": written, "baseFps": ANIMATION_BASE_FPS })
}

#[test]
fn animations() {
    let n = check("ani", |f| Ok(ani_run(bytes(f))));
    let w = check("ani-write", |f| {
        let list: Vec<TextureAnimation> = f.options()["animations"]
            .as_array()
            .unwrap()
            .iter()
            .map(|a| TextureAnimation {
                base_name: a["baseName"].as_str().unwrap().into(),
                frames: a["frames"].as_array().unwrap().iter().map(|s| s.as_str().unwrap().into()).collect(),
                rate: num(&a["rate"]),
                fps: 0.0,
            })
            .collect();
        Ok(to_json(write_animations(&list)))
    });
    let r = check("ani-roundtrip", |f| {
        let written = write_animations(&parse_animations(bytes(f)));
        Ok(json!({ "written": written, "again": parse_animations(&written) }))
    });
    assert!(n >= 50 && w >= 6 && r >= 2, "ani fixtures missing: {n} {w} {r}");
}

// ---- Ground boxes

fn gbox_run(ra0: &[u8], ra1: &[u8], cl0: Option<&[u8]>, o: &Value) -> Result<Value, String> {
    let (gs, off, depth) = (
        o["gridSize"].as_u64().unwrap() as usize,
        num(&o["heightOffset"]),
        o["depth"].as_u64().unwrap() as u8,
    );
    let boxes = decode_ground_boxes(ra0, ra1, cl0, gs, off, depth);
    let col = |f: &dyn Fn(&GroundBox) -> i32| boxes.iter().map(f).collect::<Vec<i32>>();
    let faces = |f: &dyn Fn(&GroundBox) -> [i32; 6]| boxes.iter().flat_map(f).collect::<Vec<i32>>();
    let cells: Vec<GroundBoxCell> = boxes.iter().map(GroundBoxCell::from).collect();
    let encoded = encode_ground_boxes(&cells, gs, off, depth)?;
    Ok(json!({
        "count": boxes.len(),
        "x": col(&|b| b.x as i32), "y": col(&|b| b.y as i32), "lower": col(&|b| b.lower as i32), "upper": col(&|b| b.upper as i32),
        "midX": col(&|b| b.mid_x), "midY": col(&|b| b.mid_y), "midZ": col(&|b| b.mid_z as i32),
        "faceTexture": faces(&|b| b.face_texture), "faceRotation": faces(&|b| b.face_rotation), "faceMirror": faces(&|b| b.face_mirror),
        "encoded": encoded,
    }))
}

#[test]
fn ground_boxes() {
    let mut comp = Companions::default();
    check("gbox", |f| {
        let o = f.options();
        if let Some(lengths) = o["lengths"].as_array() {
            let b = bytes(f);
            let (a, rest) = b.split_at(lengths[0].as_u64().unwrap() as usize);
            let (r1, c) = rest.split_at(lengths[1].as_u64().unwrap() as usize);
            let c = (!lengths[2].is_null()).then_some(c);
            let (gs, off, depth) = (
                o["gridSize"].as_u64().unwrap() as usize,
                num(&o["heightOffset"]),
                o["depth"].as_u64().unwrap() as u8,
            );
            return Ok(
                json!({ "boxes": decode_ground_boxes(a, r1, c, gs, off, depth), "cols": gbox_run(a, r1, c, o)? }),
            );
        }
        let ra0 = comp.read(f, o["lower"].as_str().unwrap());
        let cl0 = o["faces"].as_str().map(|n| comp.read(f, n));
        gbox_run(&ra0, bytes(f), cl0.as_deref(), o)
    });
    check("gbox-encode", |f| {
        let o = f.options();
        let nums = |v: &Value| v.as_array().unwrap().iter().map(num).collect::<Vec<f64>>();
        let boxes: Vec<GroundBoxCell> = o["boxes"]
            .as_array()
            .unwrap()
            .iter()
            .map(|b| GroundBoxCell {
                x: num(&b["x"]),
                y: num(&b["y"]),
                lower: num(&b["lower"]),
                upper: num(&b["upper"]),
                face_texture: nums(&b["faceTexture"]),
                face_rotation: nums(&b["faceRotation"]),
                face_mirror: nums(&b["faceMirror"]),
            })
            .collect();
        let gs = o["gridSize"].as_u64().unwrap() as usize;
        encode_ground_boxes(
            &boxes,
            gs,
            num(&o["heightOffset"]),
            o["depth"].as_u64().unwrap() as u8,
        )
        .map(to_json)
    });
    check("clr-word", |f| {
        let w = num(&f.options()["word"]);
        let i = openphotex::js::to_int32(w);
        Ok(json!({
            "word": decode_clr_word(w),
            "back": encode_clr_word((i & 0xfff) as f64, ((i >> 12) & 3) as f64, ((i >> 14) & 3) as f64),
            "defaults": encode_clr_word(w, 0.0, 0.0),
        }))
    });
    check("clr-grid", |f| {
        let grid = decode_clr_grid(bytes(f), f.options()["gridSize"].as_u64().unwrap() as usize);
        let back = grid.as_ref().map(|g| encode_clr_grid(g));
        Ok(json!({ "grid": grid, "bytes": back }))
    });
    check("clr-encode", |f| {
        let words: Vec<f64> = f.options()["words"]
            .as_array()
            .unwrap()
            .iter()
            .map(num)
            .collect();
        Ok(to_json(encode_clr_grid(&words)))
    });
    check("grid-size", |f| {
        let o = f.options();
        let len = o["length"]
            .as_u64()
            .unwrap_or_else(|| bytes(f).len() as u64);
        check_mtm2_grid_size(o["name"].as_str().unwrap(), len, cells(o).unwrap()).map(to_json)
    });
    check("gbox-depth", |f| {
        let o = f.options();
        let names: [String; 2] = match o["names"].as_array() {
            Some(n) => [n[0].as_str().unwrap().into(), n[1].as_str().unwrap().into()],
            None => ["RA0".into(), "RA1".into()],
        };
        let names = [names[0].as_str(), names[1].as_str()];
        let c = cells(o).unwrap();
        if let Some(lower) = o["lower"].as_u64() {
            let upper = o["upper"].as_u64().unwrap();
            return mtm2_ground_box_depth(
                &vec![0; lower as usize],
                &vec![0; upper as usize],
                c,
                names,
            )
            .map(to_json);
        }
        let lower = comp.read(f, o["lower"].as_str().unwrap());
        mtm2_ground_box_depth(&lower, bytes(f), c, names).map(to_json)
    });
    check("gbox-ft", |f| {
        let o = f.options();
        let ft = mtm2_ground_box_height_ft(
            num(&o["value"]),
            o["depth"].as_u64().unwrap() as u8,
            opt_num(&o["step"]).unwrap_or(128.0),
            opt_num(&o["base"]).unwrap_or(0.0),
        );
        Ok(json!(ft))
    });
}
