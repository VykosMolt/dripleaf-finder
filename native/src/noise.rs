//! Perlin noise as Minecraft computes it.
use crate::rng::{Bits, Forked, Legacy, Xoro, java_hash};

const GRAD: [[f64; 3]; 16] = [
    [1., 1., 0.], [-1., 1., 0.], [1., -1., 0.], [-1., -1., 0.], [1., 0., 1.], [-1., 0., 1.], [1., 0., -1.], [-1., 0., -1.],
    [0., 1., 1.], [0., -1., 1.], [0., 1., -1.], [0., -1., -1.], [1., 1., 0.], [0., -1., 1.], [-1., 1., 0.], [0., -1., -1.],
];

#[inline(always)]
pub fn lerp(t: f64, a: f64, b: f64) -> f64 {
    a + t * (b - a)
}

#[inline(always)]
fn fade(x: f64) -> f64 {
    x * x * x * (x * (x * 6.0 - 15.0) + 10.0)
}

/// Keeps coordinates small so precision survives far from the origin.
#[inline(always)]
pub fn wrap(x: f64) -> f64 {
    x - (x / 33554432.0 + 0.5).floor() * 33554432.0
}

pub struct Improved {
    p: [u8; 256],
    o: [f64; 3],
}

impl Improved {
    fn xoro(r: &mut Xoro) -> Self {
        let o = [r.f64() * 256.0, r.f64() * 256.0, r.f64() * 256.0];
        Self::shuffled(o, |n| r.below(n as u32) as usize)
    }
    fn legacy(r: &mut Legacy) -> Self {
        let o = [r.double() * 256.0, r.double() * 256.0, r.double() * 256.0];
        Self::shuffled(o, |n| r.int(n) as usize)
    }
    fn shuffled(o: [f64; 3], mut pick: impl FnMut(i32) -> usize) -> Self {
        let mut p: [u8; 256] = std::array::from_fn(|i| i as u8);
        for i in 0..256 {
            p.swap(i, i + pick(256 - i as i32));
        }
        Improved { p, o }
    }

    #[inline(always)]
    pub fn at(&self, x: f64, y: f64, z: f64, y_scale: f64, y_fudge: f64) -> f64 {
        let (x, y, z) = (x + self.o[0], y + self.o[1], z + self.o[2]);
        let (fx, fy, fz) = (x.floor(), y.floor(), z.floor());
        let (rx, ry, rz) = (x - fx, y - fy, z - fz);
        let fudge = if y_scale != 0.0 {
            let limit = if y_fudge >= 0.0 && y_fudge < ry { y_fudge } else { ry };
            (limit / y_scale + 1.0e-7f32 as f64).floor() * y_scale
        } else {
            0.0
        };
        let (ix, iy, iz) = (fx as i64 as i32, fy as i64 as i32, fz as i64 as i32);
        let p = |i: i32| self.p[(i & 255) as usize] as i32;
        let (a, b) = (p(ix), p(ix + 1));
        let (aa, ab, ba, bb) = (p(a + iy), p(a + iy + 1), p(b + iy), p(b + iy + 1));
        let gy = ry - fudge;
        let dot = |h: i32, x: f64, y: f64, z: f64| {
            let g = &GRAD[(p(h) & 15) as usize];
            g[0] * x + g[1] * y + g[2] * z
        };
        let (d000, d100) = (dot(aa + iz, rx, gy, rz), dot(ba + iz, rx - 1.0, gy, rz));
        let (d010, d110) = (dot(ab + iz, rx, gy - 1.0, rz), dot(bb + iz, rx - 1.0, gy - 1.0, rz));
        let (d001, d101) = (dot(aa + iz + 1, rx, gy, rz - 1.0), dot(ba + iz + 1, rx - 1.0, gy, rz - 1.0));
        let (d011, d111) = (dot(ab + iz + 1, rx, gy - 1.0, rz - 1.0), dot(bb + iz + 1, rx - 1.0, gy - 1.0, rz - 1.0));
        let (tx, ty, tz) = (fade(rx), fade(ry), fade(rz));
        let near = lerp(ty, lerp(tx, d000, d100), lerp(tx, d010, d110));
        let far = lerp(ty, lerp(tx, d001, d101), lerp(tx, d011, d111));
        lerp(tz, near, far)
    }
}

struct Octave {
    noise: Improved,
    input: f64,
    amplitude: f64,
    value: f64,
}

pub struct Perlin(Vec<Octave>);

impl Perlin {
    fn build(first: i32, amps: &[f64], mut make: impl FnMut(i32) -> Improved) -> Self {
        let mut input = 2f64.powi(first);
        let mut value = 2f64.powi(amps.len() as i32 - 1) / (2f64.powi(amps.len() as i32) - 1.0);
        let mut out = Vec::new();
        for (i, &amplitude) in amps.iter().enumerate() {
            if amplitude != 0.0 {
                out.push(Octave { noise: make(first + i as i32), input, amplitude, value });
            }
            input *= 2.0;
            value /= 2.0;
        }
        Perlin(out)
    }
    #[inline]
    fn at(&self, x: f64, y: f64, z: f64) -> f64 {
        let mut sum = 0.0;
        for o in &self.0 {
            let n = o.noise.at(wrap(x * o.input), wrap(y * o.input), wrap(z * o.input), 0.0, 0.0);
            sum += o.amplitude * n * o.value;
        }
        sum
    }
}

pub struct Normal {
    first: Perlin,
    second: Perlin,
    factor: f64,
}

impl Normal {
    pub fn xoro(mut r: Xoro, first: i32, amps: &[f64]) -> Self {
        let mut one = || {
            let f: Forked = r.fork();
            Perlin::build(first, amps, |o| Improved::xoro(&mut f.named(&format!("octave_{o}"))))
        };
        Self::pair(one(), one(), amps)
    }
    /// 26.3 writes its noises down with a base amplitude and evens them out by their expected spread.
    pub fn based(r: Xoro, first: i32, amps: &[f64], base: f64) -> Self {
        let mut n = Self::xoro(r, first, amps);
        let all = || n.first.0.iter().map(|o| (o.amplitude * o.value).abs());
        let spread = 0.2702247831245211 * all().map(|a| a * a).sum::<f64>().sqrt() * 2f64.sqrt();
        n.factor = base * all().sum::<f64>() / 3.0 / spread;
        n
    }
    /// The one geodes use: seeded from Java's old generator.
    pub fn legacy(r: &mut Legacy, first: i32, amps: &[f64]) -> Self {
        let mut one = || {
            let f = r.long();
            Perlin::build(first, amps, |o| Improved::legacy(&mut Legacy::seeded(java_hash(&format!("octave_{o}")) as i64 ^ f)))
        };
        Self::pair(one(), one(), amps)
    }
    fn pair(first: Perlin, second: Perlin, amps: &[f64]) -> Self {
        let used = |a: &&f64| **a != 0.0;
        let span = amps.iter().rposition(|a| used(&a)).unwrap() - amps.iter().position(|a| used(&a)).unwrap();
        Normal { first, second, factor: 0.16666666666666666 / (0.1 * (1.0 + 1.0 / (span + 1) as f64)) }
    }
    #[inline]
    pub fn at(&self, x: f64, y: f64, z: f64) -> f64 {
        const F: f64 = 1.0181268882175227;
        (self.first.at(x, y, z) + self.second.at(x * F, y * F, z * F)) * self.factor
    }
}

/// `old_blended_noise`, the base shape of the terrain.
pub struct Blended {
    min: Vec<Improved>,
    max: Vec<Improved>,
    main: Vec<Improved>,
    xz: f64,
    y: f64,
    xz_factor: f64,
    y_factor: f64,
    smear: f64,
}

impl Blended {
    pub fn new(mut r: Xoro, xz_scale: f64, y_scale: f64, xz_factor: f64, y_factor: f64, smear: f64) -> Self {
        // The old constructor draws the highest octave first, which is also the order `at` wants.
        let mut octaves = |n: usize| (0..n).map(|_| Improved::worldgen(&mut r)).collect::<Vec<_>>();
        let (min, max, main) = (octaves(16), octaves(16), octaves(8));
        Blended { min, max, main, xz: 684.412 * xz_scale, y: 684.412 * y_scale, xz_factor, y_factor, smear }
    }

    pub fn at(&self, x: i32, y: i32, z: i32) -> f64 {
        let (lx, ly, lz) = (x as f64 * self.xz, y as f64 * self.y, z as f64 * self.xz);
        let (mx, my, mz) = (lx / self.xz_factor, ly / self.y_factor, lz / self.xz_factor);
        let smear = self.y * self.smear;
        let main_smear = smear / self.y_factor;
        let (mut main, mut pow) = (0.0, 1.0);
        for n in &self.main {
            main += n.at(wrap(mx * pow), wrap(my * pow), wrap(mz * pow), main_smear * pow, my * pow) / pow;
            pow /= 2.0;
        }
        let t = (main / 10.0 + 1.0) / 2.0;
        let limit = |octaves: &[Improved]| {
            let (mut sum, mut pow) = (0.0, 1.0);
            for n in octaves {
                sum += n.at(wrap(lx * pow), wrap(ly * pow), wrap(lz * pow), smear * pow, ly * pow) / pow;
                pow /= 2.0;
            }
            sum / 512.0
        };
        let value = if t >= 1.0 {
            limit(&self.max)
        } else if t <= 0.0 {
            limit(&self.min)
        } else {
            lerp(t, limit(&self.min), limit(&self.max))
        };
        value / 128.0
    }
}

impl Improved {
    fn worldgen(r: &mut Xoro) -> Self {
        Self::xoro(r)
    }
}
