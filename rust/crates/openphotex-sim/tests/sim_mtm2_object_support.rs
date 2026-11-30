//! Port of test/sim-mtm2-object-support.test.ts: water under a tire (truck/object_support.rs): the game's in-water
//! rule for the sounds (retail 0x41bbd0), and the host choice `dry_on_objects` (not the game's) that keeps a tire held
//! up by an object off the terrain's water.

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::mtm2::*;

/// Flat ground, cement everywhere (100), with the track's water at `level`.
fn ground(level: Option<f64>) -> TerrainGround {
    let terrain = create_terrain_256(vec![50; 65536], level).unwrap();
    let surfaces = create_surface_map(vec![0; 65536], vec![100], 256).unwrap();
    create_terrain_ground(terrain, Some(surfaces), 0, level, &MTM2_RULES)
}

#[test]
fn a_tire_held_up_by_an_object_reads_default_for_water_and_deep_water_and_keeps_any_other_value() {
    assert_eq!(OBJECT_DRY_SURFACE, 0);
    assert_eq!(object_surface_value(1300), 0);
    assert_eq!(object_surface_value(300), 0);
    assert_eq!(object_surface_value(304), 0);
    for v in [100, 800, 1100, 1400, 0, -1, -2] {
        assert_eq!(object_surface_value(v), v);
    }
}

#[test]
fn what_holds_a_tire_up_anything_but_the_terrain_or_a_ramp_over_the_point() {
    let mut g = ground(None);
    for src in [0, 2, 3, 4] {
        assert!(tire_on_object(Some(src), g.ramps(), 100.0, 100.0), "source {src}");
    }
    assert!(!tire_on_object(Some(1), g.ramps(), 100.0, 100.0));
    assert!(!tire_on_object(None, g.ramps(), 100.0, 100.0));
    let src = RampSource { position_ft: Some([100.0, 10.0, 100.0]), size_ft: Some([40.0, 20.0, 4.0]), ..Default::default() };
    g.ramps.push(create_ramp(&src, None).unwrap());
    assert!(tire_on_object(Some(1), g.ramps(), 100.0, 100.0));
    assert!(!tire_on_object(Some(1), g.ramps(), 1000.0, 1000.0));
}

#[test]
fn step_truck_with_dry_on_objects_a_tire_on_an_object_over_water_grips_as_default() {
    let g = ground(Some(1000.0));
    let params = params_with(&scrape_points());
    let run = |dry_on_objects: bool, source: i32| {
        let mut s = create_truck_state(&[4000.0, 108.0, 4000.0], 0.0, gear::FIRST, Some(&params));
        for t in s.tires.iter_mut() {
            t.on_ground = true;
            t.support_source = Some(source);
        }
        let c = StepContext { dry_on_objects, ..ctx(&g, true) };
        step_truck(&mut s, &params, &c, 1.0 / 60.0);
        s.tires.map(|t| t.surface)
    };
    assert_eq!(run(false, 2), [1300; 4]);
    assert_eq!(run(true, 1), [1300; 4]);
    assert_eq!(run(true, 2), [0; 4]);
    assert_eq!(run(true, 3), [0; 4]);
}

#[test]
fn in_water_for_the_sounds_a_hub_under_the_level_at_the_hub_or_a_tire_on_the_ground_on_water_never_in_snow() {
    let params = params_with(&scrape_points());
    let mut s = create_truck_state(&[4000.0, 100.0, 4000.0], 0.0, gear::FIRST, Some(&params));
    for t in s.tires.iter_mut() {
        t.hub = [0.0, -2.0, 0.0];
        t.on_ground = true;
        t.surface = 100;
    }
    let at = |level: Option<f64>| MockGround { weather: 0, water: level, water_at: None };
    assert!(!in_water_for_sound(&s, &at(Some(90.0)), 0));
    assert!(!in_water_for_sound(&s, &at(None), 0));
    assert!(in_water_for_sound(&s, &at(Some(99.0)), 0));
    assert!(!in_water_for_sound(&s, &at(Some(97.0)), 0));
    assert!(!in_water_for_sound(&s, &at(Some(99.0)), 5));
    assert!(in_water_for_sound(&s, &MockGround { weather: 0, water: Some(50.0), water_at: Some(99.0) }, 0));
    assert!(!in_water_for_sound(&s, &MockGround { weather: 0, water: Some(99.0), water_at: Some(50.0) }, 0));
    s.tires[2].surface = 1300;
    assert!(in_water_for_sound(&s, &at(None), 0));
    s.tires[2].on_ground = false;
    assert!(!in_water_for_sound(&s, &at(None), 0));
    s.tires[1].surface = 300;
    assert!(in_water_for_sound(&s, &at(None), 0));
    s.tires[1].surface = 0;
    assert!(!in_water_for_sound(&s, &at(None), 0));
}
