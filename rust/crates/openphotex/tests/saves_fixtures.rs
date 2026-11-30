//! `mtm` saves (TRN, series, ghost, CPX, replay, saved game, player.pro, high scores) against the TypeScript
//! library's fixtures (scripts/rust-fixtures/saves.mjs). Each fixture's `options.op` says what runs: "parse" reads
//! the input and also writes the result back (`written` is the writer's digest), "write" runs the writer on
//! `options.input` and must give the TS writer's bytes (the fixture's .bin).
mod common;

use common::Fixture;
use openphotex::mtm::{cpx, ghost, high_scores, player_pro, replay, saved_game, series, trn};
use serde::Serialize;
use serde::de::DeserializeOwned;
use serde_json::{Value, json};
use std::collections::BTreeSet;

const GROUP: &str = "saves";
const FORMATS: [&str; 8] = ["saved-game", "high-scores", "player-pro", "series", "ghost", "replay", "trn", "cpx"];

/// A Rust error as the fixture names it: the message must be the TS one; the result is the TS error's name.
fn err(f: &Fixture, message: String) -> String {
    match f.error() {
        Some(name) => {
            assert_eq!(Some(message.as_str()), f.json["message"].as_str(), "{}: different message", f.name());
            name.to_string()
        }
        None => message,
    }
}

fn digest_bytes(bytes: &[u8]) -> Value {
    json!({ "sha256": common::hex(bytes), "length": bytes.len() })
}

/// What `digest` in saves.mjs records for a writer's output.
fn digest(out: Result<Vec<u8>, String>) -> Value {
    match out {
        Ok(b) => digest_bytes(&b),
        Err(m) => json!({ "error": m }),
    }
}

fn input<T: DeserializeOwned>(f: &Fixture) -> T {
    serde_json::from_value(f.options()["input"].clone()).unwrap_or_else(|e| panic!("{}: input: {e}", f.name()))
}

/// A writer's fixture: its output must be the .bin byte for byte; the value is its digest.
fn written(f: &Fixture, out: Result<Vec<u8>, String>) -> Result<Value, String> {
    let out = out.map_err(|m| err(f, m))?;
    assert_eq!(Some(&out), f.bytes.as_ref(), "{}: the writer's bytes differ", f.name());
    Ok(digest_bytes(&out))
}

fn text(s: Result<String, String>) -> Result<Vec<u8>, String> {
    s.map(String::into_bytes)
}

/// `{ parsed, written }`.
fn parsed<T: Serialize>(value: Option<&T>, write: impl FnOnce(&T) -> Result<Vec<u8>, String>) -> Value {
    json!({ "parsed": value, "written": value.map(|v| digest(write(v))) })
}

/// The bytes a fixture reads: its input, after `skipLines` "\n"-ended lines.
fn bytes(f: &Fixture) -> &[u8] {
    let mut b = f.bytes.as_deref().unwrap();
    for _ in 0..f.options()["skipLines"].as_u64().unwrap_or(0) {
        b = &b[b.iter().position(|&c| c == b'\n').unwrap() + 1..];
    }
    b
}

fn op(f: &Fixture) -> &str {
    f.options()["op"].as_str().unwrap()
}

fn run_trn(f: &Fixture) -> Result<Value, String> {
    match op(f) {
        "parse" => Ok(parsed(trn::parse_trn(bytes(f)).as_ref(), |t| Ok(trn::write_trn(t).into_bytes()))),
        "write" => written(f, Ok(trn::write_trn(&input(f)).into_bytes())),
        o => panic!("{o}"),
    }
}

fn run_series(f: &Fixture) -> Result<Value, String> {
    match op(f) {
        "parse" => {
            let s = series::parse_series(bytes(f)).map_err(|m| err(f, m))?;
            Ok(parsed(Some(&s), |s| text(series::write_series(s))))
        }
        "write" => written(f, text(series::write_series(&input(f)))),
        o => panic!("{o}"),
    }
}

fn run_ghost(f: &Fixture) -> Result<Value, String> {
    match op(f) {
        "parse" => {
            let g = ghost::parse_ghost(bytes(f)).map_err(|m| err(f, m))?;
            Ok(parsed(Some(&g), |g| text(ghost::write_ghost(g))))
        }
        "write" => written(f, text(ghost::write_ghost(&input(f)))),
        o => panic!("{o}"),
    }
}

fn cpx_input(c: &cpx::Cpx) -> Option<cpx::CpxWriteInput> {
    let walls = c.walls.as_ref().map(|w| {
        w.iter()
            .map(|w| cpx::CpxWriteWall {
                name: w.name.clone(),
                first: w.first,
                count: w.count,
                side: w.side,
                flags: w.flags,
                thickness: w.thickness,
                height: w.height,
            })
            .collect()
    });
    let courses = c.courses.as_ref().map(|c| {
        c.iter().map(|c| cpx::CpxWriteCourse { course: c.course, flags: c.flags, then_course: c.then_course }).collect()
    });
    Some(cpx::CpxWriteInput { rule: c.rule.clone()?, boxes: c.boxes.clone()?, walls, points: c.points.clone(), courses })
}

fn run_cpx(f: &Fixture) -> Result<Value, String> {
    match op(f) {
        "parse" => {
            let b = bytes(f);
            let c = cpx::read_cpx(b);
            let back = cpx_input(&c);
            let value = json!({ "parsed": c, "written": back.map(|i| digest(cpx::write_cpx(&i))) });
            // A file Traxx wrote reads and writes back byte for byte.
            if f.name().contains("cpx-traxx-") {
                assert_eq!(cpx::write_cpx(&cpx_input(&c).unwrap()).unwrap(), b, "{}: round trip", f.name());
            }
            assert_eq!(cpx::is_cpx(b), b.starts_with(b"MCPX"));
            Ok(value)
        }
        "write" => written(f, cpx::write_cpx(&input(f))),
        o => panic!("{o}"),
    }
}

fn run_replay(f: &Fixture) -> Result<Value, String> {
    match op(f) {
        "parse" => Ok(parsed(replay::parse_mtm_replay(bytes(f)).as_ref(), |r| Ok(replay::write_mtm_replay(r).into_bytes()))),
        "write" => written(f, Ok(replay::write_mtm_replay(&input(f)).into_bytes())),
        "penalties-at" => {
            let list: Vec<replay::MtmReplayPenalty> = serde_json::from_value(f.options()["penalties"].clone()).unwrap();
            let at = replay::replay_penalties_at(&list, f.options()["time"].as_f64().unwrap());
            let map: serde_json::Map<String, Value> = at.into_iter().map(|(k, v)| ((k as i64).to_string(), json!(v))).collect();
            Ok(Value::Object(map))
        }
        o => panic!("{o}"),
    }
}

fn run_saved_game(f: &Fixture) -> Result<Value, String> {
    match op(f) {
        "parse" => {
            let g = saved_game::parse_mtm2_saved_game(bytes(f)).map_err(|m| err(f, m))?;
            Ok(parsed(Some(&g), saved_game::write_mtm2_saved_game))
        }
        "write" => written(f, saved_game::write_mtm2_saved_game(&input(f))),
        o => panic!("{o}"),
    }
}

#[derive(serde::Deserialize)]
struct ProInput {
    selected: Option<f64>,
    drivers: Vec<player_pro::MtmDriver>,
}

fn run_player_pro(f: &Fixture) -> Result<Value, String> {
    match op(f) {
        "parse" => Ok(parsed(player_pro::parse_mtm_player_pro(bytes(f)).as_ref(), |p| {
            Ok(player_pro::write_mtm_player_pro(Some(p.selected), &p.drivers).into_bytes())
        })),
        "write" => {
            let p: ProInput = input(f);
            written(f, Ok(player_pro::write_mtm_player_pro(p.selected, &p.drivers).into_bytes()))
        }
        "new-driver" => {
            let o = f.options();
            let s = |k: &str| o[k].as_str().unwrap().to_string();
            Ok(serde_json::to_value(player_pro::new_mtm_driver(&s("name"), &s("truck"), &s("track"))).unwrap())
        }
        o => panic!("{o}"),
    }
}

fn run_high_scores(f: &Fixture) -> Result<Value, String> {
    match op(f) {
        "parse" => {
            let h = high_scores::parse_mtm_high_scores(bytes(f));
            Ok(parsed(h.as_ref(), |h| Ok(high_scores::write_mtm_high_scores(h))))
        }
        "write" => {
            let tracks: Vec<high_scores::MtmHighScoreTrack> = input(f);
            written(f, Ok(high_scores::write_mtm_high_scores(&tracks)))
        }
        "encipher" => Ok(json!(high_scores::encipher_high_scores(bytes(f)))),
        "decipher" => Ok(json!(high_scores::decipher_high_scores(bytes(f)))),
        o => panic!("{o}"),
    }
}

fn runner(format: &str) -> fn(&Fixture) -> Result<Value, String> {
    match format {
        "trn" => run_trn,
        "series" => run_series,
        "ghost" => run_ghost,
        "cpx" => run_cpx,
        "replay" => run_replay,
        "saved-game" => run_saved_game,
        "player-pro" => run_player_pro,
        "high-scores" => run_high_scores,
        _ => unreachable!(),
    }
}

/// The format a kind belongs to: the kind itself (game fixtures) or its prefix (`<format>-<case>`).
fn format_of(kind: &str) -> &'static str {
    FORMATS
        .into_iter()
        .find(|f| kind == *f || kind.starts_with(&format!("{f}-")))
        .unwrap_or_else(|| panic!("unknown kind {kind}"))
}

#[test]
fn saves() {
    let mut list = Vec::new();
    common::walk(&common::fixtures().join("synthetic").join(GROUP), &mut list);
    let mut kinds: BTreeSet<String> = list
        .iter()
        .map(|p| {
            let json: Value = serde_json::from_str(&std::fs::read_to_string(p).unwrap()).unwrap();
            json["kind"].as_str().unwrap().to_string()
        })
        .collect();
    kinds.extend(FORMATS.iter().map(|f| f.to_string()));
    let mut total = 0;
    for kind in &kinds {
        total += common::check_all(GROUP, kind, runner(format_of(kind)));
    }
    assert!(total >= 150, "only {total} fixtures");
}
