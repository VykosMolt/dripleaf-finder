//! Caves and canyons that are dug after the terrain is there. They reach up to 8 chunks from where they start.
use crate::rng::{Bits, Legacy};
use std::sync::LazyLock;

const RANGE: i32 = 8;
const PI: f32 = std::f32::consts::PI;
const HALF_PI: f32 = std::f32::consts::FRAC_PI_2;

static SIN: LazyLock<Vec<f32>> = LazyLock::new(|| (0..65536).map(|i| (i as f64 / 10430.378350470453).sin() as f32).collect());

fn sin(v: f32) -> f32 {
    SIN[((v as f64 * 10430.378350470453) as i64 & 65535) as usize]
}
fn cos(v: f32) -> f32 {
    SIN[((v as f64 * 10430.378350470453 + 16384.0) as i64 & 65535) as usize]
}
fn uniform(r: &mut Legacy, min: f32, max: f32) -> f32 {
    r.float() * (max - min) + min
}

/// Which blocks of a box are dug out.
pub struct Dug {
    min: [i32; 3],
    size: [i32; 3],
    bits: Vec<bool>,
}

/// Decides from the relative position inside the ellipsoid (and the height) whether a block stays.
enum Shape<'a> {
    Cave { floor: f64 },
    Canyon { widths: &'a [f32] },
}

impl Dug {
    /// Everything carvers dig inside the box, both ends included.
    pub fn new(seed: i64, min: [i32; 3], max: [i32; 3]) -> Dug {
        let size = std::array::from_fn(|i| max[i] - min[i] + 1);
        let mut dug = Dug { min, size, bits: vec![false; (size[0] * size[1] * size[2]) as usize] };
        for cx in (min[0] >> 4) - RANGE..=(max[0] >> 4) + RANGE {
            for cz in (min[2] >> 4) - RANGE..=(max[2] >> 4) + RANGE {
                for (i, chance) in [0.15f32, 0.07, 0.01].into_iter().enumerate() {
                    let mut r = Legacy::large(seed.wrapping_add(i as i64), cx, cz);
                    if r.float() > chance {
                        continue;
                    }
                    match i {
                        0 => dug.caves(&mut r, cx, cz, 180),
                        1 => dug.caves(&mut r, cx, cz, 47),
                        _ => dug.canyon(&mut r, cx, cz),
                    }
                }
            }
        }
        dug
    }

    pub fn at(&self, p: [i32; 3]) -> bool {
        let d: [i32; 3] = std::array::from_fn(|i| p[i] - self.min[i]);
        debug_assert!((0..3).all(|i| d[i] >= 0 && d[i] < self.size[i]));
        self.bits[((d[0] * self.size[2] + d[2]) * self.size[1] + d[1]) as usize]
    }

    fn caves(&mut self, r: &mut Legacy, cx: i32, cz: i32, top: i32) {
        const LENGTH: i32 = 112;
        let a = r.int(15) + 1;
        let b = r.int(a) + 1;
        for _ in 0..r.int(b) {
            let x = (cx * 16 + r.int(16)) as f64;
            let y = r.between(-64 + 8, top) as f64;
            let z = (cz * 16 + r.int(16)) as f64;
            let wide = uniform(r, 0.7, 1.4) as f64;
            let tall = uniform(r, 0.8, 1.3) as f64;
            let floor = uniform(r, -1.0, -0.4) as f64;
            let mut tunnels = 1;
            if r.int(4) == 0 {
                let y_scale = uniform(r, 0.1, 0.9) as f64;
                let thickness = 1.0 + r.float() * 6.0;
                let radius = 1.5 + (sin(HALF_PI) * thickness) as f64;
                self.dig([x + 1.0, y, z], radius, radius * y_scale, &Shape::Cave { floor });
                tunnels += r.int(4);
            }
            for _ in 0..tunnels {
                let yaw = r.float() * (PI * 2.0);
                let pitch = (r.float() - 0.5) / 4.0;
                let mut thickness = r.float() * 2.0 + r.float();
                if r.int(10) == 0 {
                    thickness *= r.float() * r.float() * 3.0 + 1.0;
                }
                let length = LENGTH - r.int(LENGTH / 4);
                self.tunnel(r.long(), [x, y, z], [wide, tall], thickness, yaw, pitch, 0, length, floor);
            }
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn tunnel(&mut self, seed: i64, mut at: [f64; 3], mul: [f64; 2], thickness: f32, mut yaw: f32, mut pitch: f32, from: i32, length: i32, floor: f64) {
        let mut r = Legacy::seeded(seed);
        let split = r.int(length / 2) + length / 4;
        let steep = r.int(6) == 0;
        let (mut turn, mut tilt) = (0.0f32, 0.0f32);
        for step in from..length {
            let radius = 1.5 + (sin(PI * step as f32 / length as f32) * thickness) as f64;
            let flat = cos(pitch);
            at[0] += (cos(yaw) * flat) as f64;
            at[1] += sin(pitch) as f64;
            at[2] += (sin(yaw) * flat) as f64;
            pitch *= if steep { 0.92 } else { 0.7 };
            pitch += tilt * 0.1;
            yaw += turn * 0.1;
            tilt *= 0.9;
            turn *= 0.75;
            tilt += (r.float() - r.float()) * r.float() * 2.0;
            turn += (r.float() - r.float()) * r.float() * 4.0;
            if step == split && thickness > 1.0 {
                for side in [-HALF_PI, HALF_PI] {
                    let seed = r.long();
                    let thickness = r.float() * 0.5 + 0.5;
                    self.tunnel(seed, at, mul, thickness, yaw + side, pitch / 3.0, step, length, floor);
                }
                return;
            }
            if r.int(4) != 0 {
                if !self.reachable(at, length - step, thickness) {
                    return;
                }
                self.dig(at, radius * mul[0], radius * mul[1], &Shape::Cave { floor });
            }
        }
    }

    fn canyon(&mut self, r: &mut Legacy, cx: i32, cz: i32) {
        let x = (cx * 16 + r.int(16)) as f64;
        let y = r.between(10, 67) as f64;
        let z = (cz * 16 + r.int(16)) as f64;
        let mut yaw = r.float() * (PI * 2.0);
        let mut pitch = uniform(r, -0.125, 0.125);
        let thickness = r.float() * 4.0 + r.float() * 2.0;
        let length = (112.0 * uniform(r, 0.75, 1.0)) as i32;
        let mut r = Legacy::seeded(r.long());
        let mut width = 1.0f32;
        let widths: Vec<f32> = (0..384)
            .map(|i| {
                if i == 0 || r.int(3) == 0 {
                    width = 1.0 + r.float() * r.float();
                }
                width * width
            })
            .collect();
        let (mut turn, mut tilt) = (0.0f32, 0.0f32);
        let mut at = [x, y, z];
        for step in 0..length {
            let radius = 1.5 + (sin(step as f32 * PI / length as f32) * thickness) as f64;
            let wide = radius * uniform(&mut r, 0.75, 1.0) as f64;
            let tall = radius * 3.0 * uniform(&mut r, 0.75, 1.0) as f64;
            let flat = cos(pitch);
            at[0] += (cos(yaw) * flat) as f64;
            at[1] += sin(pitch) as f64;
            at[2] += (sin(yaw) * flat) as f64;
            pitch *= 0.7;
            pitch += tilt * 0.05;
            yaw += turn * 0.05;
            tilt *= 0.8;
            turn *= 0.5;
            tilt += (r.float() - r.float()) * r.float() * 2.0;
            turn += (r.float() - r.float()) * r.float() * 4.0;
            if r.int(4) != 0 {
                if !self.reachable(at, length - step, thickness) {
                    return;
                }
                self.dig(at, wide, tall, &Shape::Canyon { widths: &widths });
            }
        }
    }

    /// Can the rest of the tunnel still come near the box? The game asks the same per chunk.
    fn reachable(&self, at: [f64; 3], left: i32, thickness: f32) -> bool {
        let gap = |i: usize| {
            let (lo, hi) = (self.min[i] as f64, (self.min[i] + self.size[i]) as f64);
            (lo - at[i]).max(at[i] - hi).max(0.0)
        };
        let far = (thickness + 18.0) as f64;
        gap(0).powi(2) + gap(2).powi(2) <= (left as f64).powi(2) + far * far
    }

    fn dig(&mut self, at: [f64; 3], wide: f64, tall: f64, shape: &Shape) {
        let lo = |i: usize, r: f64| ((at[i] - r).floor() as i32 - 1).max(self.min[i]);
        let hi = |i: usize, r: f64| ((at[i] + r).floor() as i32 + 1).min(self.min[i] + self.size[i] - 1);
        let (y_min, y_max) = (lo(1, tall).max(-62), hi(1, tall).min(-64 + 384 - 8));
        for x in lo(0, wide)..=hi(0, wide) {
            let dx = (x as f64 + 0.5 - at[0]) / wide;
            for z in lo(2, wide)..=hi(2, wide) {
                let dz = (z as f64 + 0.5 - at[2]) / wide;
                if dx * dx + dz * dz >= 1.0 {
                    continue;
                }
                let column = ((x - self.min[0]) * self.size[2] + z - self.min[2]) * self.size[1] - self.min[1];
                for y in y_min..=y_max {
                    let dy = (y as f64 - 0.5 - at[1]) / tall;
                    let stays = match shape {
                        Shape::Cave { floor } => dy <= *floor || dx * dx + dy * dy + dz * dz >= 1.0,
                        Shape::Canyon { widths } => (dx * dx + dz * dz) * widths[(y + 64 - 1) as usize] as f64 + dy * dy / 6.0 >= 1.0,
                    };
                    if !stays {
                        self.bits[(column + y) as usize] = true;
                    }
                }
            }
        }
    }
}
