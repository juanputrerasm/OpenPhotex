//! `level` (the track script and terrain core) against the TypeScript library's fixtures
//! (scripts/rust-fixtures/level.mjs): sit, heights, txv, srf, terrain height and spline, png and inflate.
mod common;

use common::Fixture;
use openphotex::mtm::heights::*;
use openphotex::mtm::sit::*;
use openphotex::mtm::srf::*;
use openphotex::mtm::txv::*;
use openphotex::terrain::height::*;
use openphotex::terrain::spline::*;
use openphotex::texture::inflate::*;
use openphotex::texture::png::*;
use serde::Serialize;
use serde_json::{json, Value};

type R = Result<Value, String>;

fn v<T: Serialize>(x: T) -> Value {
    serde_json::to_value(x).unwrap()
}

/// A TS `attempt(fn)`: `{ ok }` or `{ error, message }` (every error these modules throw is a RangeError).
fn attempt<T: Serialize>(r: Result<T, String>) -> Value {
    match r {
        Ok(x) => json!({ "ok": v(x) }),
        Err(m) => json!({ "error": "RangeError", "message": m }),
    }
}

/// A thrown RangeError: its message must be the TS one; the code compared is the error's name.
fn thrown(f: &Fixture, r: Result<Value, String>) -> R {
    r.map_err(|m| {
        if let Some(ts) = f.json["message"].as_str() {
            assert_eq!(m, ts, "{}: different message", f.name());
        }
        "RangeError".to_string()
    })
}

fn bytes(f: &Fixture) -> &[u8] {
    f.bytes.as_deref().unwrap()
}

fn s(x: &Value) -> Option<&str> {
    x.as_str()
}

/// A number option; NaN and the infinities come as strings.
fn n(x: &Value) -> f64 {
    match x {
        Value::String(t) => t.parse::<f64>().unwrap_or(match t.as_str() {
            "Infinity" => f64::INFINITY,
            "-Infinity" => f64::NEG_INFINITY,
            _ => f64::NAN,
        }),
        _ => x.as_f64().unwrap_or(f64::NAN),
    }
}

fn u16s(b: &[u8]) -> Vec<u16> {
    b.chunks_exact(2).map(|p| u16::from_le_bytes([p[0], p[1]])).collect()
}

fn middle<T: Clone>(g: &[T]) -> Vec<T> {
    let h = g.len() >> 1;
    g[h.saturating_sub(512)..(h + 512).min(g.len())].to_vec()
}

fn sit_run(b: &[u8], o: &Value) -> Value {
    let title = s(&o["title"]).unwrap_or("");
    let sit = parse_mtm_sit(b, title, n(&o["worldFt"]));
    json!({
        "sit": v(&sit),
        "fogLines": sit.boxes.iter().filter_map(|b| b.fog.as_ref()).map(format_sit_fog_line).collect::<Vec<_>>(),
        "trackTypeName": sit_track_type_name(sit.track_type_code.unwrap_or(0.0), sit.origin),
        "extension": mtm2_situation_extension(title),
        "v6": is_mtm2_v6_situation(title),
    })
}

fn txv_lines(x: &Value) -> Vec<TxvLine> {
    x.as_array()
        .unwrap()
        .iter()
        .map(|l| match l.get("key") {
            Some(k) => TxvLine::Key { key: k.as_str().unwrap().into(), value: l["value"].as_str().unwrap().into() },
            None => TxvLine::Text { text: l["text"].as_str().unwrap().into() },
        })
        .collect()
}

fn set_value(x: &Value) -> TxvSetValue {
    match x {
        Value::Null => TxvSetValue::Null,
        Value::String(t) => TxvSetValue::Str(t.clone()),
        _ => TxvSetValue::Num(x.as_f64().unwrap()),
    }
}

fn txv_run(b: &[u8]) -> Value {
    let lines = parse_txv(b);
    let set = [
        ("terrainGrid", TxvSetValue::Str("spline".into())),
        ("NEWKEY", TxvSetValue::Num(1.5)),
        ("tool", TxvSetValue::Null),
        ("10", TxvSetValue::Str("ten".into())),
        ("2", TxvSetValue::Num(2e21)),
        ("Tool", TxvSetValue::Str("again".into())),
    ]
    .map(|(k, v)| (k.to_string(), v));
    json!({
        "lines": v(&lines),
        "engine": v(parse_txv_as_engine(b)),
        "info": v(read_txv_info(&lines)),
        "v6": attempt(read_txv_v6(Some(&lines))),
        "usesV6": txv_uses_v6_keys(&lines),
        "ambience": v(read_txv_ambience(Some(&lines))),
        "written": v(write_txv(&lines, None).unwrap()),
        "writtenSi3": attempt(write_txv(&lines, Some("WORLD\\X.SI3"))),
        "writtenSi2": attempt(write_txv(&lines, Some("x.si2"))),
        "set": v(set_txv_values(&lines, &set)),
    })
}

fn srf_run(b: &[u8]) -> Value {
    let srf = parse_srf(b);
    let mut textures: Vec<String> = Vec::new();
    for (name, _) in &srf.materials {
        let first15: String = name.chars().take(15).collect();
        textures.extend([name.clone(), name.to_uppercase(), format!("{name}.RAW"), format!("{first15}XYZ"), format!(".{name}")]);
    }
    textures.extend(["UNLISTED.RAW".to_string(), String::new()]);
    let types: Vec<Option<&str>> = textures.iter().map(|t| srf_type_of(&srf, t)).collect();
    let codes: Vec<Option<u32>> = SRF_TYPE_CODES.iter().map(|(t, _)| srf_type_code(t)).collect();
    json!({ "srf": v(&srf), "textures": textures, "types": types, "codes": codes })
}

fn heights_run(b: &[u8], o: &Value) -> Result<Value, String> {
    let h = decode_mtm2_heights(b, s(&o["terrainGrid"]))?;
    let grid = h.fine.as_ref().unwrap_or(&h.coarse);
    Ok(json!({ "engineFt": mtm2_engine_heights_ft(&middle(grid)), "feet": mtm2_heights_to_feet(&middle(grid)), "heights": v(&h) }))
}

fn height_png_run(b: &[u8], o: &Value) -> Result<Value, String> {
    let h = decode_mtm2_height_png(b, s(&o["terrainGrid"]))?;
    let grid = h.heights.fine.as_ref().unwrap_or(&h.heights.coarse);
    Ok(json!({ "engineFt": mtm2_engine_heights_ft(&middle(grid)), "heights": v(&h) }))
}

fn v6_options(o: &Value) -> Mtm2V6HeightOptions {
    Mtm2V6HeightOptions {
        name: o["name"].as_str().unwrap().into(),
        cells: n(&o["cells"]),
        step: o["step"].as_f64(),
        base: o["base"].as_f64(),
        terrain_grid: o["terrainGrid"].as_str().map(str::to_string),
    }
}

fn v6_run(b: &[u8], o: &Value) -> Result<Value, String> {
    let h = decode_mtm2_v6_heights(b, &v6_options(o))?;
    let grid = h.fine.as_ref().unwrap_or(&h.coarse);
    Ok(json!({
        "h128": mtm2_v6_heights_h128(&h.coarse, h.step, h.base)?,
        "ft": mtm2_v6_heights_ft(&middle(grid), h.step, h.base)?,
        "heights": v(&h),
    }))
}

fn grid_of(o: &Value) -> HeightGrid {
    HeightGrid {
        grid_size: o["gridSize"].as_f64(),
        raw_bytes_per_cell: o["rawBytesPerCell"].as_f64(),
        height_divisor: o["heightDivisor"].as_f64(),
        height_unit_scale: o["heightUnitScale"].as_f64(),
    }
}

fn height_sample_run(raw: &[u8], o: &Value) -> Value {
    let grid = grid_of(&o["grid"]);
    let points: Vec<(f64, f64)> = o["points"].as_array().unwrap().iter().map(|p| (n(&p[0]), n(&p[1]))).collect();
    let (g, r) = (Some(&grid), Some(raw));
    json!({
        "cells": points.iter().map(|&(x, z)| height_at_cell(g, r, x.floor(), z.floor())).collect::<Vec<_>>(),
        "fixed": points.iter().map(|&(x, z)| height_at_point(g, r, x, z, CellSplit::Fixed)).collect::<Vec<_>>(),
        "checkerboard": points.iter().map(|&(x, z)| height_at_point(g, r, x, z, CellSplit::Checkerboard)).collect::<Vec<_>>(),
    })
}

fn light_fog(o: &Value) -> Value {
    let lines = o["lines"].as_array().unwrap();
    Value::Array(
        lines
            .iter()
            .map(|l| {
                let fog = parse_sit_fog(l.as_str());
                json!({ "light": v(parse_sit_light(l.as_str())), "fogLine": format_sit_fog_line(&fog), "fog": v(fog) })
            })
            .collect(),
    )
}

fn sit_helpers(o: &Value) -> Value {
    let triplets: Vec<&str> = o["triplets"].as_array().unwrap().iter().map(|t| t.as_str().unwrap()).collect();
    let titles: Vec<&str> = o["titles"].as_array().unwrap().iter().map(|t| t.as_str().unwrap()).collect();
    let mut type_names = Vec::new();
    for c in [-1.0, 0.0, 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 1.5] {
        for origin in [SitOrigin::Mtm1, SitOrigin::Mtm2, SitOrigin::Cpr] {
            type_names.push(sit_track_type_name(c, origin));
        }
    }
    json!({
        "feet": triplets.iter().map(|t| sit_feet_triplet(t, 8192.0)).collect::<Vec<_>>(),
        "feetV6": triplets.iter().map(|t| sit_feet_triplet(t, 16384.0)).collect::<Vec<_>>(),
        "world": triplets.iter().map(|t| sit_world_triplet(t)).collect::<Vec<_>>(),
        "origins": titles.iter().map(|t| detect_sit_origin(&["*** VARLOW ***"], t)).collect::<Vec<_>>(),
        "extensions": titles.iter().map(|t| mtm2_situation_extension(t)).collect::<Vec<_>>(),
        "v6": titles.iter().map(|t| is_mtm2_v6_situation(t)).collect::<Vec<_>>(),
        "typeNames": type_names,
    })
}

fn modes(o: &Value) -> Value {
    let keys: Vec<Option<&str>> = o["keys"].as_array().unwrap().iter().map(|k| k.as_str()).collect();
    let mut modes = Vec::new();
    for len in o["lengths"].as_array().unwrap() {
        for k in &keys {
            modes.push(attempt(
                resolve_mtm2_terrain_mode(len.as_u64().unwrap() as usize, *k).map(|(mode, warning)| json!({ "mode": mode, "warning": warning })),
            ));
        }
    }
    json!({ "keys": keys.iter().map(|k| parse_terrain_grid_key(*k)).collect::<Vec<_>>(), "modes": modes })
}

fn writer(o: &Value) -> Value {
    let feet: Vec<f64> = o["feet"].as_array().unwrap().iter().map(n).collect();
    let raw: Vec<f64> = o["rawSamples"].as_array().unwrap().iter().map(n).collect();
    let samples = [0u16, 1, 255, 65535];
    let ranges: Vec<Value> = o["ranges"]
        .as_array()
        .unwrap()
        .iter()
        .map(|r| attempt(mtm2_v6_step_and_base(n(&r[0]), n(&r[1])).map(|(step, base)| json!({ "step": step, "base": base }))))
        .collect();
    let mut raws = vec![attempt(encode_mtm2_height_raw16(&raw[..4]))];
    raws.extend(raw[4..].iter().map(|&x| attempt(encode_mtm2_height_raw16(&[0.0, x]))));
    json!({
        "ranges": ranges,
        "samples": ([(128.0, 0.0), (64.0, 0.0), (1.0, 0.0), (3.0, 0.0), (2.0, 1.0)]).iter().map(|&(st, b)| attempt(mtm2_v6_samples_from_ft(&feet, st, b))).collect::<Vec<_>>(),
        "raw": raws,
        "h128": ([(128.0, 0.0), (1.0, 32767.0), (16.0, 5.5), (5.0, 0.0)]).iter().map(|&(st, b)| attempt(mtm2_v6_heights_h128(&samples, st, b))).collect::<Vec<_>>(),
        "ft": ([(128.0, 0.0), (1.0, 32767.0), (16.0, 5.5)]).iter().map(|&(st, b)| attempt(mtm2_v6_heights_ft(&samples, st, b))).collect::<Vec<_>>(),
        "engine": mtm2_engine_heights_ft(&[0, 1, 2, 3, 65535, 32768]),
        "toFeet": mtm2_heights_to_feet(&[0, 1, 2, 3, 65535, 32768]),
    })
}

fn height_misc(o: &Value) -> Value {
    let tri: Vec<f64> = o["triangle"]
        .as_array()
        .unwrap()
        .iter()
        .map(|t| cell_triangle_height(n(&t[0]), n(&t[1]), n(&t[2]), n(&t[3]), n(&t[4]), n(&t[5]), t[6].as_bool().unwrap()))
        .collect();
    let raw3: &[u8] = &[5, 6, 7];
    let s3: &[u8] = &[1, 2, 3];
    json!({
        "triangle": tri,
        "legacy": o["legacy"].as_array().unwrap().iter().map(|x| legacy_whole_height16(n(x))).collect::<Vec<_>>(),
        "diagonal": o["diagonal"].as_array().unwrap().iter().flat_map(|d| {
            [cell_uses_other_diagonal(n(&d[0]), n(&d[1]), CellSplit::Fixed), cell_uses_other_diagonal(n(&d[0]), n(&d[1]), CellSplit::Checkerboard)]
        }).collect::<Vec<_>>(),
        "noRaw": [height_at_cell(None, None, 1.0, 1.0), height_at_point(None, None, 1.5, 1.5, CellSplit::Fixed)],
        "defaults": [
            height_at_cell(None, Some(raw3), 1.0, 0.0),
            height_at_point(None, Some(raw3), 0.5, 0.25, CellSplit::Fixed),
            height_at_cell(Some(&HeightGrid::default()), Some(&[]), 3.0, 3.0),
        ],
        "samples": [
            decode_height_sample(s3, 1.0, 2.0, None, 1.0),
            decode_height_sample(s3, 2.0, 2.0, Some(64.0), 2.0),
            decode_height_sample(s3, 5.0, 1.0, None, 1.0),
            decode_height_sample(s3, 0.5, 1.0, None, 1.0),
        ],
    })
}

fn spline(kind: &str, f: &Fixture) -> R {
    let o = f.options();
    if kind == "spline.seg" {
        let out: Vec<u16> = o["inputs"]
            .as_array()
            .unwrap()
            .iter()
            .map(|i| terrain_spline_seg(i[0].as_i64().unwrap(), i[1].as_i64().unwrap(), i[2].as_i64().unwrap(), i[3].as_i64().unwrap(), i[4].as_i64().unwrap()))
            .collect();
        return Ok(v(out));
    }
    thrown(f, terrain_spline_expand(&u16s(bytes(f)), o["size"].as_u64().unwrap() as usize).map(v))
}

/// A synthetic fixture: dispatched on its kind's area (before the first dot).
fn synthetic(kind: &str, f: &Fixture) -> R {
    let o = f.options();
    let area = kind.split('.').next().unwrap();
    match area {
        "sit" => Ok(sit_run(bytes(f), o)),
        "sit-misc" if kind.ends_with("light-fog") => Ok(light_fog(o)),
        "sit-misc" => Ok(sit_helpers(o)),
        "lvl" => Ok(v(parse_mtm_lvl(bytes(f)))),
        "tex" => Ok(v(parse_tex_list(bytes(f)))),
        "tty" => Ok(v(parse_tty(bytes(f)))),
        "txv" if f.bytes.is_none() => {
            let text = o["text"].as_str().unwrap();
            let lines = parse_txv_text(text);
            Ok(json!({ "lines": v(&lines), "written": v(write_txv(&lines, None).unwrap()), "engine": v(parse_txv_as_engine_text(text)) }))
        }
        "txv" => Ok(txv_run(bytes(f))),
        "txv-set" => {
            let lines = txv_lines(&o["lines"]);
            Ok(Value::Array(
                o["cases"]
                    .as_array()
                    .unwrap()
                    .iter()
                    .map(|c| {
                        let pairs: Vec<(String, TxvSetValue)> =
                            c.as_array().unwrap().iter().map(|p| (p[0].as_str().unwrap().to_string(), set_value(&p[1]))).collect();
                        v(set_txv_values(&lines, &pairs))
                    })
                    .collect(),
            ))
        }
        "txv-write" => {
            let situations: Vec<&str> = o["situations"].as_array().unwrap().iter().map(|x| x.as_str().unwrap()).collect();
            let (v6, classic) = (txv_lines(&o["v6"]), txv_lines(&o["classic"]));
            Ok(json!({
                "v6": situations.iter().map(|st| attempt(write_txv(&v6, Some(st)))).collect::<Vec<_>>(),
                "classic": situations.iter().map(|st| attempt(write_txv(&classic, Some(st)))).collect::<Vec<_>>(),
            }))
        }
        "srf" => Ok(srf_run(bytes(f))),
        "inflate" => thrown(f, inflate_zlib(bytes(f), None).map(v)),
        "inflate-raw" => thrown(f, inflate_raw(bytes(f), o["start"].as_u64().unwrap() as usize, None).map(v)),
        "png" => thrown(f, decode_png_samples(bytes(f)).map(v)),
        "spline" => spline(kind, f),
        "heights-misc" if kind.ends_with("modes") => Ok(modes(o)),
        "heights-misc" => Ok(writer(o)),
        "heights" => thrown(f, heights_run(bytes(f), o)),
        "heights-png" => thrown(f, height_png_run(bytes(f), o)),
        "heights-v6" => thrown(f, v6_run(bytes(f), o)),
        "height" if kind == "height.misc" => Ok(height_misc(o)),
        "height" => Ok(height_sample_run(bytes(f), o)),
        _ => panic!("{kind}: no runner"),
    }
}

#[test]
fn synthetic_cases() {
    let mut list = Vec::new();
    common::walk(&common::fixtures().join("synthetic").join("level"), &mut list);
    let mut kinds: Vec<String> = list
        .iter()
        .map(|p| serde_json::from_str::<Value>(&std::fs::read_to_string(p).unwrap()).unwrap()["kind"].as_str().unwrap().to_string())
        .collect();
    kinds.sort();
    kinds.dedup();
    assert!(kinds.len() > 150, "only {} synthetic level kinds", kinds.len());
    for kind in &kinds {
        assert_eq!(common::check_all("level", kind, |f| synthetic(kind, f)), 1, "{kind}");
    }
}

#[test]
fn game_scripts() {
    common::check_all("level", "mtm-sit", |f| Ok::<_, String>(sit_run(bytes(f), f.options())));
    common::check_all("level", "mtm-lvl", |f| Ok::<_, String>(v(parse_mtm_lvl(bytes(f)))));
    common::check_all("level", "tex-list", |f| Ok::<_, String>(v(parse_tex_list(bytes(f)))));
    common::check_all("level", "tty", |f| Ok::<_, String>(v(parse_tty(bytes(f)))));
    common::check_all("level", "txv", |f| Ok::<_, String>(txv_run(bytes(f))));
    common::check_all("level", "srf", |f| Ok::<_, String>(srf_run(bytes(f))));
}

#[test]
fn game_heights() {
    common::check_all("level", "mtm2-heights", |f| thrown(f, heights_run(bytes(f), f.options())));
    common::check_all("level", "mtm2-height-png", |f| thrown(f, height_png_run(bytes(f), f.options())));
    common::check_all("level", "mtm2-v6-heights", |f| thrown(f, v6_run(bytes(f), f.options())));
    common::check_all("level", "height-sample", |f| Ok::<_, String>(height_sample_run(bytes(f), f.options())));
}

#[test]
fn game_pngs() {
    common::check_all("level", "png", |f| thrown(f, decode_png_samples(bytes(f)).map(v)));
}
