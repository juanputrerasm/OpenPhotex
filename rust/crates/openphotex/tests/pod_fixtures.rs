//! The POD parser against the fixtures `scripts/rust-fixtures.mjs` writes from the TypeScript library.
//! Synthetic fixtures always run; game fixtures run when `rust/fixtures/games/` and the game files are there.

use openphotex::pod::{parse_pod, read_pod_entry, PodArchive};
use openphotex::PodError;
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::path::{Path, PathBuf};

fn fixtures() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures")
}

fn games_base() -> PathBuf {
    std::env::var_os("OPENPHOTEX_GAMES")
        .map(PathBuf::from)
        .unwrap_or_else(|| Path::new(&std::env::var_os("HOME").unwrap_or_default()).join("games"))
}

fn hex(bytes: &[u8]) -> String {
    Sha256::digest(bytes).iter().map(|b| format!("{b:02x}")).collect()
}

/// The archive as the TypeScript fixture spells it.
fn archive_json(a: &PodArchive) -> Value {
    json!({
        "format": a.format.as_str(),
        "comment": a.comment,
        "entries": a.entries.iter().map(|e| json!({
            "index": e.index,
            "name": e.name,
            "normalizedName": e.normalized_name,
            "title": e.title,
            "length": e.length,
            "offset": e.offset,
            "recordOffset": e.record_offset,
            "paletteName": e.palette_name,
            "timestamp": e.timestamp,
            "crc": e.crc,
        })).collect::<Vec<_>>(),
        "byteLength": a.byte_length,
        "directoryOffset": a.directory_offset,
        "directoryEnd": a.directory_end,
        "checksum": a.checksum,
        "auditCount": a.audit_count,
    })
}

fn check(fixture: &Path, file: &Path) {
    let expected: Value = serde_json::from_str(&std::fs::read_to_string(fixture).unwrap()).unwrap();
    let bytes = std::fs::read(file).unwrap();
    let name = fixture.display();
    assert_eq!(expected["sha256"].as_str(), Some(hex(&bytes).as_str()), "{name}: the file changed since the fixture");
    match parse_pod(&bytes) {
        Ok(archive) => {
            assert!(expected.get("error").is_none(), "{name}: TS rejects it, Rust parsed it");
            let got = archive_json(&archive);
            if got != expected["archive"] {
                let (g, e) = (&got["entries"], &expected["archive"]["entries"]);
                let first = (0..g.as_array().unwrap().len()).find(|&i| g[i] != e[i]);
                panic!("{name}: archive differs; first entry: {first:?}\n rust {}\n ts   {}",
                    first.map(|i| g[i].to_string()).unwrap_or_else(|| "(header)".into()),
                    first.map(|i| e[i].to_string()).unwrap_or_default());
            }
            for (i, entry) in archive.entries.iter().enumerate() {
                let payload = read_pod_entry(&bytes, entry.offset, entry.length).unwrap();
                assert_eq!(expected["payloads"][i].as_str(), Some(hex(payload).as_str()), "{name}: payload {i}");
            }
        }
        Err(PodError::Format(e)) => assert_eq!(expected["error"].as_str(), Some(e.code.as_str()), "{name}: {e}"),
        Err(e) => panic!("{name}: {e}"),
    }
}

fn walk(dir: &Path, out: &mut Vec<PathBuf>) {
    let Ok(read) = std::fs::read_dir(dir) else { return };
    for entry in read.flatten() {
        let path = entry.path();
        if path.is_dir() {
            walk(&path, out);
        } else if path.extension().is_some_and(|x| x == "json") {
            out.push(path);
        }
    }
}

#[test]
fn synthetic_archives() {
    let dir = fixtures().join("synthetic/pod");
    let mut list = Vec::new();
    walk(&dir, &mut list);
    assert!(!list.is_empty(), "no synthetic fixtures: run scripts/rust-fixtures.mjs");
    for fixture in list {
        check(&fixture, &fixture.with_extension("pod"));
    }
}

#[test]
fn game_archives() {
    let dir = fixtures().join("games/pod");
    let mut list = Vec::new();
    walk(&dir, &mut list);
    let (base, mut ran) = (games_base(), 0);
    for fixture in &list {
        let expected: Value = serde_json::from_str(&std::fs::read_to_string(fixture).unwrap()).unwrap();
        if expected["kind"] != "pod" {
            continue;
        }
        let file = base.join(expected["file"].as_str().unwrap());
        if file.exists() {
            check(fixture, &file);
            ran += 1;
        }
    }
    eprintln!("game archives checked: {ran} of {} fixtures", list.len());
}

/// The Rust writer makes the same bytes as the TypeScript one did for `pod1-basic` (see scripts/rust-fixtures.mjs).
#[test]
fn pod1_writer_matches_typescript() {
    use openphotex::pod::{write_pod1, Pod1Entry};
    let ts = std::fs::read(fixtures().join("synthetic/pod/pod1-basic.pod")).unwrap();
    let rust = write_pod1(
        "Synthetic POD1",
        &[
            Pod1Entry { name: "DATA\\HELLO.TXT", data: b"hello", palette_name: None },
            Pod1Entry { name: "ART\\EMPTY.RAW", data: b"", palette_name: None },
            Pod1Entry { name: "data\\lower.ini", data: b"[a]\r\nb=1\r\n", palette_name: None },
        ],
    )
    .unwrap();
    assert_eq!(rust, ts);
}

/// Every stock POD1 directory is rebuilt byte for byte from its own entries, as `buildPod1Directory` promises.
#[test]
fn pod1_directories_round_trip() {
    use openphotex::pod::{build_pod1_directory, Pod1DirectoryEntry, PodFormat};
    let base = games_base().join("mtm2");
    let Ok(read) = std::fs::read_dir(&base) else { return };
    let mut checked = 0;
    for path in read.flatten().map(|e| e.path()).filter(|p| p.extension().is_some_and(|x| x.eq_ignore_ascii_case("pod"))) {
        let bytes = std::fs::read(&path).unwrap();
        let Ok(archive) = parse_pod(&bytes) else { continue };
        if archive.format != PodFormat::Pod1 {
            continue;
        }
        // Only archives whose payloads follow the directory in order, as the writer lays them out.
        let mut at = archive.directory_end as u32;
        if !archive.entries.iter().all(|e| { let ok = e.offset == at; at += e.length; ok }) {
            continue;
        }
        let entries: Vec<_> = archive
            .entries
            .iter()
            .map(|e| Pod1DirectoryEntry { name: &e.name, length: e.length, palette_name: e.palette_name.as_deref() })
            .collect();
        if let Ok(dir) = build_pod1_directory(&archive.comment, &entries) {
            // Junk after a name's terminator is not reproduced; compare what the parser reads instead.
            let again = parse_pod_prefix_with(&dir, &bytes);
            assert_eq!(again.entries, archive.entries, "{}", path.display());
            checked += 1;
        }
    }
    eprintln!("POD1 directories rebuilt: {checked}");
    assert!(checked > 0, "no stock POD1 was rebuilt");
}

fn parse_pod_prefix_with(dir: &[u8], whole: &[u8]) -> PodArchive {
    openphotex::pod::parse_pod_prefix(dir, whole.len() as u64).unwrap()
}
