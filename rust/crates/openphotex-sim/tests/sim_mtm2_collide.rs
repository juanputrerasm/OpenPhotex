//! Port of test/sim-mtm2-collide.test.ts: MTM2 collisions with boxes, ramps, edges, top-crush cars, wall faces and
//! other trucks (OpenMTM2 docs/MTM2_PHYSICS.md §7.3, §14.14-§14.27).

// The tests keep the TS's checks as written (`!(a > b)` holds for NaN too) and its index loops.
#![allow(clippy::neg_cmp_op_on_partial_ord, clippy::needless_range_loop, clippy::useless_vec)]

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::mtm2::*;
use std::f64::consts::PI;

const DT: f64 = 1.0 / 60.0;

fn boxes_around(ra0: &[u8], ra1: &[u8], x: f64, z: f64) -> Vec<SimBox> {
    let mut out = Vec::new();
    ground_boxes_around(ra0, ra1, x, z, &mut out, 2.0, 256, 0.0).unwrap();
    out
}

#[test]
fn ground_boxes_the_3_x_3_cells_around_a_point_whose_heights_differ() {
    let (mut ra0, mut ra1) = (vec![0u8; 65536], vec![0u8; 65536]);
    ra0[32 * 256 + 31] = 5;
    ra1[32 * 256 + 31] = 15;
    ra0[32 * 256 + 32] = 7;
    ra1[32 * 256 + 32] = 7;
    let boxes = boxes_around(&ra0, &ra1, 32.0 * 32.0 + 5.0, 32.0 * 32.0 + 5.0);
    assert_eq!(boxes.len(), 1);
    assert_eq!(boxes[0].pos, [31.0 * 32.0 + 16.0, 20.0, 32.0 * 32.0 + 16.0]);
    assert_eq!(boxes[0].half, [16.0, 10.0, 16.0]);
    assert_eq!(boxes[0].mass, 0.0);
    near(boxes[0].radius, hypot3(16.0, 10.0, 16.0), 1e-9);
    assert_eq!(boxes_around(&ra0, &ra1, 34.0 * 32.0 + 5.0, 32.0 * 32.0 + 5.0).len(), 0);
}

/// Flat terrain at 100 ft with ground boxes from `ra0` / `ra1`; one truck.
struct GbWorld {
    ground: TerrainGround,
    params: Mtm2TruckParams,
    state: Mtm2TruckState,
    ra0: Vec<u8>,
    ra1: Vec<u8>,
}

impl GbWorld {
    fn new(ra0: Vec<u8>, ra1: Vec<u8>, pos: T3, heading: f64) -> Self {
        let params = params_with(&scrape_points());
        let state = create_truck_state(&pos, heading, gear::FIRST, Some(&params));
        GbWorld { ground: flat_ground(50), params, state, ra0, ra1 }
    }
    fn step(&mut self) {
        let c = ctx(&self.ground, true);
        step_truck(&mut self.state, &self.params, &c, DT);
        for mut b in boxes_around(&self.ra0, &self.ra1, self.state.pos[0], self.state.pos[2]) {
            collide_truck_immovable_box(&mut self.state, &self.params, &mut b, DT, None);
        }
        post_step_truck(&mut self.state, &self.params, &self.ground, DT);
    }
}

fn platform(lo: u8, hi: u8, c0: usize, c1: usize, r0: usize, r1: usize) -> (Vec<u8>, Vec<u8>) {
    let (mut ra0, mut ra1) = (vec![0u8; 65536], vec![0u8; 65536]);
    for r in r0..=r1 {
        for c in c0..=c1 {
            ra0[r * 256 + c] = lo;
            ra1[r * 256 + c] = hi;
        }
    }
    (ra0, ra1)
}

#[test]
fn a_truck_parks_on_a_ground_box_platform_at_its_usual_ride_height_above_it() {
    let mut flat = GbWorld::new(vec![0; 65536], vec![0; 65536], [1000.0, 110.0, 1000.0], 0.0);
    for _ in 0..300 {
        flat.step();
    }
    let ride_height = flat.state.pos[1] - 100.0;
    let (ra0, ra1) = platform(50, 55, 28, 34, 28, 34);
    let mut on = GbWorld::new(ra0, ra1, [1000.0, 125.0, 1000.0], 0.0);
    for _ in 0..300 {
        on.step();
    }
    let above = on.state.pos[1] - 110.0;
    assert!((above - ride_height).abs() < 0.4, "ride {above} on the box vs {ride_height} on the ground");
    assert!(on.state.tires.iter().all(|t| t.on_ground), "all wheels on the box");
    assert!(on.state.euler[0].abs() < 0.02 && on.state.euler[1].abs() < 0.02, "level");
}

#[test]
fn no_tunnelling_a_truck_at_150_ft_s_stops_at_a_ground_box_wall() {
    let (ra0, ra1) = platform(50, 60, 0, 255, 40, 40);
    let mut t = GbWorld::new(ra0, ra1, [1000.0, 106.2, 1150.0], 0.0);
    for _ in 0..120 {
        t.step();
    }
    t.state.bvel[2] = 150.0;
    let mut max_z: f64 = 0.0;
    for _ in 0..180 {
        t.step();
        max_z = max_z.max(t.state.pos[2]);
    }
    assert!(max_z < 1280.0, "front reached z {max_z}");
    assert!(t.state.pos.iter().chain(&t.state.bvel).all(|v| v.is_finite()));
    assert!(t.state.bvel[2] < 20.0, "still {} ft/s into the wall", t.state.bvel[2]);
}

#[test]
fn hull_contacts_on_a_vertical_plane_get_no_support() {
    let ground = flat_ground(50);
    let params = params_with(&scrape_points());
    for touching in [vec![0usize, 3], vec![0, 1, 3]] {
        let mut s = create_truck_state(&[1000.0, 200.0, 1000.0], 0.0, gear::FIRST, Some(&params));
        s.depths = [-10.0; 16];
        for &j in &touching {
            s.depths[j] = 0.0;
            s.normals[j * 3..j * 3 + 3].copy_from_slice(&[0.0, 0.0, -1.0]);
        }
        s.contact_count = touching.len() as u32;
        let weight = truck_weight(&params);
        let out = solve_hull_contacts(&mut s, &params.inertia, &ground, &[0.0, -weight, 0.0], weight / 32.174, weight, DT, None);
        assert_eq!(out.count, touching.len() as u32);
        assert_eq!(out.force.map(f64::abs), [0.0; 3], "{} contacts", touching.len());
    }
}

#[test]
fn level_boxes_types_6_7_and_8_never_collide_priority_above_the_detail_level_does_not() {
    for t in [0, 1, 2, 3, 4, 5, 9, 10, 11] {
        assert!(level_box_collides(t, None, 2.0), "type {t}");
    }
    for t in [6, 7, 8] {
        assert!(!level_box_collides(t, None, 2.0), "type {t}");
    }
    assert!(level_box_collides(0, Some(2.0), 2.0));
    assert!(!level_box_collides(0, Some(2.0), 1.0));
}

#[test]
fn a_level_box_is_centred_on_its_position_and_sized_by_its_models_bounds() {
    let src = LevelBoxSource {
        position_ft: Some([100.0, 20.0, 300.0]),
        psi: PI / 2.0,
        size_ft: Some([64.0, 64.0, 64.0]),
        box_type: 1,
        ..Default::default()
    };
    let b = create_level_box(&src, Some(&ModelBounds { min: [-2.0, 0.0, -10.0], max: [4.0, 8.0, 2.0] })).unwrap();
    assert_eq!(b.pos, [100.0, 20.0, 300.0]);
    assert_eq!(b.half, [3.0, 4.0, 6.0]);
    near(b.radius, hypot3(3.0, 4.0, 6.0), 1e-9);
    assert_eq!(b.box_type, 1);
    near(b.matrix[2], 1.0, 1e-12);
    assert_eq!(create_level_box(&src, None).unwrap().half, [32.0, 32.0, 32.0]);
    assert!(create_level_box(&LevelBoxSource { position_ft: None, ..src }, None).is_none());
}

#[test]
fn camera_facing_type_9_takes_the_larger_footprint_side_for_both_halved() {
    let src = LevelBoxSource { position_ft: Some([0.0; 3]), box_type: 9, ..Default::default() };
    let b = create_level_box(&src, Some(&ModelBounds { min: [-3.0, 0.0, -1.0], max: [3.0, 10.0, 1.0] })).unwrap();
    assert_eq!(b.half, [1.5, 5.0, 1.5]);
}

#[test]
fn a_box_is_pushable_only_when_it_is_lighter_than_the_truck_and_has_a_mass() {
    assert!(box_is_immovable_for(0.0, 300.0));
    assert!(box_is_immovable_for(300.0, 300.0));
    assert!(box_is_immovable_for(559.0, 300.0));
    assert!(!box_is_immovable_for(77.7, 300.0));
}

/// Flat ground at 100 ft, one truck and some boxes, stepped in the game's order (§14.16, §14.17).
struct Scene {
    ground: TerrainGround,
    params: Mtm2TruckParams,
    state: Mtm2TruckState,
    boxes: Vec<SimBox>,
}

impl Scene {
    fn new(pos: T3, boxes: Vec<SimBox>, heading: f64) -> Self {
        let params = params_with(&scrape_points());
        let state = create_truck_state(&pos, heading, gear::FIRST, Some(&params));
        Scene { ground: flat_ground(50), params, state, boxes }
    }
    /// World pair force on the truck and on the boxes at the end of the last pair tests.
    fn pair_forces(&self) -> (T3, T3) {
        let (ft, m) = (self.state.ext_force, self.state.matrix);
        let tw = [0, 1, 2].map(|r| m[r * 3] * ft[0] + m[r * 3 + 1] * ft[1] + m[r * 3 + 2] * ft[2]);
        let mut bw = [0.0; 3];
        for b in &self.boxes {
            for r in 0..3 {
                bw[r] += b.matrix[r * 3] * b.force[0] + b.matrix[r * 3 + 1] * b.force[1] + b.matrix[r * 3 + 2] * b.force[2];
            }
        }
        (tw, bw)
    }
    fn step(&mut self, on_pairs: &mut dyn FnMut(&Scene)) {
        let c = ctx(&self.ground, true);
        step_truck(&mut self.state, &self.params, &c, DT);
        for b in self.boxes.iter_mut() {
            step_box(b, &self.ground, DT);
        }
        for b in self.boxes.iter_mut() {
            collide_truck_box(&mut self.state, &self.params, b, DT, None);
        }
        on_pairs(self);
        post_step_truck(&mut self.state, &self.params, &self.ground, DT);
        for b in self.boxes.iter_mut() {
            post_step_box(b, &self.ground);
        }
    }
}

#[test]
fn box_inertias_are_m_a2_b2_over_12_of_the_full_sizes() {
    let b = create_box(&[0.0; 3], &[2.0, 4.0, 6.0], 12.0, &[0.0; 3]);
    assert_eq!(box_inertia(&b), [12.0 * (16.0 + 4.0) / 12.0, 12.0 * (16.0 + 36.0) / 12.0, 12.0 * (4.0 + 36.0) / 12.0]);
    assert_eq!(b.points[..6], [-1.0, -2.0, 3.0, 1.0, -2.0, 3.0]);
    // 0x5498d5 tests the mass's bits (`jg`), its sign: a cone's 0.093 slugs is a rigid body too.
    let dynamic = |mass: f64| create_box(&[0.0; 3], &[1.0; 3], mass, &[0.0; 3]).dynamic;
    assert!(b.dynamic && dynamic(0.093243) && !dynamic(0.0), "dynamic from any mass");
}

#[test]
fn a_box_at_rest_with_nothing_on_it_is_not_stepped_a_dropped_one_settles_on_the_ground() {
    let ground = flat_ground(50);
    let mut resting = create_box(&[500.0, 140.0, 500.0], &[4.0; 3], 10.0, &[0.0; 3]);
    for _ in 0..60 {
        step_box(&mut resting, &ground, DT);
        post_step_box(&mut resting, &ground);
    }
    assert_eq!(resting.pos, [500.0, 140.0, 500.0], "floating box left alone");
    let mut dropped = create_box(&[500.0, 104.0, 500.0], &[4.0; 3], 10.0, &[0.0; 3]);
    dropped.vel[1] = -0.5;
    for _ in 0..600 {
        step_box(&mut dropped, &ground, DT);
        post_step_box(&mut dropped, &ground);
    }
    let bottom = dropped.pos[1] - 2.0;
    assert!(bottom > 99.5 && bottom < 100.1, "bottom at {bottom}");
    assert_eq!(dropped.vel, [0.0; 3], "at rest");
}

#[test]
fn a_wheels_rays_start_at_its_hub_a_hub_over_a_boxs_top_meets_no_wall_of_it() {
    let params = params_with(&scrape_points());
    let mut car = create_box(&[1000.0, 101.75, 1011.0], &[20.0, 3.5, 6.0], 0.0, &[0.0; 3]);
    let pos = [1000.0, 103.5 + 1.25 + 4.0, 1006.0 - params.hubs[0][2]];
    let mut state = create_truck_state(&pos, 0.0, gear::FIRST, Some(&params));
    state.prev_pos = [pos[0], pos[1], pos[2] - 0.3];
    state.prev_matrix = state.matrix;
    for (i, t) in state.tires.iter_mut().enumerate() {
        t.hub = params.hubs[i];
    }
    state.depths = [-9999.0; 16];
    collide_truck_immovable_box(&mut state, &params, &mut car, DT, None);
    for j in [12, 13] {
        assert!(!(state.depths[j] > 0.0), "tire point {j} {} ft into the car's side", state.depths[j]);
    }
}

#[test]
fn pushing_a_box_the_pair_forces_are_equal_and_opposite_and_the_box_moves_on() {
    let b = create_box(&[1000.0, 102.0, 1030.0], &[6.0, 4.0, 6.0], 50.0, &[0.0; 3]);
    let mut t = Scene::new([1000.0, 106.2, 1000.0], vec![b], 0.0);
    for _ in 0..60 {
        t.step(&mut |_| {});
    }
    t.state.bvel[2] = 40.0;
    let mut pairs = 0;
    for _ in 0..120 {
        t.step(&mut |sc| {
            let (truck, boxes) = sc.pair_forces();
            if hypot3(boxes[0], boxes[1], boxes[2]) == 0.0 {
                return;
            }
            // A box corner leaving a wheel only wakes the box with (0, 0.01, 0) and gives the truck nothing (14.17).
            if hypot3(truck[0], truck[1], truck[2]) == 0.0 && hypot3(boxes[0], boxes[1], boxes[2]) <= 0.0100001 {
                return;
            }
            pairs += 1;
            for k in 0..3 {
                near(truck[k], -boxes[k], 1e-6 * boxes[k].abs().max(1.0));
            }
        });
    }
    assert!(pairs > 0, "the truck met the box");
    assert!(t.boxes[0].pos[2] > 1040.0, "box pushed to z {}", t.boxes[0].pos[2]);
    assert!(t.boxes[0].pos.iter().chain(&t.state.pos).all(|v| v.is_finite()));
}

#[test]
fn a_box_heavier_than_the_truck_is_ground_for_it_even_though_it_has_a_mass() {
    let params = params_with(&scrape_points());
    let heavy = create_box(&[1000.0, 105.0, 1000.0], &[40.0, 10.0, 40.0], truck_weight(&params) / 32.174 * 2.0, &[0.0; 3]);
    let mut t = Scene::new([1000.0, 116.0, 1000.0], vec![heavy], 0.0);
    for _ in 0..300 {
        t.step(&mut |_| {});
    }
    assert!(t.state.tires.iter().all(|x| x.on_ground), "on the heavy box");
    assert!(t.state.pos[1] > 112.0, "truck at {}", t.state.pos[1]);
}

#[test]
fn a_cone_met_only_by_a_wheel_is_shoved_by_the_box_corners_against_the_wheel() {
    let params = params_with(&scrape_points());
    let fr = params.hubs[0];
    let cone = create_box(&[1000.0 + fr[0] + 0.5, 100.75, 1025.0], &[1.5; 3], 6.0, &[0.0; 3]);
    let mut t = Scene::new([1000.0, 106.2, 1000.0], vec![cone], 0.0);
    for _ in 0..60 {
        t.step(&mut |_| {});
    }
    t.state.bvel[2] = 30.0;
    for _ in 0..90 {
        t.step(&mut |_| {});
    }
    let c = t.boxes[0].pos;
    assert!((c[0] - (1000.0 + fr[0] + 0.5)).hypot(c[2] - 1025.0) > 2.0, "cone at {c:?}");
}

#[test]
fn a_moving_object_slides_along_its_bvel_rides_a_ground_box_deck_and_wraps() {
    let terrain = flat_terrain(50);
    let (mut ra0, mut ra1) = (vec![0u8; 65536], vec![0u8; 65536]);
    ra0[40 * 256 + 40] = 52;
    ra1[40 * 256 + 40] = 55;
    let ra = Some((&ra0[..], &ra1[..]));
    let sc = GroundBoxScale::default();
    near(ground_box_height_at(&terrain, ra, 40.0 * 32.0 + 5.0, 40.0 * 32.0 + 5.0, 120.0, false, sc), 110.0, 1e-9);
    near(ground_box_height_at(&terrain, ra, 40.0 * 32.0 + 5.0, 40.0 * 32.0 + 5.0, 103.0, false, sc), 100.0, 1e-9);
    near(ground_box_height_at(&terrain, ra, 41.0 * 32.0 + 5.0, 40.0 * 32.0 + 5.0, 120.0, false, sc), 100.0, 1e-9);
    let mut obj = create_box(&[39.0 * 32.0 + 16.0, 112.5, 40.0 * 32.0 + 16.0], &[17.0, 5.0, 85.0], 0.0, &[0.0; 3]);
    step_moving_object(&mut obj, &[32.0, 0.0, 0.0], &terrain, ra, 1.0, false, sc);
    assert_eq!(obj.pos, [40.0 * 32.0 + 16.0, 112.5, 40.0 * 32.0 + 16.0], "on the deck: 110 + 2.5");
    step_moving_object(&mut obj, &[32.0, 0.0, 0.0], &terrain, ra, 1.0, false, sc);
    near(obj.pos[1], 102.5, 1e-9);
    let mut edge = create_box(&[8190.0, 102.5, 100.0], &[17.0, 5.0, 85.0], 0.0, &[0.0; 3]);
    step_moving_object::<u8>(&mut edge, &[10.0, 0.0, -200.0], &terrain, None, 1.0, false, sc);
    assert_eq!(edge.pos, [8.0, 102.5, 8092.0]);
}

fn ramp_src(pos: T3, psi: f64, size: T3) -> RampSource {
    RampSource { position_ft: Some(pos), psi, size_ft: Some(size), ..Default::default() }
}

#[test]
fn a_ramp_is_a_wedge_on_its_position_rising_to_its_height_at_its_front() {
    let r = create_ramp(&ramp_src([500.0, 100.0, 500.0], 0.0, [40.0, 20.0, 10.0]), None).unwrap();
    near(r.radius, hypot3(10.0, 10.0, 20.0), 1e-9);
    near(ramp_height_at(&r, 500.0, 520.0).unwrap(), 110.0, 1e-9);
    near(ramp_height_at(&r, 500.0, 480.0).unwrap(), 100.0, 1e-9);
    near(ramp_height_at(&r, 505.0, 500.0).unwrap(), 105.0, 1e-9);
    assert_eq!(ramp_height_at(&r, 511.0, 500.0), None, "outside the width");
    let t = create_ramp(&ramp_src([500.0, 100.0, 500.0], PI / 2.0, [40.0, 20.0, 10.0]), None).unwrap();
    near(ramp_height_at(&t, 520.0, 500.0).unwrap(), 110.0, 1e-9);
    near(ramp_height_at(&t, 480.0, 500.0).unwrap(), 100.0, 1e-9);
}

#[test]
fn listed_ramps_raise_the_grounds_height_but_not_its_normal_first_one_wins() {
    let mut ground = flat_ground(50);
    let r = create_ramp(&ramp_src([500.0, 100.0, 500.0], 0.0, [40.0, 20.0, 10.0]), None).unwrap();
    near(ground.height(500.0, 520.0), 100.0, 1e-9);
    ground.ramps.push(r);
    near(ground.height(500.0, 520.0), 110.0, 1e-9);
    let mut n = [0.0; 3];
    ground.normal(500.0, 510.0, &mut n);
    assert_eq!(n.map(|v| v + 0.0), [0.0, 1.0, 0.0]);
    ground.ramps.push(create_ramp(&ramp_src([500.0, 50.0, 500.0], 0.0, [40.0, 20.0, 10.0]), None).unwrap());
    near(ground.height(500.0, 520.0), 110.0, 1e-9);
}

#[test]
fn pushable_force_law_the_box_gets_m_box_closing_over_dt_the_truck_the_same_opposite() {
    let params = params_with(&scrape_points());
    let mut s = create_truck_state(&[1000.0, 105.0, 1000.0], 0.0, gear::FIRST, Some(&params));
    for i in 0..4 {
        tire_geometry(&mut s, &params, i);
    }
    let v = 30.0;
    s.bvel[2] = v;
    s.prev_pos = [1000.0, 105.0, 1000.0 - v * DT];
    let mut b = create_box(&[1000.0, 105.0, 1000.0 + 9.2 - 0.25 + 5.0], &[40.0, 10.0, 10.0], 50.0, &[0.0; 3]);
    collide_truck_box(&mut s, &params, &mut b, DT, None);
    let f = hypot3(b.force[0], b.force[1], b.force[2]);
    near(f, 50.0 * v / DT, 1e-6 * f);
    near(hypot3(s.ext_force[0], s.ext_force[1], s.ext_force[2]), f, 1e-6 * f);
}

fn trk_truck(pos: T3, heading: f64) -> (Mtm2TruckState, Mtm2TruckParams) {
    let p = params_with(&TRK_HULL);
    (create_truck_state(&pos, heading, gear::NEUTRAL, Some(&p)), p)
}

fn pair(a: &mut (Mtm2TruckState, Mtm2TruckParams), b: &mut (Mtm2TruckState, Mtm2TruckParams)) -> TruckContact {
    collide_trucks(TruckBody { s: &mut a.0, p: &a.1 }, TruckBody { s: &mut b.0, p: &b.1 }, DT, &MTM2_RULES, 8192.0)
}

#[test]
fn a_head_on_hit_between_equal_trucks_ends_with_equal_speeds() {
    let ground = flat_ground(50);
    let c = ctx(&ground, false);
    let mut a = trk_truck([1000.0, 106.2, 1000.0], 0.0);
    let mut b = trk_truck([1000.0, 106.2, 1060.0], PI);
    let step = |a: &mut (Mtm2TruckState, Mtm2TruckParams), b: &mut (Mtm2TruckState, Mtm2TruckParams)| {
        step_truck(&mut a.0, &a.1, &c, DT);
        step_truck(&mut b.0, &b.1, &c, DT);
        pair(a, b);
        post_step_truck(&mut a.0, &a.1, &ground, DT);
        post_step_truck(&mut b.0, &b.1, &ground, DT);
    };
    for _ in 0..60 {
        step(&mut a, &mut b);
    }
    a.0.bvel[2] = 30.0;
    b.0.bvel[2] = 30.0;
    let mut met = false;
    for _ in 0..120 {
        step(&mut a, &mut b);
        if b.0.pos[2] - a.0.pos[2] < 19.0 {
            met = true;
        }
    }
    assert!(met, "they met");
    let v = |s: &Mtm2TruckState| hypot3(s.bvel[0], s.bvel[1], s.bvel[2]);
    assert!(b.0.pos[2] - a.0.pos[2] > 17.0, "no overlap: {} ft apart", b.0.pos[2] - a.0.pos[2]);
    assert!((v(&a.0) - v(&b.0)).abs() < 1.0, "speeds {} and {}", v(&a.0), v(&b.0));
    assert!(a.0.pos.iter().chain(&b.0.pos).all(|x| x.is_finite()));
}

#[test]
fn box_against_box_a_dropped_box_rests_on_an_immovable_one_and_boxes_stack() {
    let ground = flat_ground(50);
    let mut boxes = vec![
        create_box(&[500.0, 105.0, 500.0], &[20.0, 10.0, 20.0], 0.0, &[0.0; 3]),
        create_box(&[500.0, 113.0, 500.0], &[6.0, 4.0, 6.0], 10.0, &[0.0; 3]),
        create_box(&[500.5, 118.0, 500.0], &[4.0; 3], 5.0, &[0.0; 3]),
    ];
    boxes[1].vel[1] = -0.5;
    boxes[2].vel[1] = -0.5;
    for _ in 0..600 {
        for b in boxes.iter_mut() {
            step_box(b, &ground, DT);
        }
        for a in 0..boxes.len() {
            for b in a + 1..boxes.len() {
                let (lo, hi) = boxes.split_at_mut(b);
                collide_boxes(&mut lo[a], &mut hi[0], DT, None);
            }
        }
        for b in boxes.iter_mut() {
            post_step_box(b, &ground);
        }
    }
    let (lower, upper) = (&boxes[1], &boxes[2]);
    assert!((lower.pos[1] - 2.0 - 110.0).abs() < 0.5, "lower box bottom at {}", lower.pos[1] - 2.0);
    assert!((upper.pos[1] - 2.0 - (lower.pos[1] + 2.0)).abs() < 0.5, "upper box bottom at {}", upper.pos[1] - 2.0);
    assert_eq!(boxes[0].pos, [500.0, 105.0, 500.0], "the base never moves");
    let mut a = create_box(&[0.0; 3], &[4.0; 3], 0.0, &[0.0; 3]);
    let mut b = create_box(&[1.0, 0.0, 0.0], &[4.0; 3], 0.0, &[0.0; 3]);
    collide_boxes(&mut a, &mut b, DT, None);
    assert_eq!(a.depths, [-9999.0; 8]);
}

fn settle(ground: &TerrainGround, trucks: &mut [&mut (Mtm2TruckState, Mtm2TruckParams)], n: usize) {
    let c = ctx(ground, false);
    for _ in 0..n {
        for t in trucks.iter_mut() {
            step_truck(&mut t.0, &t.1, &c, DT);
            post_step_truck(&mut t.0, &t.1, ground, DT);
        }
    }
}

#[test]
fn wheels_against_wheels_side_by_side_the_tyres_push_the_trucks_apart() {
    let ground = flat_ground(50);
    let mut a = trk_truck([1000.0, 106.2, 1000.0], 0.0);
    let mut b = trk_truck([1100.0, 106.2, 1000.0], 0.0);
    settle(&ground, &mut [&mut a, &mut b], 90);
    b.0.pos[0] = a.0.pos[0] + 9.0;
    b.0.bvel[0] = -5.0;
    let gap0 = b.0.pos[0] - a.0.pos[0];
    pair(&mut a, &mut b);
    assert!(b.0.pos[0] - a.0.pos[0] > gap0, "pushed apart: {} ft (was {gap0})", b.0.pos[0] - a.0.pos[0]);
    assert!(a.0.ext_force[0] < 0.0 && b.0.ext_force[0] > 0.0, "forces {}, {}", a.0.ext_force[0], b.0.ext_force[0]);
    let mut c = trk_truck([1200.0, 106.2, 1000.0], 0.0);
    let mut d = trk_truck([1300.0, 106.2, 1000.0], 0.0);
    settle(&ground, &mut [&mut c, &mut d], 90);
    d.0.pos[0] = c.0.pos[0] + 13.0;
    d.0.bvel[0] = -5.0;
    pair(&mut c, &mut d);
    assert_eq!(c.0.ext_force[0], 0.0);
    assert_eq!(d.0.pos[0] - c.0.pos[0], 13.0);
}

#[test]
fn ramp_walls_a_truck_driving_into_a_ramps_side_stops_at_it_one_driving_up_the_slope_climbs() {
    let mut ground = flat_ground(50);
    let ramp = create_ramp(&ramp_src([500.0, 100.0, 500.0], 0.0, [40.0, 20.0, 10.0]), None).unwrap();
    ground.ramps.push(ramp.clone());
    let c = ctx(&ground, false);
    let run = |pos: T3, heading: f64, steps: usize| {
        let (mut s, p) = trk_truck(pos, heading);
        for _ in 0..60 {
            step_truck(&mut s, &p, &c, DT);
            post_step_truck(&mut s, &p, &ground, DT);
        }
        s.bvel[2] = 20.0;
        let mut max_y: f64 = 0.0;
        for _ in 0..steps {
            step_truck(&mut s, &p, &c, DT);
            collide_truck_ramp(&ramp, &mut s, &p, None);
            post_step_truck(&mut s, &p, &ground, DT);
            max_y = max_y.max(s.pos[1]);
        }
        (s, max_y)
    };
    let (side, _) = run([460.0, 106.2, 505.0], PI / 2.0, 150);
    let nose = side.pos[0] + 9.2;
    assert!(nose < 491.0, "the truck's nose went through the side wall to x {nose}");
    let (up, max_y) = run([500.0, 106.2, 450.0], 0.0, 150);
    assert!(max_y > 108.0, "climbed to {max_y}");
    assert!(up.pos[2] > 480.0, "went up the ramp to z {}", up.pos[2]);
}

// The edge system (14.26).

fn edge_truck() -> (Mtm2TruckState, Mtm2TruckParams) {
    let p = params_with(&TRK_HULL);
    let mut s = create_truck_state(&[1000.0, 106.0, 1000.0], 0.0, gear::NEUTRAL, Some(&p));
    for (i, t) in s.tires.iter_mut().enumerate() {
        t.hub = p.hubs[i];
        t.penetration = -9999.0;
    }
    s.depths = [-9999.0; 16];
    (s, p)
}

const STILL: EdgeObstacle =
    EdgeObstacle { pos: [0.0; 3], matrix: [1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0], vel: [0.0; 3], rates: [0.0; 3] };

fn up(_x: f64, _z: f64) -> T3 {
    [0.0, 1.0, 0.0]
}

fn edge_ctx() -> EdgeContext<'static> {
    EdgeContext { ground_normal: &up, dt: DT, max_depth_radii: None }
}

#[test]
fn edge_against_the_hull_box_a_crossing_becomes_a_hull_contact_at_the_nearest_corner() {
    let (mut s, p) = edge_truck();
    let (y, z) = (106.0 + 1.5, 1000.0 + 6.0);
    let es = create_edge_state();
    let ob = EdgeObstacle { pos: [1000.0, 100.0, 1000.0], ..STILL };
    edge_against_truck(&[980.0, y, z], &[1020.0, y, z], &ob, &mut s, &p, &es, &edge_ctx());
    let hits: Vec<usize> = (0..16).filter(|&j| s.depths[j] > -9999.0).collect();
    assert!(!hits.is_empty(), "a hull contact");
    for &j in &hits {
        assert_eq!(s.normals[j * 3..j * 3 + 3], [0.0, 1.0, 0.0]);
        assert!(j <= 3, "a front corner, slot {}", j + 1);
        assert!(s.contact_points[j * 3 + 2] > 0.0);
    }
    let (mut s2, p2) = edge_truck();
    edge_against_truck(&[980.0, y, 1100.0], &[1020.0, y, 1100.0], &STILL, &mut s2, &p2, &es, &edge_ctx());
    assert!(s2.depths.iter().all(|&d| d == -9999.0));
}

#[test]
fn edge_as_ground_for_a_wheel_only_with_an_effective_mass_of_1_or_more() {
    let (mut s, p) = edge_truck();
    let a = p.hubs[0];
    let y_edge = 106.0 + a[1] - p.tire_radius_ft + 1.0;
    let (w0, w1) = ([1000.0 + a[0], y_edge, 1000.0 + a[2] - 5.0], [1000.0 + a[0], y_edge, 1000.0 + a[2] + 5.0]);
    let mut es = create_edge_state();
    edge_against_truck(&w0, &w1, &STILL, &mut s, &p, &es, &edge_ctx());
    assert_eq!(s.tires[0].penetration, -9999.0, "no test A without an effective mass");
    let (mut s2, p2) = edge_truck();
    es.m_eff = 300.0;
    edge_against_truck(&w0, &w1, &STILL, &mut s2, &p2, &es, &edge_ctx());
    near(s2.tires[0].penetration, 1.0, 1e-9);
    assert!(s2.tires[0].on_ground);
    near(s2.tires[0].lever, p.tire_radius_ft.hypot(a[0]), 1e-9);
}

#[test]
fn edge_against_a_tyres_side_the_truck_is_pushed_back_unless_the_other_body_is_the_mover() {
    let run = |mover: i32| {
        let (mut s, p) = edge_truck();
        let c = s.tires[0].hub;
        let x = 1000.0 + c[0] + p.tire_width_ft / 2.0 - 0.5;
        s.bvel[0] = 10.0;
        let es = EdgeState { mover, m_eff: 0.0, ..create_edge_state() };
        let f = edge_against_truck(
            &[x, 106.0 + c[1] - 10.0, 1000.0 + c[2]],
            &[x, 106.0 + c[1] + 10.0, 1000.0 + c[2]],
            &STILL,
            &mut s,
            &p,
            &es,
            &edge_ctx(),
        );
        (s, f)
    };
    let (a, fa) = run(2);
    assert!(a.pos[0] < 1000.0, "pushed back: x {}", a.pos[0]);
    assert!(fa.is_some(), "a force record");
    let (b, _) = run(1);
    assert_eq!(b.pos[0], 1000.0, "the mover is the other body: the truck stays");
}

// Top-crush cars (14.27).

fn crush_src(size: T3, size2: T3, y: f64) -> TopCrushSource {
    TopCrushSource {
        position_ft: [500.0, y, 500.0],
        position2_ft: [500.0, 0.0, 500.0],
        size_ft: Some(size),
        size2_ft: Some(size2),
        ..Default::default()
    }
}

fn crush_car() -> SimTopCrush {
    create_top_crush(&crush_src([16.0, 8.0, 5.0], [10.0, 7.0, 9.0], 102.5), None, None, 8192.0)
}

/// A small truck whose 12 hull points sit 1 ft around its origin, so they all land on the cab roof.
fn crush_truck(y: f64, fall: f64) -> (Mtm2TruckState, Mtm2TruckParams) {
    let pts: Vec<T3> =
        (0..12).map(|k| [if k % 2 == 1 { 1.0 } else { -1.0 }, 0.0, if k < 6 { 1.0 } else { -1.0 }]).collect();
    let p = params_with(&pts);
    let mut s = create_truck_state(&[500.0, y, 500.0], 0.0, gear::NEUTRAL, Some(&p));
    for t in s.tires.iter_mut() {
        t.penetration = -9999.0;
        t.hub[1] = 50.0;
    }
    s.depths = [-9999.0; 16];
    s.bvel[1] = -fall;
    (s, p)
}

fn crush_ctx() -> TopCrushContext<'static> {
    TopCrushContext { edge: edge_ctx(), edges: create_edge_state() }
}

#[test]
fn top_crush_setup_the_cab_stands_on_the_bodys_bottom_the_radius_mixes_the_parts() {
    let car = crush_car();
    near(car.pos2[1], 102.5 - 2.5 + 4.5, 1e-12);
    near(car.radius, (9.0f64 * 9.0 + 16.0 * 16.0 + 8.0 * 8.0).sqrt(), 1e-12);
    assert_eq!(car.crush, 0.0);
}

#[test]
fn crushing_15_percent_of_the_depth_beyond_0_625_ft_comes_off_the_cab_roof_per_contact() {
    let mut car = crush_car();
    let (mut s, p) = crush_truck(105.0, 200.0);
    collide_truck_top_crush(&mut car, &mut s, &p, &mut crush_ctx());
    let mut top: f64 = 4.5;
    for _ in 0..12 {
        let d = top - 2.5;
        if d > 0.625 {
            top -= 0.15 * (d - 0.625);
        }
    }
    near(car.cab.top, top, 1e-9);
    near(car.crush, 1.0 - (top + 4.5) / 9.0, 1e-9);
    assert_eq!(car.body.top, 2.5, "the body never crushes");
}

#[test]
fn crushing_stops_at_the_bodys_top_plus_0_25_ft() {
    let mut car = create_top_crush(&crush_src([16.0, 8.0, 5.0], [10.0, 7.0, 5.4], 102.5), None, None, 8192.0);
    for _ in 0..50 {
        let (mut s, p) = crush_truck(102.5, 400.0);
        collide_truck_top_crush(&mut car, &mut s, &p, &mut crush_ctx());
    }
    near(car.crush, 1.0 - (5.0 + 0.25) / 5.4, 1e-9);
    near(car.cab.top, 2.5 - 0.2 + 0.25, 1e-9);
}

#[test]
fn a_truck_dropped_onto_a_top_crush_car_rests_on_it_and_flattens_the_cab() {
    let ground = flat_ground(50);
    let mut car = create_top_crush(&crush_src([30.0, 14.0, 3.0], [26.0, 12.0, 6.0], 101.5), None, None, 8192.0);
    let p = params_with(&TRK_HULL);
    let mut s = create_truck_state(&[500.0, 118.0, 500.0], 0.0, gear::NEUTRAL, Some(&p));
    let c = ctx(&ground, false);
    let mut cctx = crush_ctx();
    for _ in 0..240 {
        step_truck(&mut s, &p, &c, DT);
        collide_truck_top_crush(&mut car, &mut s, &p, &mut cctx);
        post_step_truck(&mut s, &p, &ground, DT);
    }
    assert!(s.pos.iter().all(|v| v.is_finite()));
    assert!(car.crush > 0.0, "the cab is crushed");
    assert!(car.crush <= 1.0 - (3.0 + 0.25) / 6.0 + 1e-9);
    let mut on_ground = create_truck_state(&[600.0, 108.0, 600.0], 0.0, gear::NEUTRAL, Some(&p));
    for _ in 0..240 {
        step_truck(&mut on_ground, &p, &c, DT);
        post_step_truck(&mut on_ground, &p, &ground, DT);
    }
    assert!(s.pos[1] > on_ground.pos[1] + 1.0, "on the car at {}, on the ground at {}", s.pos[1], on_ground.pos[1]);
}

#[test]
fn a_truck_under_a_bridge_of_ground_boxes_is_not_thrown_up_by_it_one_on_it_is_carried() {
    let (mut ra0, mut ra1) = (vec![50u8; 65536], vec![50u8; 65536]);
    for col in 10..=20 {
        for row in [15, 16] {
            ra0[row * 256 + col] = 56;
            ra1[row * 256 + col] = 58;
        }
    }
    let ground = flat_ground(50);
    let c = ctx(&ground, false);
    let run = |start: T3, steps: usize| {
        let (mut s, p) = trk_truck(start, 0.0);
        s.bvel[2] = 40.0;
        let (mut highest, mut lowest) = (f64::NEG_INFINITY, f64::INFINITY);
        for _ in 0..steps {
            step_truck(&mut s, &p, &c, DT);
            for mut b in boxes_around(&ra0, &ra1, s.pos[0], s.pos[2]) {
                collide_truck_immovable_box(&mut s, &p, &mut b, DT, None);
            }
            post_step_truck(&mut s, &p, &ground, DT);
            highest = highest.max(s.pos[1]);
            lowest = lowest.min(s.pos[1]);
        }
        (s, highest, lowest)
    };
    let (under, highest, _) = run([500.0, 106.0, 400.0], 420);
    assert!(under.pos[2] > 560.0, "drove through to z {}", under.pos[2]);
    assert!(highest < 107.5, "never lifted: highest {highest} ft over ground at 100");
    let (mut on, p) = trk_truck([400.0, 123.0, 512.0], PI / 2.0);
    for _ in 0..200 {
        step_truck(&mut on, &p, &c, DT);
        for mut b in boxes_around(&ra0, &ra1, on.pos[0], on.pos[2]) {
            collide_truck_immovable_box(&mut on, &p, &mut b, DT, None);
        }
        post_step_truck(&mut on, &p, &ground, DT);
    }
    assert!(on.pos[1] > 120.0 && on.pos[1] < 124.0, "rests on the deck at {}", on.pos[1]);
    assert!(on.tires.iter().all(|t| t.on_ground), "on its wheels");
}

#[test]
fn a_ground_box_taller_than_the_hub_is_a_wall_a_low_one_is_climbed() {
    let run = |step_ft: u8| {
        let (ra0, mut ra1) = (vec![50u8; 65536], vec![50u8; 65536]);
        for col in 5..=25 {
            ra1[16 * 256 + col] = 50 + step_ft / 2;
        }
        let ground = flat_ground(50);
        let c = ctx(&ground, false);
        let (mut s, p) = trk_truck([500.0, 106.0, 440.0], 0.0);
        let mut highest = f64::NEG_INFINITY;
        for _ in 0..480 {
            s.bvel[2] = s.bvel[2].max(20.0);
            step_truck(&mut s, &p, &c, DT);
            for mut b in boxes_around(&ra0, &ra1, s.pos[0], s.pos[2]) {
                collide_truck_immovable_box(&mut s, &p, &mut b, DT, None);
            }
            post_step_truck(&mut s, &p, &ground, DT);
            highest = highest.max(s.pos[1]);
        }
        (s, highest)
    };
    let (wall, highest) = run(8);
    assert!(wall.pos[2] < 512.0, "held at the wall: z {}", wall.pos[2]);
    assert!(highest < 108.0, "never on top: highest {highest}");
    let (curb, _) = run(2);
    assert!(curb.pos[2] > 560.0, "over the curb: z {}", curb.pos[2]);
}

#[test]
fn ground_boxes_of_a_level_whose_height_step_is_not_2_ft() {
    let (mut ra0, mut ra1) = (vec![0u8; 65536], vec![0u8; 65536]);
    ra0[5 * 256 + 5] = 10;
    ra1[5 * 256 + 5] = 20;
    let mtm = boxes_around(&ra0, &ra1, 5.0 * 32.0 + 16.0, 5.0 * 32.0 + 16.0);
    assert_eq!([mtm[0].pos[1], mtm[0].half[1]], [30.0, 10.0]);
    let mut hb = Vec::new();
    ground_boxes_around(&ra0, &ra1, 5.0 * 32.0 + 16.0, 5.0 * 32.0 + 16.0, &mut hb, 1.5, 256, 0.0).unwrap();
    assert_eq!([hb[0].pos[1], hb[0].half[1]], [22.5, 7.5]);
}

#[test]
fn a_wall_face_stops_a_truck_driven_at_it_and_only_over_the_triangle() {
    let (lo, hi) = (100.0, 120.0);
    let out = [0.0, 0.0, -1.0];
    let faces = [
        create_face(&[980.0, lo, 1030.0], &[1020.0, lo, 1030.0], &[1020.0, hi, 1030.0], Some(&out)).unwrap(),
        create_face(&[980.0, lo, 1030.0], &[1020.0, hi, 1030.0], &[980.0, hi, 1030.0], Some(&out)).unwrap(),
    ];
    assert_eq!(faces[0].normal.map(|v| v + 0.0), [0.0, 0.0, -1.0]);
    let run = |x: f64| {
        let mut t = Scene::new([x, 106.2, 1000.0], vec![], 0.0);
        for _ in 0..60 {
            t.step(&mut |_| {});
        }
        let mut furthest = f64::NEG_INFINITY;
        let c = ctx(&t.ground, true);
        for i in 0..240 {
            t.state.bvel[2] = t.state.bvel[2].max(if i < 120 { 60.0 } else { 0.0 });
            step_truck(&mut t.state, &t.params, &c, DT);
            for f in &faces {
                collide_truck_face(&mut t.state, &t.params, f, DT);
            }
            post_step_truck(&mut t.state, &t.params, &t.ground, DT);
            furthest = furthest.max(t.state.pos[2]);
        }
        furthest
    };
    let stopped = run(1000.0);
    assert!(stopped < 1030.0, "the truck's centre reached z {stopped}, past the wall");
    let beside = run(1050.0);
    assert!(beside > 1060.0, "beside the wall the truck stopped at z {beside}");
}

#[test]
fn a_face_takes_its_side_from_outward_and_one_with_no_area_is_none() {
    let f = create_face(&[0.0; 3], &[1.0, 0.0, 0.0], &[0.0, 1.0, 0.0], Some(&[0.0, 0.0, -5.0])).unwrap();
    assert_eq!(f.normal.map(|v| v + 0.0), [0.0, 0.0, -1.0]);
    assert!(create_face(&[0.0; 3], &[1.0, 0.0, 0.0], &[2.0, 0.0, 0.0], None).is_none());
}

#[test]
fn a_boxs_contact_is_reported_only_when_the_truck_touches_it_not_when_it_lands_hard_beside_it() {
    let mut fence = create_box(&[1000.0 + 3.67 + 2.0 + 4.5, 105.0, 1000.0], &[1.0, 10.0, 60.0], 0.0, &[0.0; 3]);
    let mut t = Scene::new([1000.0, 116.0, 1000.0], vec![], 0.0);
    t.state.bvel[1] = -40.0;
    let c = ctx(&t.ground, true);
    let mut touches = 0;
    for _ in 0..90 {
        step_truck(&mut t.state, &t.params, &c, DT);
        if collide_truck_immovable_box(&mut t.state, &t.params, &mut fence, DT, None).is_some() {
            touches += 1;
        }
        post_step_truck(&mut t.state, &t.params, &t.ground, DT);
    }
    assert_eq!(touches, 0, "the landing beside the fence is no contact with it");
    let mut hardest = 0.0;
    for _ in 0..120 {
        if hardest != 0.0 {
            break;
        }
        let right = t.state.matrix;
        t.state.bvel[0] = 20.0 * right[0];
        step_truck(&mut t.state, &t.params, &c, DT);
        if let Some(hit) = collide_truck_immovable_box(&mut t.state, &t.params, &mut fence, DT, None) {
            hardest = f64::max(hardest, hit.speed + 1e-9);
        }
        post_step_truck(&mut t.state, &t.params, &t.ground, DT);
    }
    assert!(hardest > 1.0, "the truck sliding into the fence touches it, closing at {hardest} ft/s");
}
