//! Port of `src/sim/cp4/truck-tri.ts`: Community Patch 4's truck against a box's triangles (OpenMTM2
//! docs/CP4_EXE_ANALYSIS.md 11.4-11.8; its author published no source code, this is our reading of the binary).
//!
//! CP4 keeps MTM2's contact model (the deepest support wins at the tire, contacts 13 to 16, the push-out and the hull
//! solver) and swaps the four box-face routines of collide/truck_box.rs for queries against the model's triangles:
//! hull points, the wheel's support (nine spokes, a cylinder, a short hold), the tire's wall contact and the box's
//! corners against the wheels. Everything is in the game frame: feet, body x right, y up, z forward; a box's
//! triangles are in its own frame about its position.
//!
//! The TS keeps the cylinder's hold slots in a module-level WeakMap keyed by the box and the tire object. Here each
//! box keeps its slots (`SimBox::holds`), keyed by the tire's address: a truck state that is moved in memory between
//! ticks (not the usual case: trucks stay in their Vec) starts its holds afresh.

use crate::mtm2::collide::faces::{depth_inside, face_normal, nearest_face, HULL_ORDER};
use crate::mtm2::collide::r#box::{Hold, SimBox};
pub use crate::mtm2::collide::truck_pair::truck_mass;
use crate::mtm2::collide::truck_pair::{last_hub, push_point, touched, Pair, Touch, V3};
use crate::mtm2::constants::{Mtm2Rules, TriangleCollisionRules};
use crate::cp4::coll_shape::{
    cylinder_query, point_distance, ray_query, shape_usable, CollShape, ShapeCorners,
};
use crate::mtm2::math::{hypot2, hypot3, max, min, to_body, to_world, unit};
use crate::mtm2::truck::params::Mtm2TruckParams;
use crate::mtm2::truck::state::Mtm2TruckState;

fn dot(a: &[f64; 3], b: &[f64; 3]) -> f64 {
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}

/// Whether a box takes the triangle path under these rules (11.2).
pub fn triangle_box(b: &SimBox, rules: Option<&Mtm2Rules>) -> bool {
    let Some(rules) = rules else { return false };
    rules.collision_mode == Some(1)
        && rules.triangles.is_some()
        && !b.ground
        && b.box_type != -1
        && shape_usable(b.shape.as_deref())
}

fn shape_of(b: &SimBox) -> &CollShape {
    b.shape.as_deref().expect("a triangle box has a shape")
}

/// The box's height, ft (box +0x6C), and whether it is a small prop for a tire of radius `r` (11.1).
fn box_height(b: &SimBox) -> f64 {
    b.half[1] * 2.0
}

fn small_prop(b: &SimBox, rules: &Mtm2Rules, r: f64) -> bool {
    let h = box_height(b);
    h > 0.0 && h < rules.small_prop_ratio.unwrap_or(2.0) * r
}

// ---------- hull points 1-12 (11.7) ----------

/// Hull points 1 to 12 against the triangles: a ray from last step's reference point to each point now.
pub fn tri_hull_points(s: &mut Mtm2TruckState, b: &mut SimBox, pair: &mut Pair, dt: f64) {
    let m = s.matrix;
    let iv = to_world(&m, s.bvel[0], s.bvel[1], s.bvel[2]);
    let lift = to_world(&m, 0.0, s.points[2 * 3 + 1] * 0.5, 0.0);
    let reference = |s: &Mtm2TruckState, b: &SimBox| -> (V3, V3) {
        let rel = [s.pos[0] - b.pos[0], s.pos[1] - b.pos[1], s.pos[2] - b.pos[2]];
        let prev_ref = to_body(
            &b.matrix,
            rel[0] - (iv[0] - b.vel[0]) * dt + lift[0],
            rel[1] - (iv[1] - b.vel[1]) * dt + lift[1],
            rel[2] - (iv[2] - b.vel[2]) * dt + lift[2],
        );
        (rel, prev_ref)
    };
    let (mut rel, mut prev_ref) = reference(s, b);
    for j in 0..12 {
        let bm = b.matrix;
        let body = s.point(j);
        let w = to_world(&m, body[0], body[1], body[2]);
        let cur = to_body(&bm, rel[0] + w[0], rel[1] + w[1], rel[2] + w[2]);
        let ray = [cur[0] - prev_ref[0], cur[1] - prev_ref[1], cur[2] - prev_ref[2]];
        let l = hypot3(ray[0], ray[1], ray[2]);
        let (n, depth);
        if l == 0.0 {
            // A zero-length ray takes the box faces, as MTM2 (11.7).
            let Some(face) = nearest_face(&b.half, &prev_ref, &unit(&ray), true, &HULL_ORDER) else { continue };
            depth = depth_inside(&b.half, &cur, face);
            n = face_normal(face);
        } else {
            let Some(hit) = ray_query(shape_of(b), &prev_ref, &[ray[0] / l, ray[1] / l, ray[2] / l], l) else {
                continue;
            };
            n = hit.normal;
            depth = dot(&n, &[hit.point[0] - cur[0], hit.point[1] - cur[1], hit.point[2] - cur[2]]);
        }
        if depth <= s.depths[j] {
            continue;
        }
        let nw = to_world(&bm, n[0], n[1], n[2]);
        if depth > 0.0 {
            touched(&mut pair.touch, s, b, &nw);
        }
        if !pair.pushable {
            s.depths[j] = depth;
            s.set_normal(j, &nw);
        } else if depth > 0.0 && push_point(s, b, &body, &cur, &n, depth, pair, dt) {
            (rel, prev_ref) = reference(s, b);
        }
    }
}

// ---------- the wheel's support (11.4, 11.5) ----------

/// The nine spokes: cos and sin of the angle below the hub, and the sidewall (0, +1, -1).
const SPOKES: [[f64; 3]; 9] = [
    [1.0, 0.0, 0.0],
    [0.9239, 0.3827, 0.0], [0.9239, -0.3827, 0.0],
    [0.7071, 0.7071, 0.0], [0.7071, -0.7071, 0.0],
    [1.0, 0.0, 1.0], [1.0, 0.0, -1.0],
    [0.7071, 0.0, 1.0], [0.7071, 0.0, -1.0],
];

/// Clear every hold this box keeps (a box removed or reset).
pub fn clear_holds(b: &mut SimBox) {
    b.holds.clear();
}

#[derive(Clone, Copy)]
struct Support {
    normal_world: V3,
    penetration: f64,
    t: f64,
}

/// A support candidate from a hit on the triangles: the face's normal (box frame, facing the hub) and the point hit
/// (box frame). None when the face does not point up in the truck's frame or the profile rejects it.
fn support_from(
    s: &Mtm2TruckState, p: &Mtm2TruckParams, b: &SimBox, i: usize, side: f64, tr: &TriangleCollisionRules,
    n_box: &V3, hit_box: &V3,
) -> Option<(V3, f64)> {
    let (m, bm) = (&s.matrix, &b.matrix);
    let [ax, ay, az] = p.hubs[i];
    let (r, w) = (p.tire_radius_ft, p.tire_width_ft);
    let nw = to_world(bm, n_box[0], n_box[1], n_box[2]);
    let nt = to_body(m, nw[0], nw[1], nw[2]);
    // The face must point up at least 60 degrees in the truck's frame (n_in.y < -0.5).
    if !(nt[1] > 0.5) {
        return None;
    }
    let (in_y, in_z) = (-nt[1], -nt[2]);
    let l = hypot2(in_y, in_z);
    let (ny, nz) = if l == 0.0 { (1.0, 0.0) } else { (in_y / l, in_z / l) };
    let pp = [ax + side * w * 0.5, ay + r * ny, az + r * nz];
    let pw = to_world(m, pp[0], pp[1], pp[2]);
    let hw = to_world(bm, hit_box[0], hit_box[1], hit_box[2]);
    let hit_w = [b.pos[0] + hw[0], b.pos[1] + hw[1], b.pos[2] + hw[2]];
    let d = [hit_w[0] - (s.pos[0] + pw[0]), hit_w[1] - (s.pos[1] + pw[1]), hit_w[2] - (s.pos[2] + pw[2])];
    let mut pen = dot(&d, &nw) / nt[1];
    if tr.support_profile {
        // The wheel's own circle at the hit: within the tread (plus 0.5 ft) and inside the radius along z.
        let ht = to_body(m, hit_w[0] - s.pos[0], hit_w[1] - s.pos[1], hit_w[2] - s.pos[2]);
        let dz = ht[2] - az;
        if (ht[0] - ax).abs() > w * 0.5 + 0.5 || !(dz * dz < r * r) {
            return None;
        }
        pen = min(pen, ht[1] - ay + (r * r - dz * dz).sqrt());
    }
    Some((nw, pen))
}

/// The wheel's support from the box's triangles (11.4, 11.5): the nine spokes, then the cylinder, then the hold; the
/// winner goes to the tire under MTM2's rule that the deepest support wins.
pub fn tri_wheel_support(
    s: &mut Mtm2TruckState, p: &Mtm2TruckParams, b: &mut SimBox, i: usize, side: f64, touch: &mut Touch,
    rules: &Mtm2Rules,
) {
    let tr = rules.triangles.as_ref().expect("triangle rules");
    let (m, bm) = (s.matrix, b.matrix);
    let tire_key = &s.tires[i] as *const _ as usize;
    let [ax, ay, az] = p.hubs[i];
    let (r, w) = (p.tire_radius_ft, p.tire_width_ft);
    let from = last_hub(s, i);
    let art = s.axles[if i < 2 { 0 } else { 1 }].articulation;
    let off = to_world(&m, art.cos() * w * side * 0.5, art.sin() * w * side * 0.5, 0.0);
    // The inner sidewall plane, as MTM2's box support (11.4).
    let origin = to_body(&bm, from[0] - b.pos[0] + off[0], from[1] - b.pos[1] + off[1], from[2] - b.pos[2] + off[2]);

    let mut best: Option<Support> = None;
    let spokes = max(1.0, min(9.0, tr.support_spokes.trunc())) as usize;
    for spoke in SPOKES.iter().take(spokes) {
        let [cy, cz, sx] = *spoke;
        let e = to_world(&m, ax + sx * w * 0.5, ay - r * cy, az + r * cz);
        let vec = [s.pos[0] + e[0] - from[0], s.pos[1] + e[1] - from[1], s.pos[2] + e[2] - from[2]];
        let l = hypot3(vec[0], vec[1], vec[2]);
        if l == 0.0 {
            continue;
        }
        let dir = to_body(&bm, vec[0] / l, vec[1] / l, vec[2] / l);
        let Some(hit) = ray_query(shape_of(b), &origin, &dir, l) else { continue };
        let Some((nw, pen)) = support_from(s, p, b, i, side, tr, &hit.normal, &hit.point) else { continue };
        let Some(cur) = best else {
            best = Some(Support { normal_world: nw, penetration: pen, t: hit.t });
            continue;
        };
        let pick = if tr.support_profile { 0 } else { tr.support_pick };
        let better = match pick {
            1 => hit.t < cur.t,
            2 => pen < cur.penetration,
            _ => pen > cur.penetration,
        };
        if better {
            best = Some(Support { normal_world: nw, penetration: pen, t: hit.t });
        }
    }

    if best.is_none() && tr.support_cylinder {
        let axis = to_body(&bm, m[0], m[3], m[6]);
        let hit = cylinder_query(shape_of(b), &origin, &axis, r, w * 0.5, tr.support_slack_ft, tr.cylinder_tread_clip);
        if let Some(hit) = hit.filter(|h| h.penetration > 0.0) {
            if let Some((nw, pen)) = support_from(s, p, b, i, side, tr, &hit.normal, &hit.point).filter(|c| c.1 > 0.0) {
                best = Some(Support { normal_world: nw, penetration: pen, t: 0.0 });
                if tr.support_cyl_hold_ticks > 0.0 {
                    let hold = Hold { normal: nw, penetration: pen, pos: s.pos, ticks: tr.support_cyl_hold_ticks };
                    match b.holds.iter_mut().find(|(k, _)| *k == tire_key) {
                        Some(slot) => slot.1 = hold,
                        None => b.holds.push((tire_key, hold)),
                    }
                }
            }
        }
        if best.is_none() && tr.support_cyl_hold_ticks > 0.0 {
            if let Some((_, h)) = b.holds.iter_mut().find(|(k, _)| *k == tire_key) {
                if h.ticks > 0.0 && hypot3(s.pos[0] - h.pos[0], s.pos[1] - h.pos[1], s.pos[2] - h.pos[2]) <= r {
                    best = Some(Support {
                        normal_world: h.normal,
                        penetration: (h.penetration * h.ticks) / tr.support_cyl_hold_ticks,
                        t: 0.0,
                    });
                    h.ticks -= 1.0;
                }
            }
        }
    }
    let Some(best) = best else { return };

    let mut pen = best.penetration;
    if tr.support_compr_max_ft > 0.0
        && pen > tr.support_compr_max_ft
        && (!tr.support_clamp_small || small_prop(b, rules, r))
    {
        pen = tr.support_compr_max_ft;
    }
    if !(s.tires[i].penetration < pen) {
        return;
    }
    if pen > 0.0 {
        let t = &mut s.tires[i];
        t.normal = best.normal_world;
        t.on_ground = true;
        t.prop_height = box_height(b);
        t.support_source = Some(3);
        touched(touch, s, b, &best.normal_world);
    }
    let t = &mut s.tires[i];
    t.penetration = pen;
    t.lever = hypot2(r, ax + side * w * 0.5);
}

// ---------- the tire's wall contact (11.6) ----------

/// The nine wall rays: down, forward, sidewall (times r, r, w/2) in the articulated axle frame.
const WALL_RAYS: [[f64; 3]; 9] = [
    [1.0, 0.0, 0.0],
    [0.7071, 0.7071, 0.0], [0.7071, -0.7071, 0.0],
    [0.0, 1.0, 0.0], [0.0, -1.0, 0.0],
    [1.0, 0.0, 1.0], [1.0, 0.0, -1.0],
    [0.0, 0.0, 1.0], [0.0, 0.0, -1.0],
];

fn smoothstep(x: f64) -> f64 {
    if x <= 0.0 {
        0.0
    } else if x >= 1.0 {
        1.0
    } else {
        (3.0 - 2.0 * x) * x * x
    }
}

#[derive(Clone, Copy)]
struct WallContact {
    n_box: V3,
    nw: V3,
    n_truck: V3,
    point: V3,
    p_world: V3,
    pb: V3,
    hit_w: V3,
    depth: f64,
}

/// Tire `i`'s wall contact (point 13 + i) against the box's triangles.
pub fn tri_tire_wall(
    s: &mut Mtm2TruckState, p: &Mtm2TruckParams, b: &mut SimBox, i: usize, pair: &mut Pair, dt: f64,
    rules: &Mtm2Rules,
) {
    let tr = rules.triangles.as_ref().expect("triangle rules");
    let (m, bm) = (s.matrix, b.matrix);
    let (r, w) = (p.tire_radius_ft, p.tire_width_ft);
    let hub = s.tires[i].hub;
    let hub_w = to_world(&m, hub[0], hub[1], hub[2]);
    let hub_now = [s.pos[0] + hub_w[0], s.pos[1] + hub_w[1], s.pos[2] + hub_w[2]];
    let from = last_hub(s, i);
    let box_last = [b.pos[0] - b.vel[0] * dt, b.pos[1] - b.vel[1] * dt, b.pos[2] - b.vel[2] * dt];
    let origin = to_body(&bm, from[0] - box_last[0], from[1] - box_last[1], from[2] - box_last[2]);
    let art = s.axles[if i < 2 { 0 } else { 1 }].articulation;
    let (ca, sa) = (art.cos(), art.sin());
    let pushable = pair.pushable;
    let (spos, bpos) = (s.pos, b.pos);

    // The tire's contact point for a face normal (box frame, facing the hub): MTM2's rule with r_eff (11.6).
    let contact_for = |n_box: &V3, hit_box: &V3| -> WallContact {
        let nw = to_world(&bm, n_box[0], n_box[1], n_box[2]);
        let n = to_body(&m, nw[0], nw[1], nw[2]);
        let reach = r * max(n[2].atan2(n[1]).sin().abs(), n[0].atan2(n[1]).sin().abs());
        let side = if -n[0] > 0.0 { 1.0 } else { -1.0 };
        let l = hypot2(n[1], n[2]);
        let (ny, nz) = if l == 0.0 { (1.0, 0.0) } else { (-n[1] / l, -n[2] / l) };
        let point = [hub[0] + w * side * 0.5, hub[1] + ny * reach, hub[2] + nz * reach];
        let pw = to_world(&m, point[0], point[1], point[2]);
        let p_world = [spos[0] + pw[0], spos[1] + pw[1], spos[2] + pw[2]];
        let hw = to_world(&bm, hit_box[0], hit_box[1], hit_box[2]);
        let hit_w = [bpos[0] + hw[0], bpos[1] + hw[1], bpos[2] + hw[2]];
        let depth = dot(&[hit_w[0] - p_world[0], hit_w[1] - p_world[1], hit_w[2] - p_world[2]], &nw);
        let pb = to_body(&bm, p_world[0] - bpos[0], p_world[1] - bpos[1], p_world[2] - bpos[2]);
        WallContact { n_box: *n_box, nw, n_truck: n, point, p_world, pb, hit_w, depth }
    };

    let penetration = s.tires[i].penetration;
    let mut wall: Option<WallContact> = None;
    for &[d, f, x] in &WALL_RAYS {
        // r D down + r F forward + (w/2) X along the axle, in the articulated axle frame.
        let ob = [r * d * sa + (w * 0.5) * x * ca, -r * d * ca + (w * 0.5) * x * sa, r * f];
        let ow = to_world(&m, ob[0], ob[1], ob[2]);
        let vec = [hub_now[0] + ow[0] - from[0], hub_now[1] + ow[1] - from[1], hub_now[2] + ow[2] - from[2]];
        let l = hypot3(vec[0], vec[1], vec[2]);
        if l == 0.0 {
            continue;
        }
        let dir = to_body(&bm, vec[0] / l, vec[1] / l, vec[2] / l);
        let Some(hit) = ray_query(shape_of(b), &origin, &dir, l) else { continue };
        let c = contact_for(&hit.normal, &hit.point);
        // A drivable face under a supported tire is a spring, not a wall (wallSkipDrivable).
        let drivable = c.n_truck[1] > 0.5 || (tr.wall_short_prop_pct > 0.0 && box_height(b) < tr.wall_short_prop_pct * r);
        if tr.wall_skip_drivable && drivable && penetration > 0.0 && c.depth > 0.0 {
            continue;
        }
        if wall.map_or(true, |wc| c.depth > wc.depth) {
            wall = Some(c);
        }
    }
    if wall.is_none() && tr.wall_cylinder && pushable {
        let axis = to_body(&bm, m[0], m[3], m[6]);
        let so = to_body(&bm, from[0] - b.pos[0], from[1] - b.pos[1], from[2] - b.pos[2]);
        let hit = cylinder_query(shape_of(b), &so, &axis, r, w * 0.5, tr.support_slack_ft, tr.cylinder_tread_clip);
        if let Some(hit) = hit.filter(|h| h.penetration > 0.0) {
            wall = Some(contact_for(&hit.normal, &hit.point));
        }
    }
    let Some(wall) = wall else { return };
    let j = 12 + i;
    if !(s.depths[j] < wall.depth) {
        return;
    }
    if wall.depth > 0.0 {
        touched(&mut pair.touch, s, b, &wall.nw);
    }
    if pushable {
        if wall.depth > 0.0 {
            push_point(s, b, &wall.point, &wall.pb, &wall.n_box, wall.depth, pair, dt);
        }
        return;
    }
    let mut n = wall.nw;
    if tr.climb_blend {
        // Round the edge: a hub above the hit climbs (11.6 step 2).
        let rr = if tr.drop_from_hit { wall.hit_w } else { wall.p_world };
        let f = max(0.0, min(1.0, (hub_now[1] - rr[1]) / r));
        let u = unit(&[hub_now[0] - rr[0], hub_now[1] - rr[1], hub_now[2] - rr[2]]);
        let allowed = !tr.climb_lift_guard || n[1] < u[1];
        if allowed && dot(&u, &n) > 0.0 {
            let bl = smoothstep((f - tr.climb_blend_lo) / (tr.climb_blend_hi - tr.climb_blend_lo));
            n = unit(&[
                (1.0 - bl) * n[0] + bl * u[0],
                (1.0 - bl) * n[1] + bl * u[1],
                (1.0 - bl) * n[2] + bl * u[2],
            ]);
        }
    }
    let mut depth = min(wall.depth, tr.wall_compr_max_ft);
    if tr.wall_damp_ref_ft_per_sec > 0.0 {
        let iv = to_world(&m, s.bvel[0], s.bvel[1], s.bvel[2]);
        let vn = dot(&iv, &n);
        if vn > 0.0 {
            depth *= max(0.0, 1.0 - vn / tr.wall_damp_ref_ft_per_sec);
        }
    }
    depth *= tr.wall_correct;
    s.depths[j] = depth;
    s.set_normal(j, &n);
    s.set_point(j, &wall.point);
}

// ---------- box corners against the wheels: phantom corners (11.8) ----------

/// Whether box corner `c` is near enough the triangles to be tested against the tires. The distances are cached on
/// the shape by the first box's corner layout; a box laid out differently tests every corner.
pub fn corner_near_triangles(b: &SimBox, c: usize, rules: &Mtm2Rules) -> bool {
    let limit = rules.triangles.as_ref().expect("triangle rules").phantom_corner_ft;
    if !(limit > 0.0) || !(b.mass > 0.0) {
        return true;
    }
    let sh = shape_of(b);
    let layout = &b.points;
    let cache = match sh.corners.get() {
        Some(cache) => {
            let stale = cache.layout.len() != layout.len()
                || cache.layout.iter().zip(layout.iter()).any(|(v, l)| (v - l).abs() > 0.01);
            if stale {
                return true;
            }
            cache
        }
        None => sh.corners.get_or_init(|| {
            let mut dist = [0.0; 8];
            for (k, d) in dist.iter_mut().enumerate() {
                *d = point_distance(sh, &[layout[k * 3], layout[k * 3 + 1], layout[k * 3 + 2]]);
            }
            ShapeCorners { layout: layout.to_vec(), dist }
        }),
    };
    cache.dist[c] <= limit
}
