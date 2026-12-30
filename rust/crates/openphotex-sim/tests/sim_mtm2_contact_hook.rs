//! Port of test/sim-mtm2-contact-hook.test.ts: trucks as bodies with weights (docs/SIM_MTM2.md).

mod mtm2_common;
use mtm2_common::*;
use openphotex_sim::mtm2::*;
use std::f64::consts::PI;

type Truck = (Mtm2TruckState, Mtm2TruckParams);

fn truck(pos: [f64; 3], heading: f64, speed: f64) -> Truck {
    let p = params_with(&TRK_HULL);
    let mut s = create_truck_state(&pos, heading, gear::FIRST, Some(&p));
    s.bvel[2] = speed;
    for (at, v) in s.points.iter_mut().zip(TRK_HULL.iter().flatten()) {
        *at = *v;
    }
    (s, p)
}

fn meet(a: &mut Truck, b: &mut Truck, masses: [f64; 2], hook: &mut dyn FnMut(&mut TruckContactPoint)) -> (TruckContact, f64) {
    contact_trucks(TruckBody { s: &mut a.0, p: &a.1 }, TruckBody { s: &mut b.0, p: &b.1 }, masses, hook, &MTM2_RULES, 8192.0)
}

fn head_on() -> (Truck, Truck) {
    (truck([1000.0, 106.0, 1000.0], 0.0, 30.0), truck([1000.5, 106.0, 1018.0], PI, 20.0))
}

#[test]
fn a_head_on_hit_gives_the_numbers_of_the_typescript() {
    let (mut a, mut b) = head_on();
    let (met, impulse) = meet(&mut a, &mut b, [600.0, 200.0], &mut |c| assert_eq!(c.masses, [600.0, 200.0]));
    assert!(met.hull);
    let got = [impulse, a.0.bvel[2], b.0.bvel[2], a.0.pos[2], b.0.pos[2], a.0.rates[2]];
    let want = [3601.9684016173874, 23.99671933063769, 1.9901579919130619, 999.9, 1018.3000000000001, -0.7886451383409319];
    assert!(got.iter().zip(want).all(|(g, w): (&f64, f64)| (g - w).abs() <= 1e-9 * w.abs().max(1.0)), "{got:?}");
}

#[test]
fn the_hook_can_let_two_trucks_through_each_other() {
    let (mut a, mut b) = head_on();
    let before = (a.0.pos, a.0.bvel, b.0.pos, b.0.bvel);
    let (_, none) = meet(&mut a, &mut b, [400.0; 2], &mut |c| (c.strength, c.push) = (0.0, 0.0));
    assert_eq!(none, 0.0);
    assert_eq!((a.0.pos, a.0.bvel, b.0.pos, b.0.bvel), before);
}

#[test]
fn trucks_carried_by_the_helicopter_do_not_meet() {
    let (mut a, mut b) = head_on();
    b.0.heli_timer = 1.0;
    assert_eq!(meet(&mut a, &mut b, [400.0; 2], &mut |_| panic!("no contact")), (TruckContact { hull: false, wheels: false }, 0.0));
}
