//! Shared by the MTM2 simulation tests (ports of OpenPhotex test/sim-mtm2-*.test.ts): hull points, flat worlds and
//! closeness checks.
#![allow(dead_code)]

use openphotex_sim::mtm2::*;

pub type T3 = [f64; 3];

/// The TS tests' generator, `(seed * 1103515245 + 12345) >>> 0`, in JavaScript's doubles.
pub fn js_lcg(seed: u32) -> u32 {
    (seed as f64 * 1103515245.0 + 12345.0).rem_euclid(4294967296.0) as u32
}

#[track_caller]
pub fn near(a: f64, b: f64, eps: f64) {
    assert!((a - b).abs() <= eps, "{a} != {b}");
}

#[track_caller]
pub fn near_vec(a: &[f64], b: &[f64], eps: f64) {
    for i in 0..b.len() {
        near(a[i], b[i], eps);
    }
}

/// The tests' box of 12 hull points: x ±3.67, y 0, 2.56, -1, z ±9.2.
pub fn scrape_points() -> Vec<T3> {
    let mut out = Vec::new();
    for z in [9.2, -9.2] {
        for x in [-3.67, 3.67] {
            for y in [0.0, 2.56, -1.0] {
                out.push([x, y, z]);
            }
        }
    }
    out
}

/// BIGFOOT's hull points in the TRK's order (front bottom, front top, roof, rear top, rear bottom).
pub const TRK_HULL: [T3; 12] = [
    [-3.67, 0.0, 9.2], [3.67, 0.0, 9.2], [-3.67, 2.56, 9.2], [3.67, 2.56, 9.2],
    [-2.61, 5.23, 1.89], [2.61, 5.23, 1.89], [-2.14, 5.23, -0.8], [2.1, 5.23, -0.8],
    [-3.67, 2.82, -9.2], [3.67, 2.82, -9.2], [-3.67, 0.0, -9.2], [3.67, 0.0, -9.2],
];

pub fn params_with(points: &[T3]) -> Mtm2TruckParams {
    create_truck_params(
        &Mtm2TruckGeometry { scrape_points: Some(points.to_vec()), ..Default::default() },
        &Mtm2TruckSetup { difficulty: Some(difficulty::INTERMEDIATE), ..Default::default() },
    )
}

pub fn flat_terrain(step: u8) -> Mtm2Terrain {
    create_terrain_256(vec![step; 65536], None).unwrap()
}

/// Flat terrain at `2 * step` ft, no surface map, clear weather, no water, MTM2's rules.
pub fn flat_ground(step: u8) -> TerrainGround {
    create_terrain_ground(flat_terrain(step), None, 0, None, &MTM2_RULES)
}

pub fn ground_of(terrain: Mtm2Terrain) -> TerrainGround {
    create_terrain_ground(terrain, None, 0, None, &MTM2_RULES)
}

pub fn ctx(ground: &dyn Mtm2Ground, human: bool) -> StepContext<'_> {
    StepContext::new(ground, human, difficulty::INTERMEDIATE, false)
}

pub fn finite(s: &Mtm2TruckState) -> bool {
    s.pos.iter().chain(&s.bvel).chain(&s.euler).chain(&s.rates).chain([&s.rpm]).all(|v| v.is_finite())
}

/// A ground for tests that only reads a weather and water levels.
pub struct MockGround {
    pub weather: i32,
    pub water: Option<f64>,
    pub water_at: Option<f64>,
}

impl Mtm2Ground for MockGround {
    fn height(&self, _x: f64, _z: f64) -> f64 {
        0.0
    }
    fn normal(&self, _x: f64, _z: f64, out: &mut [f64; 3]) {
        *out = [0.0, 1.0, 0.0];
    }
    fn surface(&self, _x: f64, _y: f64, _z: f64) -> i32 {
        200
    }
    fn water_level_ft(&self) -> Option<f64> {
        self.water
    }
    fn water_level_at(&self, _x: f64, _z: f64) -> Option<f64> {
        if self.water_at.is_some() { self.water_at } else { self.water }
    }
    fn weather(&self) -> i32 {
        self.weather
    }
    fn ramps(&self) -> &[SimRamp] {
        &[]
    }
    fn rules(&self) -> Option<&Mtm2Rules> {
        None
    }
}
