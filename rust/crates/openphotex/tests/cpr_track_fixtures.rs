//! CART Precision Racing's track layer and car models (`cpr::track`, `cpr::road`, `cpr::cmd`) against the
//! TypeScript library's fixtures (scripts/rust-fixtures/cpr-track.mjs). Synthetic kinds are "<handler>--<case>",
//! game kinds "cpr-<handler>". A TS error is matched by its message.
mod common;

use common::Fixture;
use openphotex::cpr::cmd::*;
use openphotex::cpr::road::*;
use openphotex::cpr::track::*;
use openphotex::truck::common::Vec3;
use serde_json::{json, Value};

const GROUP: &str = "cpr-track";

fn to_json<T: serde::Serialize>(v: T) -> Value {
    serde_json::to_value(v).unwrap()
}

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

#[test]
fn cpr_trk() {
    check("trk", Some("cpr-trk"), |f| {
        let Some(trk) = parse_cpr_trk(bytes(f)) else { return Ok(json!({ "trk": null })) };
        let s = &trk.surfaces;
        let visible: Vec<_> = s.iter().map(|x| { let (a, b) = cpr_visible_slots(x); json!({ "first": a, "last": b }) }).collect();
        let degenerate: Vec<Vec<bool>> = s.iter().map(|x| (0..19).map(|lane| is_degenerate_slot(x, lane)).collect()).collect();
        Ok(json!({
            "trk": to_json(&trk), "closed": cpr_track_is_closed(s), "pairs": cpr_segment_pairs(s), "visible": visible,
            "degenerate": degenerate, "road": to_json(build_cpr_road(s, None)), "roadCapped": to_json(build_cpr_road(s, Some(5))),
            "centreline": to_json(cpr_centreline(s)),
        }))
    });
}

#[test]
fn cpr_ttx() {
    check("ttx", Some("cpr-ttx"), |f| Ok(to_json(parse_cpr_ttx(bytes(f)))));
}

#[test]
fn cpr_cmd() {
    check("cmd", Some("cpr-cmd"), |f| {
        let model = parse_cpr_cmd(bytes(f), f.options()["name"].as_str().unwrap_or(""))?;
        let triangles: Vec<Vec<Vec<[usize; 3]>>> = model
            .parts
            .iter()
            .map(|part| {
                part.faces
                    .iter()
                    .map(|face| {
                        let pts: Vec<Vec3> = face
                            .corners
                            .iter()
                            .map(|c| {
                                let i = c.vertex_index * 3;
                                let g = |k: usize| part.vertices.get(i + k).copied().unwrap_or(f64::NAN);
                                Vec3 { x: g(0), y: g(1), z: g(2) }
                            })
                            .collect();
                        cmd_face_triangles(&pts)
                    })
                    .collect()
            })
            .collect();
        let wings = cmd_wing_packages(model.parts.iter().map(|p| p.name.as_str()));
        Ok(json!({ "model": to_json(&model), "triangles": triangles, "wings": to_json(wings) }))
    });
    check("faces", None, |f| {
        let cases: Vec<Vec<[usize; 3]>> = f.options()["input"]
            .as_array()
            .unwrap()
            .iter()
            .map(|pts| {
                let pts: Vec<Vec3> = pts
                    .as_array()
                    .unwrap()
                    .iter()
                    .map(|p| Vec3 { x: p["x"].as_f64().unwrap(), y: p["y"].as_f64().unwrap(), z: p["z"].as_f64().unwrap() })
                    .collect();
                cmd_face_triangles(&pts)
            })
            .collect();
        Ok(to_json(cases))
    });
    check("wings", None, |f| {
        let cases: Vec<_> = f.options()["input"]
            .as_array()
            .unwrap()
            .iter()
            .map(|names| cmd_wing_packages(names.as_array().unwrap().iter().map(|n| n.as_str().unwrap())))
            .collect();
        Ok(to_json(cases))
    });
}

#[test]
fn cpr_roles_and_texture_refs() {
    check("roles", None, |_| {
        Ok(to_json(
            [(0, 7), (3, 7), (5, 7), (0, 3)]
                .iter()
                .map(|&(s, c)| { let r = cpr_checkpoint_role(s, c); json!([r, is_cpr_pit_checkpoint(Some(r))]) })
                .collect::<Vec<_>>(),
        ))
    });
    check("texref", None, |_| {
        Ok(to_json(
            [0.0, 4103.0, 12295.0, -1.0, 65535.0, 1.9e10].iter().map(|&v| json!([cpr_texture_index(v), cpr_texture_slice(v), cpr_texture_u(v)])).collect::<Vec<_>>(),
        ))
    });
}
