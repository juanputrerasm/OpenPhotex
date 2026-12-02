//! Not a TS port: smoke runs of the paths the TS tests leave to the session (Community Patch 4's triangle props, a
//! road ground's views, surface meshes, the race tick with autopilot and traffic): they run, stay finite and do what
//! their rule says in the plain case.

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::cp4::coll_shape::{build_coll_shape, ray_query, shape_usable};
use openphotex_sim::cp4::rules::cp4_triangle_rules;
use openphotex_sim::cp4::surface_mesh::with_surface_meshes;
use openphotex_sim::mtm2::*;
use std::sync::Arc;

const DT: f64 = 1.0 / 60.0;

/// A box's 12 triangles, half extents `h`, box frame.
fn cube(h: [f64; 3]) -> Vec<f32> {
    let c = |x: f64, y: f64, z: f64| [x * h[0], y * h[1], z * h[2]];
    let quads = [
        [c(-1., -1., -1.), c(1., -1., -1.), c(1., -1., 1.), c(-1., -1., 1.)],
        [c(-1., 1., -1.), c(-1., 1., 1.), c(1., 1., 1.), c(1., 1., -1.)],
        [c(-1., -1., -1.), c(-1., 1., -1.), c(1., 1., -1.), c(1., -1., -1.)],
        [c(-1., -1., 1.), c(1., -1., 1.), c(1., 1., 1.), c(-1., 1., 1.)],
        [c(-1., -1., -1.), c(-1., -1., 1.), c(-1., 1., 1.), c(-1., 1., -1.)],
        [c(1., -1., -1.), c(1., 1., -1.), c(1., 1., 1.), c(1., -1., 1.)],
    ];
    let mut out = Vec::new();
    for q in quads {
        for tri in [[q[0], q[1], q[2]], [q[0], q[2], q[3]]] {
            for p in tri {
                out.extend(p.map(|v| v as f32));
            }
        }
    }
    out
}

fn prop(pos: T3, size: T3, mass: f64, types: Option<Vec<i16>>) -> SimBox {
    let mut b = create_level_box(
        &LevelBoxSource { position_ft: Some(pos), size_ft: Some([size[2], size[0], size[1]]), mass, box_type: 0, ..Default::default() },
        None,
    )
    .unwrap();
    b.shape = Some(Arc::new(build_coll_shape(&cube([size[0] / 2.0, size[1] / 2.0, size[2] / 2.0]), types)));
    b
}

#[test]
fn a_cube_shape_is_usable_and_rays_meet_its_faces() {
    let s = build_coll_shape(&cube([2.0, 3.0, 4.0]), None);
    assert!(shape_usable(Some(&s)));
    near(s.hull_volume, 4.0 * 6.0 * 8.0, 1e-6);
    let hit = ray_query(&s, &[0.0, 10.0, 0.0], &[0.0, -1.0, 0.0], 20.0).unwrap();
    near(hit.t, 7.0, 1e-9);
    assert_eq!(hit.normal, [0.0, 1.0, 0.0]);
    assert!(ray_query(&s, &[5.0, 10.0, 0.0], &[0.0, -1.0, 0.0], 20.0).is_none());
}

#[test]
fn cp4_a_truck_rests_on_a_triangle_platform_and_pushes_a_triangle_crate() {
    let rules = cp4_triangle_rules();
    let ground = create_terrain_ground(flat_terrain(50), None, 0, None, &rules);
    let c = ctx(&ground, true);
    let p = params_with(&TRK_HULL);
    let mut deck = prop([1000.0, 104.0, 1000.0], [40.0, 8.0, 40.0], 0.0, None);
    let mut s = create_truck_state(&[1000.0, 118.0, 1000.0], 0.0, gear::FIRST, Some(&p));
    for _ in 0..300 {
        step_truck(&mut s, &p, &c, DT);
        collide_truck_box(&mut s, &p, &mut deck, DT, Some(&rules));
        post_step_truck(&mut s, &p, &ground, DT);
    }
    assert!(finite(&s));
    assert!(s.pos[1] > 110.0, "on the deck at {}", s.pos[1]);
    assert!(s.tires.iter().any(|t| t.support_source == Some(3)), "held up by the triangles");

    let mut crate_ = prop([1000.0, 104.0, 1030.0], [3.0, 8.0, 3.0], 5.0, None);
    let mut s = create_truck_state(&[1000.0, 106.2, 1000.0], 0.0, gear::FIRST, Some(&p));
    for i in 0..240 {
        if i > 60 {
            s.bvel[2] = s.bvel[2].max(30.0);
        }
        step_truck(&mut s, &p, &c, DT);
        step_box(&mut crate_, &ground, DT);
        collide_truck_box(&mut s, &p, &mut crate_, DT, Some(&rules));
        post_step_truck(&mut s, &p, &ground, DT);
        post_step_box(&mut crate_, &ground);
    }
    assert!(finite(&s) && crate_.pos.iter().all(|v| v.is_finite()));
    assert!(crate_.pos[2] > 1035.0, "crate pushed to z {}", crate_.pos[2]);
}

#[test]
fn cp4_surface_meshes_give_a_tire_its_faces_type() {
    let ground = flat_ground(50);
    let deck = prop([1000.0, 104.0, 1000.0], [40.0, 8.0, 40.0], 0.0, Some(vec![900; 12]));
    let g = with_surface_meshes(ground, &[deck], 64);
    assert_eq!(g.tire_surface(1000.0, 108.0, 1000.0), Some(900), "on the deck");
    assert_eq!(g.tire_surface(1100.0, 100.0, 1100.0), Some(200), "the terrain beside it");
}

#[test]
fn a_road_ground_view_counts_only_decks_under_its_limit() {
    let base = flat_ground(50);
    let positions = [0.0f32, 110.0, 0.0, 0.0, 110.0, 64.0, 64.0, 110.0, 64.0, 0.0, 110.0, 0.0, 64.0, 110.0, 64.0, 64.0, 110.0, 0.0];
    let road = create_road_ground(base, RoadTriangles { positions: &positions, surface_values: &[500, 500] });
    assert_eq!(road.road_height(10.0, 10.0), Some(110.0));
    assert_eq!(road.surface(10.0, 0.0, 10.0), 500);
    let under = || 105.0;
    let below = road.below(&under);
    assert_eq!(below.height(10.0, 10.0), 100.0, "a deck over the body is not its ground");
    let over = || 120.0;
    assert_eq!(road.below(&over).height(10.0, 10.0), 110.0);
}

#[test]
fn a_race_tick_with_autopilot_and_traffic_runs_laps() {
    let ground = flat_ground(50);
    let corners: [T3; 4] = [[1000.0, 100.0, 1000.0], [1000.0, 100.0, 2200.0], [1800.0, 100.0, 2200.0], [1800.0, 100.0, 1000.0]];
    let straights: Vec<SitStraightInput> = (0..4)
        .map(|i| {
            let (a, b) = (corners[i], corners[(i + 1) % 4]);
            let d = [js_sign(b[0] - a[0]), 0.0, js_sign(b[2] - a[2])];
            SitStraightInput {
                start_ft: [a[0] + d[0] * 150.0, 100.0, a[2] + d[2] * 150.0],
                end_ft: [b[0] - d[0] * 150.0, 100.0, b[2] - d[2] * 150.0],
                ctype: 1, cspeed_type: 0, cdec_point: 20.0, cspeed: 60.0, speed_limit: 0.0, track_width_ft: 32.0,
            }
        })
        .collect();
    let h = |x: f64, z: f64| ground.height(x, z);
    let course = build_course(&straights, &h, &CourseBuildOptions::default());
    let gate = |x: f64, z: f64, psi: f64| CheckpointBoxInput {
        box_type: 6, position_ft: Some([x, 110.0, z]), size_ft: Some([4.0, 60.0, 20.0]), psi, ..Default::default()
    };
    let cps = build_checkpoints(&[gate(1000.0, 1600.0, 0.0), gate(1800.0, 1600.0, std::f64::consts::PI)], None);
    let mut race = create_race(&[false, false], race_checkpoints(&cps), &course, 3, 1, RaceKind::Circuit, false, 1.0);
    race.clock = COUNTDOWN_S;
    let p = params_with(&TRK_HULL);
    let mut trucks: Vec<TruckEntry> = [1150.0, 1110.0]
        .iter()
        .map(|&z| TruckEntry { s: create_truck_state(&[1000.0, 106.2, z], 0.0, gear::FIRST, Some(&p)), p: p.clone() })
        .collect();
    let step = ctx(&ground, false);
    let ap = AutopilotContext::new(&course, &h, DT, 1);
    for _ in 0..60 * 90 {
        for i in 0..trucks.len() {
            apply_autopilot_traffic(&mut trucks, i, &ap);
        }
        for t in trucks.iter_mut() {
            step_truck(&mut t.s, &t.p, &step, DT);
        }
        {
            let (a, b) = trucks.split_at_mut(1);
            collide_trucks(TruckBody { s: &mut a[0].s, p: &a[0].p }, TruckBody { s: &mut b[0].s, p: &b[0].p }, DT, &MTM2_RULES, 8192.0);
        }
        for t in trucks.iter_mut() {
            post_step_truck(&mut t.s, &t.p, &ground, DT);
        }
        race_tick(&mut race, &mut trucks, DT, &ap, None);
    }
    assert!(trucks.iter().all(|t| finite(&t.s)));
    assert!(race.trucks.iter().any(|t| t.laps >= 1 || t.passed >= 2), "{:?}", race.trucks.iter().map(|t| (t.laps, t.passed)).collect::<Vec<_>>());
    let mut places: Vec<u32> = race.trucks.iter().map(|t| t.place).collect();
    places.sort();
    assert_eq!(places, [1, 2]);
}

#[test]
fn cp4_hotfix4_surface_boxes_registered_and_full_support_on_them() {
    use openphotex_sim::cp4::surface_mesh::{register_surface_boxes, MAX_SURFACE_BOXES};
    assert_eq!(MAX_SURFACE_BOXES, 8192);
    let rules = cp4_triangle_rules();
    assert!(rules.triangles.as_ref().unwrap().mesh_full_support);
    let ground = create_terrain_ground(flat_terrain(50), None, 0, None, &rules);
    let c = ctx(&ground, true);
    let p = params_with(&TRK_HULL);
    // Registered decks within the limit; an untyped one never.
    let mut boxes = vec![
        prop([1000.0, 104.0, 1000.0], [40.0, 8.0, 40.0], 0.0, Some(vec![100; 12])),
        prop([2000.0, 104.0, 1000.0], [40.0, 8.0, 40.0], 0.0, Some(vec![100; 12])),
        prop([3000.0, 104.0, 1000.0], [40.0, 8.0, 40.0], 0.0, None),
    ];
    register_surface_boxes(&mut boxes, 1);
    assert_eq!(boxes.iter().map(|b| b.surface_box).collect::<Vec<_>>(), vec![true, false, false]);
    register_surface_boxes(&mut boxes, MAX_SURFACE_BOXES);
    assert_eq!(boxes.iter().map(|b| b.surface_box).collect::<Vec<_>>(), vec![true, true, false]);
    let ride = |deck: &mut SimBox| {
        let mut s = create_truck_state(&[deck.pos[0], 118.0, deck.pos[2]], 0.0, gear::FIRST, Some(&p));
        for _ in 0..300 {
            step_truck(&mut s, &p, &c, DT);
            collide_truck_box(&mut s, &p, deck, DT, Some(&rules));
            post_step_truck(&mut s, &p, &ground, DT);
        }
        s
    };
    let on = ride(&mut boxes[0]);
    assert!(on.tires.iter().all(|t| t.support_source == Some(3) && t.support_surface));
    let off = ride(&mut boxes[2]);
    assert!(off.tires.iter().all(|t| t.support_source == Some(3) && !t.support_surface));

    // §14.6's normal term with n.y taken as 1: on a 60 degree face the difference is n (n . M (0, load (1 - n.y), 0)).
    let n = [(std::f64::consts::PI / 3.0).sin(), 0.5, 0.0];
    let forces = |surface: bool, source: i32| {
        let mut s = on.clone();
        for t in s.tires.iter_mut() {
            t.normal = n;
            t.support_source = Some(source);
            t.support_surface = surface;
        }
        step_truck(&mut s, &p, &c, DT);
        s.tires.map(|t| (t.force, t.load))
    };
    let plain = forces(false, 3);
    let full = forces(true, 3);
    let m = on.matrix;
    for i in 0..4 {
        let l = plain[i].1 * (1.0 - n[1]);
        assert!(plain[i].1 > 0.0);
        let lw = [m[1] * l, m[4] * l, m[7] * l];
        let s1 = n[0] * lw[0] + n[1] * lw[1] + n[2] * lw[2];
        let w = [n[0] * s1, n[1] * s1, n[2] * s1];
        for k in 0..3 {
            let expect = m[k] * w[0] + m[3 + k] * w[1] + m[6 + k] * w[2];
            near(full[i].0[k] - plain[i].0[k], expect, 1e-6);
        }
    }
    assert_eq!(forces(true, 2), plain);
}
