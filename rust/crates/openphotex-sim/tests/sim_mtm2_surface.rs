//! Port of test/sim-mtm2-surface.test.ts: MTM2 ground surfaces and water (OpenMTM2 docs/MTM2_PHYSICS.md §2.3, §2.4),
//! hand-computed.

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::mtm2::*;

fn tty(name: &str, value: i32) -> TtyValue {
    TtyValue { name: name.into(), value }
}

#[test]
fn texture_types_matched_by_name_last_entry_wins_unmatched_0_empty_tty_all_dirt() {
    let names = ["GRASS", "road", "MUD", "road"];
    let values =
        texture_type_values(&names, &[tty("ROAD", 100), tty("GRASS", 600), tty("ROAD", 112), tty("NOTHERE", 900)]);
    // The second "road" is never matched: entries attach to the first texture of a name.
    assert_eq!(values, [600, 112, 0, 0]);
    assert_eq!(texture_type_values(&names, &[]), [200, 200, 200, 200]);
}

fn level(height_step: u8, clr_word: u16) -> (Mtm2Terrain, Vec<u16>) {
    (create_terrain_256(vec![height_step; 65536], None).unwrap(), vec![clr_word; 65536])
}

#[test]
fn terrain_surface_the_cells_clr_texture_then_water_at_or_below_the_level() {
    let (terrain, mut clr) = level(5, 0xc001); // 10 ft; texture 1, rotation bits set
    clr[3 * 256 + 7] = 2;
    let map = create_surface_map(clr, vec![100, 712, 300], 256).unwrap();
    let v = |t: &Mtm2Terrain, m: &Mtm2SurfaceMap, x, z, w, snow| terrain_surface_value(t, m, x, z, w, snow, true, None, None);
    assert_eq!(v(&terrain, &map, 1.0, 1.0, None, false), 712);
    assert_eq!(v(&terrain, &map, 7.0 * 32.0 + 1.0, 3.0 * 32.0 + 1.0, None, false), 300);
    assert_eq!(v(&terrain, &map, 1.0, 1.0, Some(9.5), false), 712);
    assert_eq!(v(&terrain, &map, 1.0, 1.0, Some(10.0), false), 1300);
    assert_eq!(v(&terrain, &map, 1.0, 1.0, Some(12.0), true), 800);
    // Ground at exactly 0 ft is Default, with water over it or not, whatever its texture.
    let (flat, flat_clr) = level(0, 1);
    let flat_map = create_surface_map(flat_clr, vec![0, 200], 256).unwrap();
    assert_eq!(v(&flat, &flat_map, 5.0, 5.0, None, false), 0);
    assert_eq!(v(&flat, &flat_map, 5.0, 5.0, Some(1.0), false), 0);
    // In Snow the ground is raised to the level first: no longer 0, it is ice.
    assert_eq!(v(&flat, &flat_map, 5.0, 5.0, Some(1.0), true), 800);
    // Off the flat bed, between a corner at 0 and one at 2 ft, ground under the level is deep water.
    let bank = create_terrain_256((0..65536).map(|i| if i % 256 == 11 { 1 } else { 0 }).collect(), None).unwrap();
    assert_eq!(v(&bank, &flat_map, 10.0 * 32.0 + 16.0, 5.0, Some(1.0), false), 1300);
    // A texture past the table reads 0.
    let (far, far_clr) = level(5, 40);
    assert_eq!(v(&far, &create_surface_map(far_clr, vec![0; 2], 256).unwrap(), 5.0, 5.0, None, false), 0);
}

#[test]
fn type_sink_depth_mu_drag_density() {
    assert_eq!(surface_type(712), 7);
    near(surface_sink_ft(712), 1.0, 1e-9);
    near(surface_sink_ft(406), 0.5, 1e-9);
    let mu = [1.0, 1.0, 0.9, 0.4, 0.4, 0.7, 0.7, 0.6, 0.2, 0.3, 0.8, 0.8, 0.6, 0.4, 1.0, 1.0];
    for (t, m) in mu.iter().enumerate() {
        assert_eq!(surface_mu(t as i32), *m, "type {t}");
    }
    assert_eq!(surface_drag_density(3, None), 0.15);
    assert_eq!(surface_drag_density(13, None), 0.15);
    assert_eq!(surface_drag_density(4, None), 0.002377);
}

#[test]
fn tire_mu_is_cut_factor_x_1_75_x_mu_x_weather_for_every_type() {
    let cuts = [
        [1.0, 1.0, 1.0], [1.0, 0.9, 0.8], [0.9, 1.0, 0.9], [0.8, 0.9, 1.0], [0.8, 0.9, 1.0], [0.8, 0.9, 1.0],
        [0.9, 1.0, 0.9], [0.8, 0.9, 1.0], [0.6, 0.8, 1.0], [0.6, 0.8, 1.0], [0.9, 1.0, 0.9], [0.9, 1.0, 0.9],
        [0.8, 0.9, 1.0], [1.0, 1.0, 1.0],
    ];
    for (t, row) in cuts.iter().enumerate() {
        for (cut, f) in row.iter().enumerate() {
            assert_eq!(cut_factor(t as i32, cut as i32), *f);
            near(tire_mu(t as i32, cut as i32, weather::CLEAR, None), f * 1.75 * surface_mu(t as i32), 1e-9);
        }
    }
    near(tire_mu(1, 0, weather::RAIN, None), 1.75 * 0.8, 1e-9);
    near(tire_mu(8, 2, weather::SNOW, None), 1.75 * 0.2 * 0.6, 1e-9);
    near(tire_mu(2, 1, weather::CLEAR, Some(2.0)), 2.0 * 0.9, 1e-9);
}

#[test]
fn the_games_fixed_point_sine() {
    assert_eq!(fixed_sin(0), 0.0);
    assert_eq!(fixed_sin(0x4000), 65536.0);
    assert_eq!(fixed_sin(0xc000), -65536.0);
    let e1 = ((0.02454369260546875f64).sin() * 65536.0).trunc();
    assert_eq!(fixed_sin(0x100), e1);
    // Halfway between table entries 0 and 1.
    assert_eq!(fixed_sin(0x80), (e1 / 2.0).trunc());
}

#[test]
fn water_level_the_lvl_value_is_half_feet_it_bobs_0_25_ft_over_8_s_still_in_snow_none_at_0() {
    assert_eq!(water_level_ft(Some(0.0), 3.0, false), None);
    assert_eq!(water_level_ft(None, 0.0, false), None);
    near(water_level_ft(Some(135.0), 0.0, false).unwrap(), 67.5, 1e-9);
    near(water_level_ft(Some(135.0), 2.0, false).unwrap(), 67.75, 1e-9);
    near(water_level_ft(Some(135.0), 4.0, false).unwrap(), 67.5, 1e-9);
    near(water_level_ft(Some(135.0), 6.0, false).unwrap(), 67.25, 1e-9);
    near(water_level_ft(Some(135.0), 8.0, false).unwrap(), 67.5, 1e-9);
    near(water_level_ft(Some(135.0), 6.0, true).unwrap(), 67.5, 1e-9);
    // Between peaks the wave is truncated to 1/256 ft.
    let l = water_level_ft(Some(135.0), 1.0, false).unwrap();
    near(l * 256.0, js_round(l * 256.0), 1e-9);
    near(l, 67.5 + 0.25 * std::f64::consts::FRAC_1_SQRT_2, 1.0 / 128.0);
}

// MONSTER.EXE 0x502210: a cell's ground box is the point's where its bottom is below the point (a box overhead, a bridge
// over water, is not), and on a cell's exact west or south edge the neighbour across it with the higher top is taken.
#[test]
fn a_ground_box_is_the_points_where_its_bottom_is_below_it() {
    // 2 x 2 cells: cell 0 a box 200..220 ft (texture word 1), cell 1 a box 0..4 ft (word 2), the rest none.
    let ra0 = [100u16, 0, 0, 0];
    let ra1 = [110u16, 2, 0, 0];
    let mut cl0 = vec![0u8; 4 * 12];
    cl0[8] = 1;
    cl0[12 + 8] = 2;
    let boxes = GroundBoxTops::new(&ra0, &ra1, Some(&cl0), 2, 0.0, 2.0).unwrap();
    assert_eq!(boxes.word_at(1.0, 230.0, 1.0), Some(1), "on top");
    assert_eq!(boxes.word_at(1.0, 210.0, 1.0), Some(1), "inside");
    assert_eq!(boxes.word_at(1.0, 21.0, 1.0), None, "under it");
    assert_eq!(boxes.word_at(33.0, 21.0, 1.0), Some(2), "over a box below the ground");
    assert_eq!(boxes.word_at(1.0, 230.0, 33.0), None, "no box");
    // x exactly on the edge between cells 0 and 1 (32 ft): cell 1's west neighbour, cell 0, has the higher top.
    assert_eq!(boxes.word_at(32.0, 230.0, 1.0), Some(1));
    assert_eq!(GroundBoxTops::new(&[0; 4], &[0; 4], None, 2, 0.0, 2.0), None);
}
