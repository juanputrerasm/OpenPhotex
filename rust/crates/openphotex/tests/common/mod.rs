//! Shared by the conformance tests: where the fixtures are, reading the game data they came from, and comparing a
//! Rust value with the TypeScript library's JSON.
#![allow(dead_code)]

use serde::Serialize;
use serde_json::Value;
use sha2::{Digest, Sha256};
use std::collections::HashMap;
use std::path::{Path, PathBuf};

pub fn fixtures() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures")
}

pub fn games_base() -> PathBuf {
    std::env::var_os("OPENPHOTEX_GAMES")
        .map(PathBuf::from)
        .unwrap_or_else(|| Path::new(&std::env::var_os("HOME").unwrap_or_default()).join("games"))
}

pub fn hex(bytes: &[u8]) -> String {
    Sha256::digest(bytes).iter().map(|b| format!("{b:02x}")).collect()
}

pub fn walk(dir: &Path, out: &mut Vec<PathBuf>) {
    let Ok(read) = std::fs::read_dir(dir) else { return };
    let mut list: Vec<_> = read.flatten().map(|e| e.path()).collect();
    list.sort();
    for path in list {
        if path.is_dir() {
            walk(&path, out);
        } else if path.extension().is_some_and(|x| x == "json") {
            out.push(path);
        }
    }
}

/// A fixture written by `scripts/rust-fixtures.mjs` `ctx.fixture` or `ctx.synthetic`.
pub struct Fixture {
    pub path: PathBuf,
    pub json: Value,
    /// The input bytes (a POD entry, a loose file or a synthetic `.bin`); `None` for a synthetic case with none.
    pub bytes: Option<Vec<u8>>,
}

impl Fixture {
    pub fn options(&self) -> &Value {
        &self.json["options"]
    }
    /// The TS result, or `None` when the TS threw (see `error`).
    pub fn result(&self) -> Option<&Value> {
        self.json.get("result")
    }
    /// The TS error code (`error.code`, else its name), when it threw.
    pub fn error(&self) -> Option<&str> {
        self.json.get("error").and_then(Value::as_str)
    }
    pub fn name(&self) -> String {
        self.path.display().to_string()
    }
}

/// Every fixture of `kind` from the game data (`fixtures/games/<kind>/`) whose source is present, then every
/// synthetic one of `group` whose `kind` matches. Panics when the input changed since the fixture was written.
pub fn load(group: &str, kind: &str) -> Vec<Fixture> {
    let mut out = Vec::new();
    let mut list = Vec::new();
    walk(&fixtures().join("synthetic").join(group), &mut list);
    for path in list {
        let json: Value = serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap();
        if json["kind"] != kind {
            continue;
        }
        let bytes = json["file"].as_str().map(|f| std::fs::read(fixtures().join("synthetic").join(f)).unwrap());
        out.push(Fixture { path, json, bytes });
    }
    let mut list = Vec::new();
    walk(&fixtures().join("games").join(kind), &mut list);
    let base = games_base();
    // Each POD read and parsed once.
    let mut pods: HashMap<String, Option<(Vec<u8>, openphotex::pod::PodArchive)>> = HashMap::new();
    for path in list {
        let json: Value = serde_json::from_str(&std::fs::read_to_string(&path).unwrap()).unwrap();
        let bytes = if let Some(pod) = json["pod"].as_str() {
            let loaded = pods.entry(pod.to_string()).or_insert_with(|| {
                let data = std::fs::read(base.join(pod)).ok()?;
                let archive = openphotex::pod::parse_pod(&data).ok()?;
                Some((data, archive))
            });
            let Some((data, archive)) = loaded else { continue };
            let entry = match json["index"].as_u64() {
                Some(i) => &archive.entries[i as usize],
                None => archive.entries.iter().find(|e| e.name == json["entry"].as_str().unwrap()).unwrap(),
            };
            openphotex::pod::read_pod_entry(data, entry.offset, entry.length).unwrap().to_vec()
        } else if let Some(file) = json["file"].as_str() {
            match std::fs::read(base.join(file)) {
                Ok(b) => b,
                Err(_) => continue,
            }
        } else {
            continue;
        };
        assert_eq!(json["sha256"].as_str(), Some(hex(&bytes).as_str()), "{}: input changed", path.display());
        out.push(Fixture { path, json, bytes: Some(bytes) });
    }
    out
}

/// Check every fixture of `kind`: `run` decodes the input (with the fixture's options) and returns the Rust value,
/// or `Err(code)` when it fails. A TS error must be a Rust error with the same code; a TS result must match the
/// Rust value (`assert_matches`). Returns how many fixtures ran.
pub fn check_all<T: Serialize>(group: &str, kind: &str, mut run: impl FnMut(&Fixture) -> Result<T, String>) -> usize {
    let list = load(group, kind);
    for f in &list {
        match (run(f), f.error()) {
            (Ok(value), None) => assert_matches(&value, f.result().unwrap(), &f.name()),
            (Err(code), Some(ts)) => assert_eq!(code, ts, "{}: different error", f.name()),
            (Ok(_), Some(ts)) => panic!("{}: TS threw {ts} ({}), Rust decoded it", f.name(), f.json["message"]),
            (Err(code), None) => panic!("{}: Rust failed with {code}, TS decoded it", f.name()),
        }
    }
    eprintln!("{kind}: {} fixtures checked", list.len());
    list.len()
}

/// `rust` (serialized) must equal `ts`. Numbers agree within `close` (the port follows retail MTM2 and OpenMTM2's
/// behaviour, not JavaScript's floating point bit for bit); integers and text must be equal. A missing key equals
/// `null`. A TS integer typed array (`{ "$bytes": { type, length, sha256 } }`) equals a Rust array with the same
/// little-endian bytes; a float one (`{ "$floats": { length, step, values } }`) equals a Rust array whose sampled
/// values are `close`.
/// Panics naming the first path that differs.
pub fn assert_matches<T: Serialize + ?Sized>(rust: &T, ts: &Value, what: &str) {
    let rust = serde_json::to_value(rust).unwrap();
    if let Err(path) = compare(&rust, ts, String::from("$")) {
        panic!("{what}: differs at {path}\n rust {}\n ts   {}", short(at(&rust, &path)), short(at(ts, &path)));
    }
}

fn short(v: Option<&Value>) -> String {
    let s = v.map(|v| v.to_string()).unwrap_or_else(|| "(missing)".into());
    if s.len() > 400 { format!("{}...", &s[..400]) } else { s }
}

fn at<'a>(mut v: &'a Value, path: &str) -> Option<&'a Value> {
    for part in path.split(['.', '[']).skip(1) {
        let part = part.trim_end_matches(']');
        v = match part.parse::<usize>() {
            Ok(i) if v.is_array() => v.get(i)?,
            _ => v.get(part)?,
        };
    }
    Some(v)
}

fn compare(rust: &Value, ts: &Value, path: String) -> Result<(), String> {
    match (rust, ts) {
        (Value::Number(a), Value::Number(b)) => {
            if close(a.as_f64().unwrap(), b.as_f64().unwrap()) { Ok(()) } else { Err(path) }
        }
        // JSON has no NaN or infinity: both sides write null.
        (Value::Array(a), Value::Object(o)) if o.contains_key("$floats") => {
            let spec = &o["$floats"];
            if spec["length"].as_u64() != Some(a.len() as u64) {
                return Err(format!("{path}.length"));
            }
            let step = spec["step"].as_u64().unwrap_or(1).max(1) as usize;
            for (k, ts) in spec["values"].as_array().unwrap().iter().enumerate() {
                let rust = &a[k * step];
                let ok = match (rust.as_f64(), ts.as_f64()) {
                    (Some(x), Some(y)) => close(x, y),
                    (None, None) => true,
                    _ => false,
                };
                if !ok {
                    return Err(format!("{path}[{}]", k * step));
                }
            }
            Ok(())
        }
        (Value::Array(a), Value::Object(o)) if o.contains_key("$bytes") => {
            let spec = &o["$bytes"];
            let bytes = typed_bytes(a, spec["type"].as_str().unwrap_or("Uint8Array")).ok_or_else(|| path.clone())?;
            let len_ok = spec["length"].as_u64() == Some(a.len() as u64);
            if len_ok && spec["sha256"].as_str() == Some(hex(&bytes).as_str()) { Ok(()) } else { Err(path) }
        }
        (Value::Array(a), Value::Array(b)) => {
            if a.len() != b.len() {
                return Err(format!("{path}.length"));
            }
            for (i, (x, y)) in a.iter().zip(b).enumerate() {
                compare(x, y, format!("{path}[{i}]"))?;
            }
            Ok(())
        }
        (Value::Object(a), Value::Object(b)) => {
            for key in a.keys().chain(b.keys()) {
                let (x, y) = (a.get(key).unwrap_or(&Value::Null), b.get(key).unwrap_or(&Value::Null));
                compare(x, y, format!("{path}.{key}"))?;
            }
            Ok(())
        }
        (a, b) if a == b => Ok(()),
        _ => Err(path),
    }
}

/// Equal within 1e-5 relative or 1e-6 absolute: f32 against f64 arithmetic, a different but equivalent order.
pub fn close(a: f64, b: f64) -> bool {
    a == b || (a - b).abs() <= 1e-6_f64.max(1e-5 * a.abs().max(b.abs()))
}

/// The little-endian bytes of `numbers` as the TS typed array `kind` holds them.
fn typed_bytes(numbers: &[Value], kind: &str) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    for n in numbers {
        let v = n.as_f64()?;
        match kind {
            "Uint8Array" | "Uint8ClampedArray" | "Buffer" => out.push(v as u8),
            "Int8Array" => out.push(v as i8 as u8),
            "Uint16Array" => out.extend((v as u16).to_le_bytes()),
            "Int16Array" => out.extend((v as i16).to_le_bytes()),
            "Uint32Array" => out.extend((v as u32).to_le_bytes()),
            "Int32Array" => out.extend((v as i32).to_le_bytes()),
            "Float32Array" => out.extend((v as f32).to_le_bytes()),
            "Float64Array" => out.extend(v.to_le_bytes()),
            _ => return None,
        }
    }
    Some(out)
}
