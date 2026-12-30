//! Accurate Hit Spin and the prop's own centre of gravity, as `test/sim-cp4-hit-spin.test.ts` checks them in the TS.
use openphotex_sim::cp4::hit_spin::share_hit_spin;
use openphotex_sim::mtm2::collide::box_step::{post_step_box, step_box};
use openphotex_sim::mtm2::collide::r#box::{create_box, create_level_box, LevelBoxPhysics, LevelBoxSource, MassPoint, ModelBounds, SimBox};
use openphotex_sim::mtm2::collide::truck_pair::{ForceMoment, Pair};
use openphotex_sim::mtm2::constants::{Mtm2Rules, G, MTM2_RULES};
use openphotex_sim::mtm2::math::cross;
use openphotex_sim::mtm2::gear;
use openphotex_sim::mtm2::truck::state::create_truck_state;
use openphotex_sim::mtm2::world::ground::{create_terrain_ground, Mtm2Ground};
use openphotex_sim::mtm2::world::terrain::create_terrain_256;
mod mtm2_common;
use mtm2_common::{near, params_with, scrape_points};

const DT: f64 = 1.0 / 25.0;

fn hit() -> Mtm2Rules {
    Mtm2Rules { hit_spin: Some(true), ..MTM2_RULES.clone() }
}
fn ground(rules: &Mtm2Rules) -> impl Mtm2Ground {
    create_terrain_ground(create_terrain_256(vec![50u8; 65536], None).unwrap(), None, 0, None, rules)
}

fn pushed(at: [f64; 3], f: [f64; 3], speed: f64, point: Option<MassPoint>) -> (Pair, SimBox) {
    let params = params_with(&scrape_points());
    let mut state = create_truck_state(&[1000.0, 104.0, 1000.0], 0.0, gear::FIRST, Some(&params));
    state.bvel[2] = speed;
    let mut b = create_box(&[1000.0, 104.0, 1012.0], &[4.0, 4.0, 4.0], 10.0, &[0.0; 3]);
    b.mass_point = point;
    let mut pair = Pair {
        pushable: true, touch: None, m_eff: 10.0,
        on_box: Some(ForceMoment { f, m: cross(&at, &f) }),
        on_truck: Some(ForceMoment { f: [-f[0], -f[1], -f[2]], m: [0.0; 3] }),
    };
    share_hit_spin(&state, &params, &mut b, &mut pair, DT);
    (pair, b)
}

#[test]
fn only_a_push_off_the_centre_is_shared() {
    assert_eq!(pushed([0.0, 0.0, -2.0], [0.0, 0.0, 1000.0], 0.0, None).0.on_box.unwrap().f, [0.0, 0.0, 1000.0]);
    assert_eq!(pushed([0.0, 1.5, -2.0], [0.0, 0.0, 1000.0], 0.0, None).0.on_box.unwrap().f, [0.0, 0.0, 1000.0]);
    let pair = pushed([2.0, 0.0, -2.0], [0.0, 0.0, 1000.0], 0.0, None).0;
    let share = 1.0 / (1.0 + 4.0 / (32.0 / 12.0));
    near(pair.on_box.unwrap().f[2], 1000.0 * share, 1e-6);
    near(pair.on_box.unwrap().m[1], -2000.0 * share, 1e-6);
    near(pair.on_truck.unwrap().f[2], -1000.0 * share, 1e-6);
}

#[test]
fn a_fast_truck_gives_less_of_a_kick() {
    let kick = 1000.0 / DT;
    let at = |f: f64, v: f64| pushed([0.0, 0.0, -2.0], [0.0, 0.0, f], v, None).0.on_box.unwrap().f[2];
    near(at(kick, 100.0), kick * (1.0 - 41.3 * 0.4 / 100.0), 1e-3);
    assert_eq!(at(kick, 58.0), kick);
    assert_eq!(at(100.0, 100.0), 0.0);
}

#[test]
fn a_prop_is_pushed_at_its_own_weight() {
    let (pair, b) = pushed([0.0, 0.0, -2.0], [0.0, 0.0, 1000.0], 0.0, Some(MassPoint { at: [1.5, 0.0, 0.0], spin: 1.0 }));
    assert!(b.cog_on);
    near(pair.on_box.unwrap().m[1], -1500.0, 1e-6);
    near(pair.on_box.unwrap().f[2], 1000.0, 1e-6);
}

#[test]
fn a_turn_is_slowed_by_the_grounds_friction() {
    let run = |rules: &Mtm2Rules| {
        let g = ground(rules);
        let mut b = create_box(&[1000.0, 100.5, 1000.0], &[8.0, 1.0, 8.0], 10.0, &[0.0; 3]);
        post_step_box(&mut b, &g);
        b.force[1] = 0.01;
        b.moment[1] = 40000.0;
        let mut out = Vec::new();
        for _ in 0..60 {
            step_box(&mut b, &g, DT);
            post_step_box(&mut b, &g);
            out.push((b.rates[2], b.spin));
        }
        out
    };
    assert!(run(&MTM2_RULES)[0].0 <= 13.0 * DT + 1e-9);
    let now = run(&hit());
    assert!(now[0].0 > 7.0 && now[0].0 < 8.0);
    let less = (12.0f64 / (128.0 / 12.0)).sqrt() * 0.25 * 0.9 * G * DT;
    let drops: Vec<f64> = now.windows(2).map(|w| w[0].1 - w[1].1).filter(|d| *d != 0.0).collect();
    assert!(drops.len() > 20);
    drops.iter().for_each(|d| near(*d, less, 1e-9));
    assert!(now.windows(2).all(|w| w[1].0 <= w[0].0 + 1e-9));
    assert_eq!(now[59].0, 0.0);
}

#[test]
fn in_the_air_a_prop_turns_about_its_weight() {
    let g = ground(&hit());
    let mut b = create_box(&[1000.0, 400.0, 1000.0], &[4.0, 4.0, 4.0], 10.0, &[0.0; 3]);
    b.mass_point = Some(MassPoint { at: [1.5, 0.0, 0.0], spin: 1.0 });
    b.cog_on = true;
    b.force[1] = 0.01;
    b.moment[1] = 5000.0;
    step_box(&mut b, &g, DT);
    assert!(!b.cog_on);
    near(b.pos[0] + b.matrix[0] * 1.5, 1001.5, 1e-3);
    near(b.pos[2] + b.matrix[6] * 1.5, 1000.0, 1e-3);
    assert!((b.pos[2] - 1000.0).abs() > 0.05);
    assert_eq!(b.points[..3], [-2.0, -2.0, 2.0]);
}

#[test]
fn a_level_box_takes_its_models_record() {
    let src = LevelBoxSource {
        position_ft: Some([0.0; 3]), mass: 5.0,
        physics: Some(LevelBoxPhysics { center_ft: Some([1.0, 9.0, 0.0]), spin: None }), ..Default::default()
    };
    let bounds = ModelBounds { min: [-2.0, 0.0, -4.0], max: [2.0, 4.0, 4.0] };
    let point = |s: LevelBoxSource, b: Option<&ModelBounds>| create_level_box(&s, b).unwrap().mass_point;
    assert_eq!(point(src.clone(), Some(&bounds)), Some(MassPoint { at: [1.0, 1.9, 0.0], spin: 1.0 }));
    assert_eq!(point(LevelBoxSource { mass: 0.0, ..src.clone() }, Some(&bounds)), None);
    assert_eq!(point(LevelBoxSource { box_type: 10, ..src.clone() }, Some(&bounds)), None);
    assert_eq!(point(src, None), None);
}
