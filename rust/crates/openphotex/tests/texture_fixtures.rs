//! `texture` (and `mtm::level_palette`) against the TypeScript library's fixtures (scripts/rust-fixtures/texture.mjs).
mod common;

use openphotex::mtm::level_palette::{
    build_fog_map, mtm2_level_palette, MTM2_PALETTE_AUTHORED_COUNT, MTM2_PALETTE_FIRST_AUTHORED, MTM2_PALETTE_WHITE_INDEX,
};
use openphotex::pod::{parse_pod, read_pod_entry, PodArchive};
use openphotex::texture::act::{act_palette_depth, decode_act_palette};
use openphotex::texture::bundled_palettes::{bundled_palette, BundledPaletteId, BUNDLED_PALETTE_IDS};
use openphotex::texture::encode::{
    encode_raw_texture, median_cut_palette, quantize_to_palette, sample_for_palette, ColourHistogram,
};
use openphotex::texture::palette_rank::{
    bundled_palette_by_origin, find_texture_sibling, palette_candidates, texture_stem, PaletteCandidateOptions,
    PaletteOrigin, PaletteTextureKind, TEXTURE_SIBLING_DIRS,
};
use openphotex::texture::raw::{
    apply_opacity_plane, decode_indexed_image, decode_raw_texture, raw_texture_side, DecodeRawTextureOptions,
    RawTextureFamily, RgbaImage, TextureRangeError,
};
use openphotex::texture::sky::{
    sky_gradient, sky_horizon, SKY_ACT_FIRST_COLOUR, SKY_GRADIENT_COLOURS, SKY_PALETTE_FIRST_SLOT,
};
use openphotex::texture::tiff::{decode_tiff, is_tiff, TiffError};
use serde_json::{json, Value};
use std::collections::HashMap;

type Pods = HashMap<String, (Vec<u8>, PodArchive)>;

/// The POD a game fixture came from, read and parsed once.
fn pod<'p>(pods: &'p mut Pods, f: &common::Fixture) -> &'p (Vec<u8>, PodArchive) {
    let path = f.json["pod"].as_str().unwrap().to_string();
    pods.entry(path.clone()).or_insert_with(|| {
        let data = std::fs::read(common::games_base().join(&path)).unwrap();
        let archive = parse_pod(&data).unwrap();
        (data, archive)
    })
}

fn entry_bytes(pods: &mut Pods, f: &common::Fixture, index: usize) -> Vec<u8> {
    let (data, archive) = pod(pods, f);
    let e = &archive.entries[index];
    read_pod_entry(data, e.offset, e.length).unwrap().to_vec()
}

fn family(v: &Value) -> RawTextureFamily {
    if v.as_str() == Some("evo") { RawTextureFamily::Evo } else { RawTextureFamily::Classic }
}

fn bundled_id(v: &Value) -> BundledPaletteId {
    BundledPaletteId::from_name(v.as_str().unwrap()).unwrap()
}

/// A game fixture's palette: `{ entry: index }` in its POD, or `{ bundled: id }`, through `decode_act_palette`.
fn game_palette(pods: &mut Pods, f: &common::Fixture, spec: &Value) -> Vec<u8> {
    let act = match spec.get("entry").and_then(Value::as_u64) {
        Some(i) => entry_bytes(pods, f, i as usize),
        None => bundled_palette(bundled_id(&spec["bundled"])).to_vec(),
    };
    decode_act_palette(&act).unwrap()
}

fn raw_options(o: &Value) -> DecodeRawTextureOptions {
    DecodeRawTextureOptions { family: family(&o["family"]), cutout: o["cutout"].as_bool().unwrap_or(false) }
}

fn flat(h: &ColourHistogram) -> Vec<u32> {
    h.iter().flat_map(|(k, c)| [k, c]).collect()
}

fn histogram_of(rgba: &[u8], budget: usize) -> ColourHistogram {
    let mut h = ColourHistogram::new();
    sample_for_palette(&mut h, rgba, budget);
    h
}

/// The TS `encodeAll`: histogram, median cut, encoder, quantiser, level palette and (optionally) fog map.
fn encode_all(rgba: &[u8], width: usize, height: usize, palette: &[u8], fog: bool) -> Result<Value, String> {
    let h = histogram_of(rgba, 4096);
    let level = mtm2_level_palette(Some(&h));
    Ok(json!({
        "histogram": flat(&h),
        "cut": median_cut_palette(&h, 219),
        "encoded": encode_raw_texture(rgba, width, height).map_err(err)?,
        "quantized": quantize_to_palette(rgba, width, height, palette).map_err(err)?,
        "fog": fog.then(|| build_fog_map(&level)),
        "level": level,
    }))
}

fn tiff_result(bytes: &[u8], name: &str) -> Value {
    let (image, error) = match decode_tiff(bytes, name) {
        Ok(image) => (Some(image), None),
        Err(TiffError::Range) => (None, Some("RangeError".to_string())),
        Err(TiffError::Format(message)) => (None, Some(message)),
    };
    json!({ "isTiff": is_tiff(Some(bytes)), "image": image, "error": error })
}

fn sky(bytes: Option<&[u8]>) -> Value {
    let gradient = sky_gradient(bytes);
    json!({ "horizon": gradient.as_deref().map(sky_horizon), "gradient": gradient })
}

/// The keyed synthetic palette: `(i * 5 + 3) & 255` with 0, 1, 2 as (0,0,0), (7,7,7), (8,0,0).
fn keyed_palette() -> Vec<u8> {
    let mut p: Vec<u8> = (0..768u32).map(|i| ((i * 5 + 3) & 255) as u8).collect();
    p[..9].copy_from_slice(&[0, 0, 0, 7, 7, 7, 8, 0, 0]);
    p
}

fn synth_palette(o: &Value) -> Vec<u8> {
    let mut p = keyed_palette();
    if o["palette"].as_str() == Some("short") {
        p.truncate(767);
    }
    p
}

fn err(e: TextureRangeError) -> String {
    e.code().to_string()
}

fn run_synthetic(f: &common::Fixture) -> Result<Value, String> {
    let o = f.options();
    let bytes = f.bytes.as_deref();
    let usize_of = |k: &str| o[k].as_u64().unwrap() as usize;
    Ok(match o["op"].as_str().unwrap() {
        "indexed" => json!(decode_indexed_image(
            bytes.unwrap(),
            &synth_palette(o),
            usize_of("width"),
            usize_of("height"),
            o["cutout"].as_bool().unwrap()
        )
        .map_err(err)?),
        "raw" => json!(decode_raw_texture(bytes.unwrap(), &synth_palette(o), raw_options(o)).map_err(err)?),
        "sides" => json!(o["sizes"]
            .as_array()
            .unwrap()
            .iter()
            .map(|n| {
                let n = n.as_u64().unwrap() as usize;
                [n, raw_texture_side(n, RawTextureFamily::Classic), raw_texture_side(n, RawTextureFamily::Evo)]
            })
            .collect::<Vec<_>>()),
        "opacity" => {
            let indices: Vec<u8> = (0..16u32).map(|i| ((i * 13) % 256) as u8).collect();
            let mut image = decode_indexed_image(&indices, &keyed_palette(), 4, 4, false).unwrap();
            apply_opacity_plane(&mut image, bytes);
            json!(image)
        }
        "tiff" => tiff_result(bytes.unwrap(), o["name"].as_str().unwrap()),
        "sky" => sky(bytes),
        "horizon" => json!(sky_horizon(bytes.unwrap())),
        "bundled" => {
            let palettes: serde_json::Map<String, Value> =
                BUNDLED_PALETTE_IDS.iter().map(|&id| (id.as_str().to_string(), json!(bundled_palette(id)))).collect();
            let origins = ["MTM1", "MTM2", "CPR", "HB", "TV", "F3", "TV/F3"];
            let by_origin: serde_json::Map<String, Value> = origins
                .iter()
                .map(|&n| (n.to_string(), json!(bundled_palette_by_origin(PaletteOrigin::from_name(n).unwrap()))))
                .collect();
            json!({ "ids": BUNDLED_PALETTE_IDS, "palettes": palettes, "byOrigin": by_origin, "siblingDirs": TEXTURE_SIBLING_DIRS })
        }
        "stem" => json!(texture_stem(o["name"].as_str().unwrap())),
        "encode" => {
            let rgba = bytes.unwrap_or(&[]);
            match o["only"].as_str() {
                None => encode_all(rgba, usize_of("width"), usize_of("height"), &keyed_palette(), o["fog"].as_bool().unwrap())?,
                Some("encode") => json!(encode_raw_texture(rgba, usize_of("width"), usize_of("height")).map_err(err)?),
                Some("quantize") => {
                    let mut act = keyed_palette();
                    act.truncate(usize_of("act"));
                    json!(quantize_to_palette(rgba, usize_of("width"), usize_of("height"), &act).map_err(err)?)
                }
                Some("sample") => json!(flat(&histogram_of(rgba, usize_of("budget")))),
                Some("cut") => {
                    let h = if bytes.is_some() { histogram_of(rgba, 4096) } else { ColourHistogram::new() };
                    json!(median_cut_palette(&h, usize_of("count")))
                }
                Some(other) => panic!("unknown encode op {other}"),
            }
        }
        "cap" => {
            let n = usize_of("n");
            let rgba: Vec<u8> = (0..n).flat_map(|i| [(i >> 16 & 255) as u8, (i >> 8 & 255) as u8, (i & 255) as u8, 255]).collect();
            let h = histogram_of(&rgba, n);
            json!({ "size": h.len(), "histogram": flat(&h) })
        }
        "level" => {
            let h = histogram_of(bytes.unwrap_or(&[]), 4096);
            let level = mtm2_level_palette(bytes.map(|_| &h));
            json!({ "fog": build_fog_map(&level), "level": level })
        }
        "fog" => json!({ "level": null, "fog": build_fog_map(bytes.unwrap()) }),
        "constants" => json!([
            MTM2_PALETTE_WHITE_INDEX,
            MTM2_PALETTE_FIRST_AUTHORED,
            MTM2_PALETTE_AUTHORED_COUNT,
            SKY_PALETTE_FIRST_SLOT,
            SKY_ACT_FIRST_COLOUR,
            SKY_GRADIENT_COLOURS
        ]),
        other => panic!("unknown synthetic op {other}"),
    })
}

fn act(bytes: &[u8]) -> Value {
    json!({ "palette": decode_act_palette(bytes), "depth": act_palette_depth(bytes) })
}

#[test]
fn act_palettes() {
    for kind in ["act-6bit", "act-dark", "act-short"] {
        assert_eq!(common::check_all("texture", kind, |f| Ok::<_, String>(act(f.bytes.as_ref().unwrap()))), 1);
    }
    common::check_all("texture", "act", |f| Ok::<_, String>(act(f.bytes.as_ref().unwrap())));
}

#[test]
fn synthetic_cases() {
    let dir = common::fixtures().join("synthetic").join("texture");
    let mut names: Vec<String> = std::fs::read_dir(&dir)
        .unwrap()
        .flatten()
        .filter_map(|e| e.file_name().to_str()?.strip_suffix(".json").map(str::to_string))
        .filter(|n| !n.starts_with("act-"))
        .collect();
    names.sort();
    assert!(names.len() > 70, "synthetic texture fixtures missing");
    for name in names {
        assert_eq!(common::check_all("texture", &name, run_synthetic), 1, "{name}");
    }
}

#[test]
fn raw_textures() {
    let mut pods = Pods::new();
    common::check_all("texture", "raw", |f| {
        let o = f.options();
        let palette = game_palette(&mut pods, f, &o["palette"]);
        let raw = f.bytes.as_deref().unwrap();
        Ok::<_, String>(json!({
            "classic": raw_texture_side(raw.len(), RawTextureFamily::Classic),
            "evo": raw_texture_side(raw.len(), RawTextureFamily::Evo),
            "image": decode_raw_texture(raw, &palette, raw_options(o)).map_err(err)?,
        }))
    });
}

#[test]
fn tiffs() {
    common::check_all("texture", "tiff", |f| {
        Ok::<_, String>(tiff_result(f.bytes.as_deref().unwrap(), f.options()["name"].as_str().unwrap()))
    });
}

#[test]
fn opacity_planes() {
    let mut pods = Pods::new();
    common::check_all("texture", "opa", |f| {
        let o = f.options();
        let texture = entry_bytes(&mut pods, f, o["texture"].as_u64().unwrap() as usize);
        let image: Value = if o["form"] == "tif" {
            let mut tif = decode_tiff(&texture, o["name"].as_str().unwrap()).unwrap();
            apply_opacity_plane(&mut tif.image, f.bytes.as_deref());
            json!(tif)
        } else {
            let palette = game_palette(&mut pods, f, &o["palette"]);
            let options = DecodeRawTextureOptions { family: RawTextureFamily::Evo, cutout: false };
            let mut image: RgbaImage = decode_raw_texture(&texture, &palette, options).unwrap();
            apply_opacity_plane(&mut image, f.bytes.as_deref());
            json!(image)
        };
        Ok::<_, String>(image)
    });
}

#[test]
fn sky_gradients() {
    common::check_all("texture", "sky", |f| Ok::<_, String>(sky(f.bytes.as_deref())));
}

#[test]
fn level_fog_maps() {
    common::check_all("texture", "level-act", |f| Ok::<_, String>(json!({ "fog": build_fog_map(f.bytes.as_deref().unwrap()) })));
}

#[test]
fn encoder() {
    let mut pods = Pods::new();
    let metal = decode_act_palette(bundled_palette(BundledPaletteId::Metalcr2Mtm1)).unwrap();
    common::check_all("texture", "encode", |f| {
        let o = f.options();
        let fog = o["fog"].as_bool().unwrap();
        let bytes = f.bytes.as_deref().unwrap();
        if o["source"] == "raw" {
            let palette = game_palette(&mut pods, f, &o["palette"]);
            let image = decode_raw_texture(bytes, &palette, raw_options(o)).unwrap();
            encode_all(&image.rgba, image.width, image.height, &palette, fog)
        } else {
            let image = decode_tiff(bytes, o["name"].as_str().unwrap()).unwrap().image;
            encode_all(&image.rgba, image.width, image.height, &metal, fog)
        }
    });
}

#[test]
fn palette_ranking() {
    let mut pods = Pods::new();
    common::check_all("texture", "palette-candidates", |f| {
        let o = f.options();
        let (_, archive) = pod(&mut pods, f);
        let name = o["name"].as_str().unwrap();
        let entry = if o["useEntry"].as_bool().unwrap() { Some(&archive.entries[f.json["index"].as_u64().unwrap() as usize]) } else { None };
        let opts = &o["opts"];
        let options = PaletteCandidateOptions {
            origin: opts["origin"].as_str().map(str::to_string),
            automatic: opts["automatic"].as_bool(),
            kind: if opts["kind"] == "terrain" { PaletteTextureKind::Terrain } else { PaletteTextureKind::Model },
            track_palette: opts["trackPalette"].as_bool().unwrap_or(false),
        };
        Ok::<_, String>(json!({
            "stem": texture_stem(name),
            "rawSibling": find_texture_sibling(archive, name, ".RAW").map(|e| e.index),
            "actSibling": find_texture_sibling(archive, name, ".ACT").map(|e| e.index),
            "candidates": palette_candidates(archive, name, entry, &options),
        }))
    });
}
