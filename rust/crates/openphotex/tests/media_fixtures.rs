//! `model`, `truck`, `audio` and `video` against the TypeScript library's fixtures (scripts/rust-fixtures/media.mjs).
mod common;

use openphotex::audio::module::{mod_channels, parse_mod, render_mod, ModSong, RenderModOptions};
use openphotex::audio::probe::{audio_sample_rate, detect_audio_format};
use openphotex::model::bin::parse_bin;
use openphotex::model::coll_soup::bin_bytes_collision_soup;
use openphotex::truck::common::truck_manifest_lines;
use openphotex::truck::cpr_car::{is_cpr_car_lines, parse_cpr_car_lines};
use openphotex::truck::common::Vec3;
use openphotex::truck::mtm_trk::{mtm_trk_cockpit, parse_mtm_trk_lines};
use openphotex::truck::tr2::{mtm_hinge_point, mtm_part_pivot, mtm_part_zones, MtmPartBox, MtmTrkPart};
use openphotex::video::smk::open_smk;
use serde_json::{json, Value};
use sha2::{Digest, Sha256};

type Run = fn(&common::Fixture) -> Result<Value, String>;

fn bytes(f: &common::Fixture) -> &[u8] {
    f.bytes.as_deref().unwrap()
}

fn value<T: serde::Serialize>(v: T) -> Value {
    serde_json::to_value(v).unwrap()
}

/// Every synthetic kind in `synthetic` and the game kind `game`, each through `run`.
fn check(synthetic: &[&str], game: &str, run: Run) {
    for kind in synthetic {
        assert_eq!(common::check_all("media", kind, run), 1, "{kind}");
    }
    common::check_all("media", game, run);
}

fn refs(v: &[String]) -> Vec<&str> {
    v.iter().map(String::as_str).collect()
}

fn bin(f: &common::Fixture) -> Result<Value, String> {
    parse_bin(bytes(f)).map(value)
}

fn soup(f: &common::Fixture) -> Result<Value, String> {
    bin_bytes_collision_soup(bytes(f)).map(value)
}

fn lines(f: &common::Fixture) -> Result<Value, String> {
    let l = truck_manifest_lines(bytes(f));
    Ok(json!({ "lines": l, "isCprCar": is_cpr_car_lines(&l), "cockpit": mtm_trk_cockpit(&l) }))
}

fn trk(f: &common::Fixture) -> Result<Value, String> {
    parse_mtm_trk_lines(&truck_manifest_lines(bytes(f)), None).map(value)
}

fn car(f: &common::Fixture) -> Result<Value, String> {
    // A plain TS Error: the fixture records its name.
    parse_cpr_car_lines(&truck_manifest_lines(bytes(f))).map(value).map_err(|_| "Error".into())
}

fn probe(f: &common::Fixture) -> Result<Value, String> {
    Ok(json!({ "format": detect_audio_format(bytes(f)), "rate": audio_sample_rate(bytes(f)) }))
}

/// The plugin's `modSummary`: patterns as their count and one flat list of cells.
fn mod_summary(song: Option<ModSong>) -> Value {
    let Some(song) = song else { return Value::Null };
    let cells: Vec<u32> =
        song.patterns.iter().flatten().flat_map(|c| [c.sample, c.period, c.effect, c.param]).collect();
    let mut v = value(&song);
    v["patterns"] = json!(song.patterns.len());
    v["cells"] = json!(cells);
    v
}

fn module(f: &common::Fixture) -> Result<Value, String> {
    parse_mod(bytes(f)).map(mod_summary)
}

/// The plugin's `renderSummary`: the length and every 1009th frame of each channel.
fn render(f: &common::Fixture) -> Result<Value, String> {
    let Some(song) = parse_mod(bytes(f))? else { return Ok(Value::Null) };
    let o = f.options();
    let d = RenderModOptions::default();
    let options = RenderModOptions {
        sample_rate: o["sampleRate"].as_f64().unwrap_or(d.sample_rate),
        separation: o["separation"].as_f64().unwrap_or(d.separation),
        max_seconds: o["maxSeconds"].as_f64().unwrap_or(d.max_seconds),
    };
    let out = render_mod(&song, options);
    let pick = |a: &[f32]| a.iter().step_by(1009).copied().collect::<Vec<f32>>();
    Ok(json!({
        "sampleRate": out.sample_rate, "frames": out.left.len(), "loopStartFrame": out.loop_start_frame,
        "left": pick(&out.left), "right": pick(&out.right),
    }))
}

fn hex(h: Sha256) -> String {
    h.finalize().iter().map(|b| format!("{b:02x}")).collect()
}

/// The plugin's `smkSummary`: the film decoded to its end or its first error, as digests.
fn smk(f: &common::Fixture) -> Result<Value, String> {
    let mut d = open_smk(bytes(f)).map_err(|_| "Error".to_string())?;
    let (mut pixels, mut palettes) = (Sha256::new(), Sha256::new());
    let mut audio: Vec<(u32, Sha256, usize, usize)> = Vec::new();
    let mut changed = Vec::new();
    let (mut decoded, mut error) = (0, None);
    loop {
        let frame = match d.next() {
            Ok(Some(frame)) => frame,
            Ok(None) => break,
            Err(_) => {
                error = Some("Error");
                break;
            }
        };
        decoded += 1;
        pixels.update(frame.pixels);
        palettes.update(frame.palette);
        if frame.palette_changed {
            changed.push(frame.index);
        }
        for a in &frame.audio {
            let at = match audio.iter().position(|t| t.0 == a.track) {
                Some(at) => at,
                None => {
                    audio.push((a.track, Sha256::new(), 0, 0));
                    audio.len() - 1
                }
            };
            let t = &mut audio[at];
            for s in &a.samples {
                t.1.update(s.to_le_bytes());
            }
            t.2 += a.samples.len();
            t.3 += 1;
        }
    }
    let audio: Vec<Value> = audio
        .into_iter()
        .map(|(track, h, samples, chunks)| json!({ "track": track, "samples": samples, "chunks": chunks, "sha256": hex(h) }))
        .collect();
    Ok(json!({
        "info": d.info, "decoded": decoded, "error": error, "paletteChanged": changed,
        "pixels": hex(pixels), "palettes": hex(palettes), "audio": audio,
    }))
}

const BINS: [&str; 12] = [
    "bin-basic", "bin-cycle", "bin-unknown-op", "bin-past-end", "bin-facet-last", "bin-bad-vertices", "bin-one-based",
    "bin-zero-magnify", "bin-truncated", "bin-lwo", "bin-animated", "bin-short",
];
const TEXTS: [&str; 7] = ["trk-edge", "car-edge", "trk-mtm1", "empty", "trk-tr2", "trk-tr2-flags", "trk-flags"];

#[test]
fn bin_models() {
    check(&BINS, "bin", bin);
}

#[test]
fn bin_collision_soups() {
    let kinds: Vec<String> = BINS.iter().map(|k| format!("{k}-soup")).collect();
    check(&refs(&kinds), "coll-soup", soup);
}

#[test]
fn truck_manifests() {
    let with = |suffix: &str| TEXTS.iter().map(|k| format!("{k}-{suffix}")).collect::<Vec<_>>();
    check(&refs(&with("lines")), "truck-lines", lines);
    check(&refs(&with("trk")), "mtm-trk", trk);
    check(&refs(&with("car")), "cpr-car", car);
}

#[test]
fn tr2_parts() {
    let run: Run = |f| {
        let o = f.options();
        let part: MtmTrkPart = serde_json::from_value(o["part"].clone()).unwrap();
        let b: MtmPartBox = serde_json::from_value(o["box"].clone()).unwrap();
        let points: Vec<Vec3> = serde_json::from_value(o["points"].clone()).unwrap();
        let pivot = mtm_part_pivot(&part, &b);
        let turned = part.hinge.map(|h| points.iter().map(|p| mtm_hinge_point(*p, pivot, &h, o["angle"].as_f64())).collect::<Vec<_>>());
        Ok(json!({ "pivot": pivot, "zones": mtm_part_zones(&part, &b, &points), "turned": turned }))
    };
    for kind in ["tr2-part-defaults", "tr2-part-offset", "tr2-part-hinged", "tr2-part-half-way"] {
        assert_eq!(common::check_all("media", kind, run), 1, "{kind}");
    }
}

#[test]
fn audio_probe() {
    let kinds = ["probe-wav", "probe-wav-zero", "probe-ogg", "probe-opus", "probe-mp3", "probe-mp3-bad", "probe-none"];
    check(&kinds, "audio-probe", probe);
}

#[test]
fn modules() {
    check(&["mod-synthetic", "mod-truncated"], "mod", module);
    check(&["mod-render-synthetic", "mod-render-opts", "mod-render-flow"], "mod-render", render);
    let signatures = ["M.K.", "6CHN", "FLT8", "12CH", "00CH", "1CH", "xxxx"];
    common::check_all("media", "mod-channels", |_| Ok::<_, String>(signatures.map(mod_channels)));
}

#[test]
fn smacker() {
    check(&["smk-short", "smk-bad"], "smk", smk);
}
