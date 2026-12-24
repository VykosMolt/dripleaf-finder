//! Amethyst geodes. Position and shape only depend on the seed.
use crate::noise::Normal;
use crate::rng::{Bits, Decoration, Legacy, Xoro};

pub const STEP: i32 = 2;
/// The generator only looks this far around the origin.
pub const REACH: i32 = 16;

pub struct Geode {
    pub origin: [i32; 3],
    points: Vec<([i32; 3], i32)>,
    /// Everything with at least this much "weight" gets replaced.
    crust: f64,
}

/// The first part of the generator: 23 of 24 chunks stop here.
#[inline]
pub fn origin(dec: &Decoration, cx: i32, cz: i32, index: i32) -> Option<([i32; 3], Xoro)> {
    let mut r = dec.feature(cx, cz, index, STEP);
    if r.float() >= 1.0 / 24.0 {
        return None;
    }
    let (x, z) = (cx * 16 + r.int(16), cz * 16 + r.int(16));
    Some(([x, r.between(-64 + 6, 30), z], r))
}

pub fn shape_noise(seed: i64) -> Normal {
    Normal::legacy(&mut Legacy::seeded(seed), -4, &[1.0])
}

impl Geode {
    /// `open` says whether a block is air or liquid. A geode with two such points is never placed.
    pub fn new(origin: [i32; 3], mut r: Xoro, mut open: impl FnMut([i32; 3]) -> bool) -> Option<Geode> {
        let count = r.int(2) + 3;
        let adjust = count as f64 / 6.0;
        r.double(); // size of the crack
        r.float(); // whether there is one
        let mut bad = 0;
        let mut points = Vec::with_capacity(4);
        for _ in 0..count {
            let d = [r.between(4, 6), r.between(4, 6), r.between(4, 6)];
            let at = std::array::from_fn(|i| origin[i] + d[i]);
            bad += open(at) as i32;
            if bad > 1 {
                return None;
            }
            points.push((at, r.between(1, 2)));
        }
        Some(Geode { origin, points, crust: 1.0 / (4.2 + adjust).sqrt() })
    }

    /// Does the geode write this block?
    #[inline]
    pub fn covers(&self, noise: &Normal, p: [i32; 3]) -> bool {
        if (0..3).any(|i| (p[i] - self.origin[i]).abs() > REACH) {
            return false;
        }
        let near: f64 = self.points.iter().map(|(q, o)| 1.0 / (dist2(p, *q) + *o as f64).sqrt()).sum();
        // The noise can only move the edge a little: skip it where it cannot matter.
        let n = self.points.len() as f64;
        const WOBBLE: f64 = 0.05 * 1.2;
        if near + n * WOBBLE < self.crust {
            return false;
        }
        if near - n * WOBBLE >= self.crust {
            return true;
        }
        near + n * (noise.at(p[0] as f64, p[1] as f64, p[2] as f64) * 0.05) >= self.crust
    }
}

fn dist2(a: [i32; 3], b: [i32; 3]) -> f64 {
    (0..3).map(|i| ((a[i] - b[i]) as f64).powi(2)).sum()
}
