//! Port of OpenPhotex test/sim-cp4-keyframed.test.ts: Community Patch 4 beta 0.54 hotfix 2's keyframed collision
//! shapes (OpenMTM2 docs/CP4_EXE_ANALYSIS.md 20; its author published no source code): a synthetic animated cube (two
//! frames, 2 ft apart in height), its pose on the 16.16 clock, hits where it is now, the surface's velocity, the entry
//! side; and a truck riding a moving deck. Also the drag grip half of test/sim-cp4-rules.test.ts's computer grip test
//! (beta 0.54: only CP4's classic drag AI grips harder, online or on a version 6 world).

#![allow(clippy::needless_range_loop)]

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::cp4::coll_shape::{ray_query, shape_usable, CollShape};
use openphotex_sim::cp4::kf_shape::*;
use openphotex_sim::cp4::rules::{cp4_triangle_rules, CP4_TRIANGLES};
use openphotex_sim::mtm2::*;
use std::sync::Arc;

/// The 12 triangles of a box centred on `c`, half extents h.
fn box_tris(h: T3, c: T3) -> Vec<f32> {
    let [x, y, z] = h;
    let v: [T3; 8] =
        [[-x, -y, -z], [x, -y, -z], [x, y, -z], [-x, y, -z], [-x, -y, z], [x, -y, z], [x, y, z], [-x, y, z]];
    let quads = [[0, 3, 2, 1], [4, 5, 6, 7], [0, 4, 7, 3], [1, 2, 6, 5], [3, 7, 6, 2], [0, 1, 5, 4]];
    let mut out = Vec::new();
    for [a, b, cc, d] in quads {
        for t in [[a, b, cc], [a, cc, d]] {
            for k in t {
                out.extend([(v[k][0] + c[0]) as f32, (v[k][1] + c[1]) as f32, (v[k][2] + c[2]) as f32]);
            }
        }
    }
    out
}

/// One second a frame, 16.16.
const SECOND: f64 = 65536.0;

fn close(a: f64, b: f64, eps: f64) -> bool {
    (a - b).abs() <= eps
}

/// A 4 ft cube, frame 0 centred at the origin, frame 1 2 ft higher.
fn cube() -> CollShape {
    build_keyframed_shape(&[box_tris([2.0; 3], [0.0; 3]), box_tris([2.0; 3], [0.0, 2.0, 0.0])], SECOND).unwrap()
}

fn kf(s: &CollShape) -> &KfShape {
    s.kf.as_ref().unwrap()
}

#[test]
fn the_pose_cp4s_frames_and_16_16_catmull_rom_weights() {
    let p0 = keyframe_pose(0.0, 4, SECOND);
    assert_eq!(p0.frames, [3, 0, 1, 2]);
    assert_eq!(p0.weights, [0, 65536, 0, 0]);
    // Half way through frame 1: t = 0.5, the cubic's -1/16, 9/16, 9/16, -1/16.
    let half = keyframe_pose(SECOND * 1.5, 4, SECOND);
    assert_eq!(half.frames, [0, 1, 2, 3]);
    assert_eq!(half.weights, [-4096, 36864, 36864, -4096]);
    // The last frame wraps to the first two; the counter runs mod frames x frame time.
    let last = keyframe_pose(SECOND * (4.0 + 3.25), 4, SECOND);
    assert_eq!(last.counter, SECOND * 3.25);
    assert_eq!(last.frames, [2, 3, 0, 1]);
    let sum: i32 = last.weights.iter().sum();
    assert!(sum <= 65536);
    assert!(sum >= 65532);
}

#[test]
fn the_shape_swept_bounds_its_grid_one_closed_part_posed_between_the_frames() {
    let s = cube();
    // The tops run 2..4 ft: widened by max(0.25, 0.25 x 2) = 0.5.
    assert!(close(s.max[1], 4.5, 1e-6) && close(s.min[1], -2.5, 1e-6), "{} {}", s.min[1], s.max[1]);
    assert!(close(s.max[0], 2.25, 1e-6), "{}", s.max[0]);
    assert!(shape_usable(Some(&s)) && s.grid.is_some());
    assert_eq!(kf(&s).part_count, 1);
    assert_eq!(kf(&s).part_closed[0], 1);
    // Two frames on the spline: half way the cube is 1 ft up.
    pose_keyframed_shape(&s, SECOND / 2.0);
    let hit = ray_query(&s, &[0.3, 10.0, 0.2], &[0.0, -1.0, 0.0], 20.0).unwrap();
    assert!(close(hit.t, 10.0 - 3.0, 1e-3), "top at {}", 10.0 - hit.t);
    // A flat animated plate still collides by its triangles (the gate skips the hull).
    let plate = build_keyframed_shape(
        &[vec![0.0f32, 0.0, 0.0, 4.0, 0.0, 0.0, 4.0, 0.0, 4.0], vec![0.0, 1.0, 0.0, 4.0, 1.0, 0.0, 4.0, 1.0, 4.0]],
        SECOND,
    )
    .unwrap();
    assert!(shape_usable(Some(&plate)));
}

#[test]
fn the_surfaces_velocity_the_motion_over_one_tick_none_across_a_jump() {
    let s = cube();
    let at = SECOND / 4.0;
    pose_keyframed_shape(&s, at);
    pose_keyframed_shape(&s, at + KF_TICK);
    let top = ray_query(&s, &[0.5, 10.0, 0.5], &[0.0, -1.0, 0.0], 20.0).unwrap();
    let v = keyframed_point_velocity(&s, top.tri, &top.point);
    // On the two-frame loop the frames are [1, 0, 1, 0]: the cube stands 2 (w0 + w2) ft up.
    let y = |c: f64| {
        let w = keyframe_pose(c, 2, SECOND).weights;
        2.0 * (w[0] + w[2]) as f64 / 65536.0
    };
    let expected = (y(at + KF_TICK) - y(at)) / 0.04;
    assert!(close(v[1], expected, 1e-4), "{} vs {expected}", v[1]);
    assert!(v[1] > 0.0 && close(v[0], 0.0, 1e-6) && close(v[2], 0.0, 1e-6));
    // A clock that did not move on by one tick: nothing moves.
    pose_keyframed_shape(&s, at + 10.0 * KF_TICK);
    let still = keyframed_point_velocity(&s, top.tri, &top.point);
    assert_eq!(still.map(|x| x + 0.0), [0.0, 0.0, 0.0]);
}

#[test]
fn inside_a_part_the_swept_crossing_and_the_entry_side() {
    let s = cube();
    pose_keyframed_shape(&s, 0.0);
    assert!(keyframed_inside(&s, 0, &[0.1, 0.2, 0.3], false));
    assert!(!keyframed_inside(&s, 0, &[0.1, 3.0, 0.3], false));
    // A point dropping through the top (y = 2) from above: the top face, from its front.
    let hit = keyframed_sweep(&s, &[0.5, 3.0, 0.5], &[0.5, 1.0, 0.5], false, None).unwrap();
    assert!(hit.side == 1.0 && close(hit.s, 0.5, 1e-6));
    let n = keyframed_entry_plane(&s, hit.tri as i64, hit.side, &[0.5, 1.0, 0.5]).unwrap();
    assert_eq!(n.normal.map(|x| x.round() + 0.0), [0.0, 1.0, 0.0]);
    assert!(close(n.depth, 1.0, 1e-6));
    // The tracker keeps the face it came in by, even once the bottom is nearer.
    let mut tr = create_kf_tracker();
    assert!(!update_kf_tracker(&s, &mut tr, 1.0, &[0.5, 3.0, 0.5]));
    assert!(update_kf_tracker(&s, &mut tr, 2.0, &[0.5, 1.5, 0.5]));
    assert!(update_kf_tracker(&s, &mut tr, 3.0, &[0.5, -1.5, 0.5]));
    let deep = keyframed_entry_contact(&s, tr.tri, tr.side, tr.part, &[0.5, -1.5, 0.5]).unwrap();
    assert_eq!(deep.normal.map(|x| x.round() + 0.0), [0.0, 1.0, 0.0]);
    // Capped at the part's thickness along the face (4 ft).
    assert!(close(deep.depth, 3.5, 1e-6), "{}", deep.depth);
    // Out of the part: forgotten.
    assert!(!update_kf_tracker(&s, &mut tr, 4.0, &[0.5, 5.0, 0.5]));
    assert_eq!(tr.part, -1);
    // A frame missed: no sweep, so no entry.
    let mut late = create_kf_tracker();
    update_kf_tracker(&s, &mut late, 10.0, &[0.5, 3.0, 0.5]);
    assert!(!update_kf_tracker(&s, &mut late, 12.0, &[0.5, 1.5, 0.5]));
    // The part's plane: the entry whose worst depth over every probe in it is least.
    let a = KfTracker { valid: true, tri: hit.tri as i64, side: 1.0, part: 0, last: [0.5, 1.5, 0.5], ..create_kf_tracker() };
    let side = keyframed_sweep(&s, &[3.0, 0.0, 0.5], &[1.5, 0.0, 0.5], false, None).unwrap();
    let b = KfTracker { valid: true, tri: side.tri as i64, side: side.side, part: 0, last: [1.5, 0.0, 0.5], ..create_kf_tracker() };
    let plane = keyframed_part_entry(&s, [&a, &b], 0).unwrap();
    assert_eq!(plane.0, side.tri as i64, "the side face: its worst depth 2.5 against the top's 2");
}

/// A one-point body for the solver.
#[derive(Clone)]
struct Body {
    points: [f64; 3],
    depths: [f64; 1],
    normals: [f64; 3],
    contact_vel: Option<[f64; 3]>,
    impact_force: f64,
}

impl ContactBody for Body {
    fn pos(&self) -> &[f64; 3] {
        &[0.0, 0.0, 0.0]
    }
    fn matrix(&self) -> &[f64; 9] {
        &[1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0]
    }
    fn bvel(&self) -> &[f64; 3] {
        &[0.0, 0.0, 5.0]
    }
    fn rates(&self) -> &[f64; 3] {
        &[0.0, 0.0, 0.0]
    }
    fn points(&self) -> &[f64] {
        &self.points
    }
    fn contact_points(&self) -> Option<&[f64]> {
        None
    }
    fn depths(&self) -> &[f64] {
        &self.depths
    }
    fn normals(&self) -> &[f64] {
        &self.normals
    }
    fn contact_count(&self) -> u32 {
        1
    }
    fn set_impact_force(&mut self, f: f64) {
        self.impact_force = f;
    }
    fn contact_vel(&self) -> Option<&[f64]> {
        self.contact_vel.as_ref().map(|a| &a[..])
    }
}

#[test]
fn contacts_on_a_moving_surface_the_solvers_friction_is_against_the_surface() {
    let rules = cp4_triangle_rules();
    let ground = create_terrain_ground(flat_terrain(50), None, 0, None, &rules);
    let run = |contact_vel: Option<[f64; 3]>| {
        let mut body =
            Body { points: [0.0, -1.0, 0.0], depths: [0.01], normals: [0.0, 1.0, 0.0], contact_vel, impact_force: 0.0 };
        solve_hull_contacts(&mut body, &[3000.0; 3], &ground, &[0.0, -320.0, 0.0], 10.0, 320.0, 0.04, None)
    };
    let still = run(None);
    let riding = run(Some([0.0, 0.0, 5.0]));
    assert!(still.force[2] < -1.0, "braked along z: {}", still.force[2]);
    assert!(riding.force[2].abs() < 1e-9, "no slide on a surface moving with it: {}", riding.force[2]);
    // A zero surface velocity is the game's own arithmetic.
    assert_eq!(run(Some([0.0; 3])), still);
}

#[test]
fn a_truck_on_a_keyframed_deck_its_support_carries_the_decks_velocity() {
    let ride = |rules: &Mtm2Rules| {
        let ground = create_terrain_ground(flat_terrain(50), None, 0, None, rules);
        let params = create_truck_params(
            &Mtm2TruckGeometry::default(),
            &Mtm2TruckSetup { difficulty: Some(difficulty::INTERMEDIATE), ..Default::default() },
        );
        // A 40 x 10 x 40 deck whose two frames are 16 ft apart along x, 4 s a frame: 6 ft/s half way through a frame,
        // where the 250th tick (10 s) is.
        let mut b = create_box(&[1000.0, 105.0, 1000.0], &[40.0, 10.0, 40.0], 0.0, &[0.0; 3]);
        b.box_type = 0;
        let kf = Arc::new(
            build_keyframed_shape(
                &[box_tris([20.0, 5.0, 20.0], [-8.0, 0.0, 0.0]), box_tris([20.0, 5.0, 20.0], [8.0, 0.0, 0.0])],
                4.0 * SECOND,
            )
            .unwrap(),
        );
        b.shape = Some(kf.clone());
        let mut state = create_truck_state(&[1000.0, 122.0, 1000.0], 0.0, gear::FIRST, Some(&params));
        let c = StepContext::new(&ground, true, difficulty::INTERMEDIATE, false);
        let mut clock = 0.0;
        pose_keyframed_shape(&kf, clock);
        for _ in 0..250 {
            clock += KF_TICK;
            pose_keyframed_shape(&kf, clock);
            step_truck(&mut state, &params, &c, 0.04);
            collide_truck_box(&mut state, &params, &mut b, 0.04, Some(rules));
            post_step_truck(&mut state, &params, &ground, 0.04);
        }
        state
    };
    let state = ride(&cp4_triangle_rules());
    assert!(state.tires.iter().all(|t| t.on_ground && t.support_source == Some(3)), "on the deck");
    let sv = state.support_vel.unwrap();
    // Up to a 1/65536 wobble a tick: CP4's truncated weights do not always add up to 1.
    for i in 0..4 {
        assert!(close(sv[i * 3], 6.0, 0.05) && close(sv[i * 3 + 1], 0.0, 0.01), "tire {i}: {:?}", &sv[i * 3..i * 3 + 3]);
    }
    // Without kfSurfaceVel the deck still holds the truck up, and no surface moves.
    let off_rules =
        Mtm2Rules { triangles: Some(TriangleCollisionRules { kf_surface_vel: false, ..CP4_TRIANGLES }), ..cp4_triangle_rules() };
    let off = ride(&off_rules);
    assert!(off.tires.iter().all(|t| t.support_source == Some(3)));
    assert!(off.support_vel.is_none_or_zero());
}

trait NoneOrZero {
    fn is_none_or_zero(&self) -> bool;
}

impl NoneOrZero for Option<[f64; 12]> {
    fn is_none_or_zero(&self) -> bool {
        self.map_or(true, |a| a.iter().all(|&v| v == 0.0))
    }
}

/// test/sim-cp4-rules.test.ts, "a computer truck grips 1.3 times harder offline, not online, and 1.5 times in drag
/// races": its drag half, as beta 0.54 changed it.
#[test]
fn a_computer_drag_truck_grips_harder_only_under_cp4s_classic_drag_ai() {
    let g0 = create_terrain_ground(flat_terrain(50), None, 0, None, &MTM2_RULES);
    let params = create_truck_params(
        &Mtm2TruckGeometry { scrape_points: Some(scrape_points()), ..Default::default() },
        &Mtm2TruckSetup { difficulty: Some(difficulty::INTERMEDIATE), ..Default::default() },
    );
    let mut settled = create_truck_state(&[4000.0, 103.5, 4000.0], 0.0, gear::FIRST, Some(&params));
    {
        let c = StepContext::new(&g0, false, difficulty::INTERMEDIATE, false);
        for _ in 0..240 {
            step_truck(&mut settled, &params, &c, 1.0 / 60.0);
            post_step_truck(&mut settled, &params, &g0, 1.0 / 60.0);
        }
    }
    let grip = |rules: &Mtm2Rules, online: bool, v6_world: bool| {
        let g = create_terrain_ground(flat_terrain(50), None, 0, None, rules);
        let mut state = settled.clone();
        let c = StepContext {
            drag_mode: true,
            online,
            v6_world,
            ..StepContext::new(&g, false, difficulty::ROOKIE, false)
        };
        step_truck(&mut state, &params, &c, 1.0 / 60.0);
        state.tires[0].grip
    };
    let base = grip(&MTM2_RULES, false, false);
    assert!(base > 0.0);
    // Beta 0.54: an offline drag on a classic world runs the new drag AI, with the player's grip.
    let offline = grip(&cp4_triangle_rules(), false, false);
    assert!((offline - base).abs() < 1e-12, "{}", offline / base);
    // The classic drag AI, online or on a version 6 world, still grips 1.5 times harder.
    for (online, v6) in [(true, false), (false, true)] {
        let classic = grip(&cp4_triangle_rules(), online, v6);
        assert!((classic / base - 1.5).abs() < 1e-9, "online {online} v6 {v6}: {}", classic / base);
    }
}
