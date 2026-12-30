//! Vehicles that crush by their model's MCRU record, as `test/sim-cp4-crush-car.test.ts` checks them in the TS.
use openphotex_sim::cp4::crush_car::{create_crush_car, join_crush_cars, seat_on_crush_car, CrushNeighbour};
use openphotex_sim::mtm2::collide::edges::{create_edge_state, EdgeContext};
use openphotex_sim::mtm2::collide::r#box::{create_box, ModelBounds};
use openphotex_sim::mtm2::collide::top_crush::{collide_truck_top_crush, SimTopCrush, TopCrushContext};
use openphotex_sim::mtm2::gear;
use openphotex_sim::mtm2::truck::params::Mtm2TruckParams;
use openphotex_sim::mtm2::truck::state::{create_truck_state, Mtm2TruckState};
mod mtm2_common;
use mtm2_common::{near, params_with};

const W: f64 = 8192.0;
const BOUNDS: ModelBounds = ModelBounds { min: [-3.0, 0.0, -8.0], max: [3.0, 5.0, 8.0] };

fn at(x: f64, y: f64, z: f64, psi: f64) -> SimTopCrush {
    create_crush_car(&[x, y, z], [0.0, 0.0, psi], &BOUNDS, 2.0, W)
}
fn car() -> SimTopCrush {
    at(500.0, 100.0, 500.0, 0.0)
}

#[test]
fn the_cab_is_the_whole_box_and_the_body_its_footprint_under_the_records_height() {
    let c = car();
    assert_eq!((c.cab.a, c.cab.b, c.cab.bottom, c.cab.top, c.cab.height), (3.0, 8.0, -2.5, 2.5, 5.0));
    assert_eq!((c.body.a, c.body.b, c.body.bottom, c.body.top, c.body.height), (3.0, 8.0, -0.875, 0.875, 1.75));
    assert_eq!((c.pos, c.pos2), ([500.0, 100.875, 500.0], [500.0, 102.5, 500.0]));
    near(c.radius, (36.0f64 + 25.0 + 256.0).sqrt(), 1e-9);
    near(create_crush_car(&[0.0; 3], [0.0; 3], &BOUNDS, -4.0, W).body.height, 0.25, 1e-9);
    near(create_crush_car(&[0.0; 3], [0.0; 3], &BOUNDS, 90.0, W).body.height, 4.75, 1e-9);
    let off = ModelBounds { min: [1.0, 0.0, -8.0], max: [7.0, 5.0, 8.0] };
    let c = create_crush_car(&[500.0, 100.0, 500.0], [0.0, 0.0, std::f64::consts::FRAC_PI_2], &off, 2.0, W);
    near(c.pos2[0], 500.0 + 4.0 * c.matrix[0], 1e-9);
    near(c.pos2[2], 500.0 + 4.0 * c.matrix[6], 1e-9);
}

fn joined(mut cars: Vec<SimTopCrush>) -> Vec<u8> {
    join_crush_cars(&mut cars, &[], W);
    cars.iter().map(|c| c.joined).collect()
}

#[test]
fn cars_side_by_side_are_joined_along_the_sides_that_face_each_other() {
    let c = |x, z| at(x, 100.0, z, 0.0);
    assert_eq!(joined(vec![c(500.0, 500.0), c(508.0, 500.0), c(516.0, 500.0)]), [2, 3, 1]);
    assert_eq!(joined(vec![c(500.0, 500.0), c(500.0, 517.0)]), [16, 32]);
    assert_eq!(joined(vec![c(500.0, 500.0), c(510.5, 500.0)]), [0, 0]);
    assert_eq!(joined(vec![c(500.0, 500.0), c(508.0, 509.0)]), [0, 0]);
    assert_eq!(joined(vec![c(500.0, 500.0), at(508.0, 100.0, 500.0, 0.1)]), [0, 0]);
    assert_eq!(joined(vec![c(500.0, 500.0), at(508.0, 103.0, 500.0, 0.0)]), [0, 0]);
    assert_eq!(joined(vec![c(8190.0, 500.0), c(6.0, 500.0)]), [2, 1]);
}

#[test]
fn a_solid_vehicle_box_joins_a_side_it_covers() {
    let with = |x: f64, length: f64| {
        let b = create_box(&[x, 102.5, 500.0], &[6.0, 5.0, length], 0.0, &[0.0; 3]);
        let mut cars = [car()];
        join_crush_cars(&mut cars, &[CrushNeighbour { pos: b.pos, matrix: b.matrix, half: b.half }], W);
        cars[0].joined
    };
    assert_eq!((with(508.0, 16.0), with(508.0, 12.0), with(511.0, 16.0)), (2, 0, 0));
}

fn standing(y: f64, x: f64) -> (Mtm2TruckState, Mtm2TruckParams) {
    let params = params_with(&[]);
    let mut state = create_truck_state(&[x, y + params.tire_radius_ft, 500.0], 0.0, gear::NEUTRAL, Some(&params));
    for (i, t) in state.tires.iter_mut().enumerate() {
        t.hub = [if i % 2 == 1 { 2.0 } else { -2.0 }, 0.0, if i < 2 { 5.0 } else { -5.0 }];
    }
    (state, params)
}
fn seat(c: &mut SimTopCrush, t: &(Mtm2TruckState, Mtm2TruckParams)) -> bool {
    seat_on_crush_car(c, [(&t.0, &t.1)], W)
}

#[test]
fn the_roof_comes_down_to_the_tires_and_stops_over_the_body() {
    let mut c = car();
    assert!(!seat(&mut c, &standing(104.9, 500.0)));
    assert!(seat(&mut c, &standing(104.0, 500.0)));
    near(c.cab.top, 2.5 - 0.8 * 0.8, 1e-9);
    near(c.crush, 0.64 / 5.0, 1e-9);
    for y in [103.0, 101.0] {
        for _ in 0..60 {
            seat(&mut c, &standing(y, 500.0));
        }
        near(c.cab.top + c.pos2[1], if y == 103.0 { 103.2 } else { 102.0 }, 1e-6);
    }
    assert!(!seat(&mut car(), &standing(104.0, 520.0)));
}

#[test]
fn a_tire_from_a_joined_car_holds_the_roof_to_a_foot_over_its_bottom() {
    let mut low = standing(101.2, 500.0);
    low.1.tire_radius_ft = 2.0;
    low.0.pos[1] = 103.2;
    assert!(!seat(&mut car(), &low));
    let mut c = SimTopCrush { joined: 2, ..car() };
    assert!(seat(&mut c, &low));
    near(c.cab.top + c.pos2[1], 102.2, 1e-9);
}

#[test]
fn a_joined_side_is_not_met() {
    let hit = |joined: u8| {
        let p = params_with(&[[0.0; 3]]);
        let mut s = create_truck_state(&[502.5, 101.0, 500.0], 0.0, gear::NEUTRAL, Some(&p));
        for t in s.tires.iter_mut() {
            t.hub[1] = 50.0;
        }
        s.depths = [-9999.0; 16];
        s.bvel[0] = -60.0;
        let mut c = SimTopCrush { joined, ..car() };
        let normal = |_: f64, _: f64| [0.0, 1.0, 0.0];
        let mut ctx = TopCrushContext { edge: EdgeContext { ground_normal: &normal, dt: 1.0 / 60.0, max_depth_radii: None }, edges: create_edge_state() };
        collide_truck_top_crush(&mut c, &mut s, &p, &mut ctx);
        s.depths[0]
    };
    near(hit(0), 0.5, 1e-9);
    assert_eq!(hit(2), -9999.0);
}
