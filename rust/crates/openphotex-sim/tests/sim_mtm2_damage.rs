//! Port of test/sim-mtm2-damage.test.ts: crash damage (truck/damage.rs).

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

use openphotex_sim::mtm2::*;

#[test]
fn damage_levels_follow_the_impact_force() {
    let levels: Vec<u32> = [-5.0, 0.0, 1.0, 10000.0, 10001.0, 30000.0, 30001.0, 1e6].iter().map(|&f| damage_level_for_force(f)).collect();
    assert_eq!(levels, [0, 0, 1, 1, 2, 2, 3, 3]);
}

#[test]
fn a_zones_level_lives_in_two_bits_of_the_damage_code_and_only_rises() {
    let mut code = 0;
    assert!(!is_damaged(code));
    let hit = record_zone_hit(code, 3, 5000.0);
    assert_eq!((hit.level, hit.raised, zone_level(hit.code, 3), zone_level(hit.code, 4)), (1, true, 1, 0));
    code = hit.code;
    assert!(is_damaged(code));
    let hit = record_zone_hit(code, 3, 40000.0);
    assert_eq!((hit.level, zone_level(hit.code, 3)), (3, 3));
    code = hit.code;
    let hit = record_zone_hit(code, 3, 100.0);
    assert_eq!((hit.raised, hit.code), (false, code));
    assert_eq!(zone_level(record_zone_hit(0, 12, 20000.0).code, 12), 2);
}

#[test]
fn the_dent_grows_with_the_level() {
    assert_eq!([dent_units(0, 0.0), dent_units(0, 0.9999), dent_units(3, 0.0), dent_units(3, 0.9999)], [15.0, 23.0, 63.0, 71.0]);
    assert!(dent_units(2, 0.5) > dent_units(1, 0.5));
}

#[test]
fn zones_1_to_4_reach_2_ft_and_5_to_12_reach_1_5_ft() {
    assert_eq!(zone_dent(1).0, 2.0);
    assert_eq!(zone_dent(4).0, 2.0);
    assert_eq!(zone_dent(5).0, 1.5);
    assert_eq!(zone_dent(1).1, [1.0, 1.0, -1.0]);
    assert_eq!(zone_dent(12).1, [-1.0, 1.0, 1.0]);
}

#[test]
fn pushing_moves_only_the_vertices_within_the_radius_and_a_repeated_vertex_moves_together() {
    let mut positions: Vec<f32> = vec![0.0, 0.0, 0.0, 0.5, 0.0, 0.0, 5.0, 0.0, 0.0, 0.5, 0.0, 0.0];
    let moved = dent_vertices(&mut positions, &[0.0; 3], &[1.0, 0.0, 0.0], 2.0, 1, &mut || 0.5);
    assert_eq!(moved, 3);
    assert_eq!(positions[6], 5.0);
    let amount = dent_units(1, 0.5) / 256.0;
    assert!((positions[0] as f64 - amount).abs() < 1e-6);
    assert_eq!(positions[3], positions[9], "the repeated vertex stayed welded");
}

#[test]
fn a_dent_builds_up_over_calls_because_the_radius_is_tested_on_the_moved_vertex() {
    let mut positions: Vec<f32> = vec![1.9, 0.0, 0.0];
    for _ in 0..20 {
        dent_vertices(&mut positions, &[0.0; 3], &[1.0, 0.0, 0.0], 2.0, 0, &mut || 0.0);
    }
    assert!(positions[0] >= 2.0 && positions[0] < 2.1);
}
