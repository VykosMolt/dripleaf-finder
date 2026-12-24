//! Minecraft's random number generators, bit for bit.

const SILVER: u64 = 0x6A09E667F3BCC909;
const GOLDEN: u64 = 0x9E3779B97F4A7C15;

fn mix(mut z: u64) -> u64 {
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58476D1CE4E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D049BB133111EB);
    z ^ (z >> 31)
}

/// A source of random bits plus what Java builds on top of them.
pub trait Bits {
    fn next(&mut self, bits: u32) -> i32;

    fn int(&mut self, bound: i32) -> i32 {
        if bound & (bound - 1) == 0 {
            return ((bound as i64 * self.next(31) as i64) >> 31) as i32;
        }
        loop {
            let bits = self.next(31);
            let value = bits % bound;
            if bits.wrapping_sub(value).wrapping_add(bound - 1) >= 0 {
                return value;
            }
        }
    }
    fn long(&mut self) -> i64 {
        let hi = self.next(32) as i64;
        (hi << 32).wrapping_add(self.next(32) as i64)
    }
    fn float(&mut self) -> f32 {
        self.next(24) as f32 * 5.9604645e-8
    }
    fn double(&mut self) -> f64 {
        let hi = (self.next(26) as i64) << 27;
        (hi + self.next(27) as i64) as f64 * 1.110223e-16f32 as f64
    }
    /// Uniform, both ends included.
    fn between(&mut self, min: i32, max: i32) -> i32 {
        self.int(max - min + 1) + min
    }
}

#[derive(Clone, Copy)]
pub struct Xoro {
    lo: u64,
    hi: u64,
}

impl Xoro {
    pub fn new(lo: u64, hi: u64) -> Self {
        if lo | hi == 0 { Xoro { lo: GOLDEN, hi: SILVER } } else { Xoro { lo, hi } }
    }
    pub fn seeded(seed: i64) -> Self {
        let lo = seed as u64 ^ SILVER;
        Self::new(mix(lo), mix(lo.wrapping_add(GOLDEN)))
    }
    pub fn u64(&mut self) -> u64 {
        let (a, mut b) = (self.lo, self.hi);
        let out = a.wrapping_add(b).rotate_left(17).wrapping_add(a);
        b ^= a;
        self.lo = a.rotate_left(49) ^ b ^ (b << 21);
        self.hi = b.rotate_left(28);
        out
    }
    /// Xoroshiro's own nextInt(bound), which differs from the one in `Bits`.
    pub fn below(&mut self, bound: u32) -> u32 {
        let mut m = (self.u64() as u32) as u64 * bound as u64;
        if (m as u32) < bound {
            let floor = (!bound).wrapping_add(1) % bound;
            while (m as u32) < floor {
                m = (self.u64() as u32) as u64 * bound as u64;
            }
        }
        (m >> 32) as u32
    }
    pub fn f64(&mut self) -> f64 {
        (self.u64() >> 11) as f64 * 1.110223e-16f32 as f64
    }
    pub fn fork(&mut self) -> Forked {
        Forked { lo: self.u64(), hi: self.u64() }
    }
}

/// `WorldgenRandom` around Xoroshiro, used for decoration.
impl Bits for Xoro {
    fn next(&mut self, bits: u32) -> i32 {
        (self.u64() >> (64 - bits)) as i32
    }
}

#[derive(Clone, Copy)]
pub struct Forked {
    lo: u64,
    hi: u64,
}

impl Forked {
    pub fn named(&self, name: &str) -> Xoro {
        let h = md5(name.as_bytes());
        let half = |i: usize| u64::from_be_bytes(h[i..i + 8].try_into().unwrap());
        Xoro::new(half(0) ^ self.lo, half(8) ^ self.hi)
    }
}

#[derive(Clone, Copy)]
pub struct Legacy(u64);

const LCG: u64 = 0x5DEECE66D;
const MASK48: u64 = (1 << 48) - 1;

impl Legacy {
    pub fn seeded(seed: i64) -> Self {
        Legacy((seed as u64 ^ LCG) & MASK48)
    }
    /// `setLargeFeatureSeed`
    pub fn large(seed: i64, cx: i32, cz: i32) -> Self {
        let mut r = Self::seeded(seed);
        let (a, b) = (r.long(), r.long());
        Self::seeded((cx as i64).wrapping_mul(a) ^ (cz as i64).wrapping_mul(b) ^ seed)
    }
}

impl Bits for Legacy {
    fn next(&mut self, bits: u32) -> i32 {
        self.0 = self.0.wrapping_mul(LCG).wrapping_add(0xB) & MASK48;
        (self.0 >> (48 - bits)) as i32
    }
}

/// The per-world half of `setDecorationSeed`, so a chunk only costs two multiplications.
#[derive(Clone, Copy)]
pub struct Decoration {
    seed: i64,
    a: i64,
    b: i64,
}

impl Decoration {
    pub fn new(seed: i64) -> Self {
        let mut r = Xoro::seeded(seed);
        let (a, b) = (r.long() | 1, r.long() | 1);
        Decoration { seed, a, b }
    }
    pub fn feature(&self, cx: i32, cz: i32, index: i32, step: i32) -> Xoro {
        let chunk = ((cx as i64 * 16).wrapping_mul(self.a)).wrapping_add((cz as i64 * 16).wrapping_mul(self.b)) ^ self.seed;
        Xoro::seeded(chunk.wrapping_add((index + 10000 * step) as i64))
    }
}

/// `String.hashCode`
pub fn java_hash(s: &str) -> i32 {
    s.bytes().fold(0i32, |h, b| h.wrapping_mul(31).wrapping_add(b as i32))
}

fn md5(data: &[u8]) -> [u8; 16] {
    const S: [u32; 16] = [7, 12, 17, 22, 5, 9, 14, 20, 4, 11, 16, 23, 6, 10, 15, 21];
    let mut msg = data.to_vec();
    msg.push(0x80);
    while msg.len() % 64 != 56 {
        msg.push(0);
    }
    msg.extend((data.len() as u64 * 8).to_le_bytes());
    let mut h = [0x67452301u32, 0xefcdab89, 0x98badcfe, 0x10325476];
    for block in msg.chunks(64) {
        let w: Vec<u32> = block.chunks(4).map(|c| u32::from_le_bytes(c.try_into().unwrap())).collect();
        let [mut a, mut b, mut c, mut d] = h;
        for i in 0..64 {
            let (f, g) = match i / 16 {
                0 => ((b & c) | (!b & d), i),
                1 => ((d & b) | (!d & c), (5 * i + 1) % 16),
                2 => (b ^ c ^ d, (3 * i + 5) % 16),
                _ => (c ^ (b | !d), (7 * i) % 16),
            };
            let k = (((i + 1) as f64).sin().abs() * 4294967296.0) as u32;
            let sum = a.wrapping_add(f).wrapping_add(k).wrapping_add(w[g]);
            (a, d, c) = (d, c, b);
            b = b.wrapping_add(sum.rotate_left(S[i / 16 * 4 + i % 4]));
        }
        for (x, y) in h.iter_mut().zip([a, b, c, d]) {
            *x = x.wrapping_add(y);
        }
    }
    let mut out = [0; 16];
    for (o, x) in out.chunks_mut(4).zip(h) {
        o.copy_from_slice(&x.to_le_bytes());
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn md5_known() {
        let hex = |s: &str| md5(s.as_bytes()).iter().map(|b| format!("{b:02x}")).collect::<String>();
        assert_eq!(hex(""), "d41d8cd98f00b204e9800998ecf8427e");
        assert_eq!(hex("minecraft:offset").len(), 32);
        assert_eq!(hex("The quick brown fox jumps over the lazy dog"), "9e107d9d372bb6826bd81d3542a419d6");
    }

    #[test]
    fn java_random_known() {
        // printed by java.util.Random(42) on Java 25
        let mut r = Legacy::seeded(42);
        assert_eq!([r.int(100), r.int(100), r.int(100)], [30, 63, 48]);
        let mut r = Legacy::seeded(42);
        assert_eq!((r.long(), r.float(), r.double(), r.int(16)), (-5025562857975149833, 0.6832234, 0.047939305137387644, 15));
    }
}
