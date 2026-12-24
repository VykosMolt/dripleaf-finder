//! Minecraft's terrain formula, read from the game's own data files.
use crate::json::Json;
use crate::noise::{Blended, Normal, lerp};
use crate::rng::{Forked, Xoro};
use std::collections::HashMap;
use std::path::{Path, PathBuf};

type Id = usize;

enum Node {
    Const(f64),
    YGradient { from: f64, to: f64, a: f64, b: f64 },
    Add(Id, Id),
    Mul(Id, Id),
    Min(Id, Id),
    Max(Id, Id),
    Abs(Id),
    Square(Id),
    Cube(Id),
    HalfNegative(Id),
    QuarterNegative(Id),
    Invert(Id),
    Squeeze(Id),
    Clamp(Id, f64, f64),
    Range { input: Id, min: f64, max: f64, inside: Id, outside: Id },
    Intervals { input: Id, limits: Vec<f64>, values: Vec<Id> },
    Noise { noise: usize, xz: f64, y: f64 },
    Lerp(Id, Id, Id),
    Shifted { noise: usize, xz: f64, dx: Id, dz: Id },
    ShiftX(usize),
    ShiftZ(usize),
    Blended(Blended),
    Spline(Spline),
    /// One value per 4x4 column, taken at y 0.
    Flat(Id, usize),
    /// Kept while the position stays the same.
    Once(Id, usize),
    /// Computed at the corners of 4x8x4 cells and blended in between.
    Cells(Id, usize),
}

enum Spline {
    Value(f32),
    Points { input: Id, at: Vec<f32>, values: Vec<Spline>, slopes: Vec<f32> },
}

pub struct Terrain {
    nodes: Vec<Node>,
    noises: Vec<Normal>,
    pub density: Id,
    pub humidity: Id,
    pub continents: Id,
    pub erosion: Id,
    pub depth: Id,
    pub ridges: Id,
    flats: usize,
    onces: usize,
    cells: usize,
}

struct Loader {
    dir: PathBuf,
    random: Forked,
    noise_ids: HashMap<String, usize>,
    named: HashMap<String, Id>,
    t: Terrain,
}

impl Terrain {
    /// `dir` is `data/minecraft/worldgen` out of the game jar.
    pub fn load(dir: &Path, seed: i64) -> Terrain {
        let t = Terrain {
            nodes: vec![], noises: vec![], density: 0, humidity: 0, continents: 0, erosion: 0, depth: 0, ridges: 0,
            flats: 0, onces: 0, cells: 0,
        };
        let mut l = Loader { dir: dir.into(), random: Xoro::seeded(seed).fork(), noise_ids: HashMap::new(), named: HashMap::new(), t };
        let settings = l.file("noise_settings", "overworld");
        let router = settings.get("noise_router");
        l.t.density = l.node(router.get("final_density"));
        l.t.humidity = l.node(router.get("vegetation"));
        l.t.continents = l.node(router.get("continents"));
        l.t.erosion = l.node(router.get("erosion"));
        l.t.depth = l.node(router.get("depth"));
        l.t.ridges = l.node(router.get("ridges"));
        l.t
    }
}

impl Loader {
    fn file(&self, kind: &str, name: &str) -> Json {
        let path = self.dir.join(kind).join(format!("{name}.json"));
        Json::parse(&std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("{}: {e}", path.display())))
    }
    fn push(&mut self, n: Node) -> Id {
        self.t.nodes.push(n);
        self.t.nodes.len() - 1
    }
    fn noise(&mut self, name: &Json) -> usize {
        let name = name.str().to_string();
        if let Some(&id) = self.noise_ids.get(&name) {
            return id;
        }
        let p = self.file("noise", &name);
        let list = |j: &Json| j.list().iter().map(Json::num).collect::<Vec<f64>>();
        let random = self.random.named(&format!("minecraft:{name}"));
        self.t.noises.push(if let Some(octave) = p.find("base_octave") {
            assert!(p.find("normalize").is_none(), "only normal noises are known");
            let amps = p.find("amplitude_modifiers").map_or(vec![1.0; p.find("octave_count").map_or(1.0, Json::num) as usize], list);
            Normal::based(random, octave.num() as i32, &amps, p.find("base_amplitude").map_or(1.0, Json::num))
        } else {
            Normal::xoro(random, p.get("firstOctave").num() as i32, &list(p.get("amplitudes")))
        });
        self.noise_ids.insert(name, self.t.noises.len() - 1);
        self.t.noises.len() - 1
    }
    fn node(&mut self, j: &Json) -> Id {
        let j = match j {
            Json::Num(n) => return self.push(Node::Const(*n)),
            Json::Str(_) => {
                let name = j.str().to_string();
                if let Some(&id) = self.named.get(&name) {
                    return id;
                }
                let id = self.node(&self.file("density_function", &name));
                self.named.insert(name, id);
                return id;
            }
            _ => j,
        };
        let n = |k: &str| j.get(k).num();
        let kind = j.get("type").str();
        // 26.3 renamed the fields and some of the functions.
        let one = |s: &mut Self| s.node(j.either("argument", "input"));
        let two = |s: &mut Self| (s.node(j.either("argument1", "left")), s.node(j.either("argument2", "right")));
        let node = match kind {
            "constant" => Node::Const(n("argument")),
            "blend_alpha" => Node::Const(1.0),
            "blend_offset" | "beardifier" => Node::Const(0.0),
            "blend_density" | "cache_2d" | "cache_all_in_cell" => return one(self),
            "add" => two(self).into_node(Node::Add),
            "mul" => two(self).into_node(Node::Mul),
            "min" => two(self).into_node(Node::Min),
            "max" => two(self).into_node(Node::Max),
            "abs" => Node::Abs(one(self)),
            "square" => Node::Square(one(self)),
            "cube" => Node::Cube(one(self)),
            "half_negative" => Node::HalfNegative(one(self)),
            "quarter_negative" => Node::QuarterNegative(one(self)),
            "invert" => Node::Invert(one(self)),
            "squeeze" => Node::Squeeze(one(self)),
            "clamp" => Node::Clamp(self.node(j.get("input")), n("min"), n("max")),
            "range_choice" => Node::Range {
                input: self.node(j.get("input")),
                min: n("min_inclusive"),
                max: n("max_exclusive"),
                inside: self.node(j.get("when_in_range")),
                outside: self.node(j.get("when_out_of_range")),
            },
            "interval_select" => Node::Intervals {
                input: self.node(j.get("input")),
                limits: j.get("thresholds").list().iter().map(Json::num).collect(),
                values: j.get("functions").list().iter().map(|f| self.node(f)).collect(),
            },
            "y_clamped_gradient" => Node::YGradient { from: n("from_y"), to: n("to_y"), a: n("from_value"), b: n("to_value") },
            "gradient" => {
                assert_eq!(j.get("axis").str(), "y", "only gradients along y are known");
                Node::YGradient { from: n("from_coordinate"), to: n("to_coordinate"), a: n("from_value"), b: n("to_value") }
            }
            "lerp" => Node::Lerp(self.node(j.get("alpha")), self.node(j.get("first")), self.node(j.get("second"))),
            "noise" if j.find("shift_x").is_some() => {
                assert_eq!(n("y_scale"), 0.0, "only flat shifted noise is known");
                Node::Shifted {
                    noise: self.noise(j.get("noise")),
                    xz: n("xz_scale"),
                    dx: self.node(j.get("shift_x")),
                    dz: self.node(j.get("shift_z")),
                }
            }
            "noise" => Node::Noise { noise: self.noise(j.get("noise")), xz: n("xz_scale"), y: n("y_scale") },
            "shifted_noise" => {
                assert_eq!((n("shift_y"), n("y_scale")), (0.0, 0.0), "only flat shifted noise is known");
                Node::Shifted {
                    noise: self.noise(j.get("noise")),
                    xz: n("xz_scale"),
                    dx: self.node(j.get("shift_x")),
                    dz: self.node(j.get("shift_z")),
                }
            }
            "shift_a" => Node::ShiftX(self.noise(j.either("argument", "noise"))),
            "shift_b" => Node::ShiftZ(self.noise(j.either("argument", "noise"))),
            "old_blended_noise" => Node::Blended(Blended::new(
                self.random.named("minecraft:terrain"),
                n("xz_scale"), n("y_scale"), n("xz_factor"), n("y_factor"), n("smear_scale_multiplier"),
            )),
            "spline" => Node::Spline(self.spline(j.get("spline"))),
            "cache" => {
                let id = one(self);
                if self.uses_y(id) {
                    self.t.onces += 1;
                    Node::Once(id, self.t.onces - 1)
                } else {
                    self.t.flats += 1;
                    Node::Flat(id, self.t.flats - 1)
                }
            }
            "flat_cache" => {
                let id = one(self);
                self.t.flats += 1;
                Node::Flat(id, self.t.flats - 1)
            }
            "cache_once" => {
                let id = one(self);
                if let Node::Once(..) = self.t.nodes[id] {
                    return id;
                }
                self.t.onces += 1;
                Node::Once(id, self.t.onces - 1)
            }
            "interpolated" => {
                let size = (j.find("cell_size_xz").map_or(4.0, Json::num), j.find("cell_size_y").map_or(8.0, Json::num));
                assert_eq!(size, (4.0, 8.0), "only 4x8x4 cells are known");
                let id = one(self);
                self.t.cells += 1;
                Node::Cells(id, self.t.cells - 1)
            }
            _ => panic!("unknown terrain function {kind}"),
        };
        self.push(node)
    }
    fn uses_y(&self, id: Id) -> bool {
        fn spline(l: &Loader, s: &Spline) -> bool {
            match s {
                Spline::Value(_) => false,
                Spline::Points { input, values, .. } => l.uses_y(*input) || values.iter().any(|v| spline(l, v)),
            }
        }
        match &self.t.nodes[id] {
            Node::Const(_) | Node::Shifted { .. } | Node::ShiftX(_) | Node::ShiftZ(_) | Node::Flat(..) => false,
            Node::YGradient { .. } | Node::Blended(_) => true,
            Node::Noise { y, .. } => *y != 0.0,
            Node::Add(a, b) | Node::Mul(a, b) | Node::Min(a, b) | Node::Max(a, b) => self.uses_y(*a) || self.uses_y(*b),
            Node::Lerp(a, b, c) | Node::Range { input: a, inside: b, outside: c, .. } => [a, b, c].iter().any(|i| self.uses_y(**i)),
            Node::Intervals { input, values, .. } => self.uses_y(*input) || values.iter().any(|v| self.uses_y(*v)),
            Node::Abs(a) | Node::Square(a) | Node::Cube(a) | Node::HalfNegative(a) | Node::QuarterNegative(a) | Node::Invert(a)
            | Node::Squeeze(a) | Node::Clamp(a, ..) | Node::Once(a, _) | Node::Cells(a, _) => self.uses_y(*a),
            Node::Spline(s) => spline(self, s),
        }
    }
    fn spline(&mut self, j: &Json) -> Spline {
        if let Json::Num(n) = j {
            return Spline::Value(*n as f32);
        }
        let points = j.get("points").list();
        Spline::Points {
            input: self.node(j.get("coordinate")),
            at: points.iter().map(|p| p.get("location").num() as f32).collect(),
            values: points.iter().map(|p| self.spline(p.get("value"))).collect(),
            slopes: points.iter().map(|p| p.get("derivative").num() as f32).collect(),
        }
    }
}

trait IntoNode {
    fn into_node(self, f: fn(Id, Id) -> Node) -> Node;
}
impl IntoNode for (Id, Id) {
    fn into_node(self, f: fn(Id, Id) -> Node) -> Node {
        f(self.0, self.1)
    }
}

/// A box of terrain being looked at. Remembers what was already computed inside it.
pub struct Area<'a> {
    t: &'a Terrain,
    /// Lowest 4x8x4 cell corner and the number of corners along x/z and y.
    x0: i32,
    y0: i32,
    z0: i32,
    w: usize,
    h: usize,
    flat: Vec<f64>,
    corner: Vec<f64>,
    once: Vec<([i32; 3], f64)>,
}

impl<'a> Area<'a> {
    pub fn new(t: &'a Terrain) -> Self {
        Area { t, x0: 0, y0: 0, z0: 0, w: 0, h: 0, flat: vec![], corner: vec![], once: vec![([i32::MIN; 3], 0.0); t.onces] }
    }
    /// Moves to a new box that covers every block from `min` to `max`, both included.
    pub fn cover(&mut self, min: [i32; 3], max: [i32; 3]) {
        (self.x0, self.y0, self.z0) = (min[0] >> 2, min[1] >> 3, min[2] >> 2);
        self.w = (((max[0] >> 2) - self.x0).max((max[2] >> 2) - self.z0) + 2) as usize;
        self.h = ((max[1] >> 3) - self.y0 + 2) as usize;
        self.flat.clear();
        self.flat.resize(self.t.flats * self.w * self.w, f64::NAN);
        self.corner.clear();
        self.corner.resize(self.t.cells * self.w * self.w * self.h, f64::NAN);
        self.once.fill(([i32::MIN; 3], 0.0));
    }
    /// Above zero is rock, everything else is a cave (or water in one).
    pub fn density(&mut self, x: i32, y: i32, z: i32) -> f64 {
        self.eval(self.t.density, x, y, z)
    }

    pub fn eval(&mut self, id: Id, x: i32, y: i32, z: i32) -> f64 {
        match &self.t.nodes[id] {
            Node::Const(v) => *v,
            Node::YGradient { from, to, a, b } => {
                let t = (y as f64 - from) / (to - from);
                if t < 0.0 { *a } else if t > 1.0 { *b } else { lerp(t, *a, *b) }
            }
            Node::Add(a, b) => self.eval(*a, x, y, z) + self.eval(*b, x, y, z),
            Node::Mul(a, b) => {
                let v = self.eval(*a, x, y, z);
                if v == 0.0 { 0.0 } else { v * self.eval(*b, x, y, z) }
            }
            Node::Lerp(t, a, b) => {
                let t = self.eval(*t, x, y, z);
                if t == 0.0 {
                    self.eval(*a, x, y, z)
                } else if t == 1.0 {
                    self.eval(*b, x, y, z)
                } else {
                    lerp(t, self.eval(*a, x, y, z), self.eval(*b, x, y, z))
                }
            }
            Node::Min(a, b) => self.eval(*a, x, y, z).min(self.eval(*b, x, y, z)),
            Node::Max(a, b) => self.eval(*a, x, y, z).max(self.eval(*b, x, y, z)),
            Node::Abs(a) => self.eval(*a, x, y, z).abs(),
            Node::Square(a) => {
                let v = self.eval(*a, x, y, z);
                v * v
            }
            Node::Cube(a) => {
                let v = self.eval(*a, x, y, z);
                v * v * v
            }
            Node::HalfNegative(a) => {
                let v = self.eval(*a, x, y, z);
                if v > 0.0 { v } else { v * 0.5 }
            }
            Node::QuarterNegative(a) => {
                let v = self.eval(*a, x, y, z);
                if v > 0.0 { v } else { v * 0.25 }
            }
            Node::Invert(a) => 1.0 / self.eval(*a, x, y, z),
            Node::Squeeze(a) => {
                let c = self.eval(*a, x, y, z).clamp(-1.0, 1.0);
                c / 2.0 - c * c * c / 24.0
            }
            Node::Clamp(a, min, max) => self.eval(*a, x, y, z).clamp(*min, *max),
            Node::Range { input, min, max, inside, outside } => {
                let v = self.eval(*input, x, y, z);
                self.eval(if v >= *min && v < *max { *inside } else { *outside }, x, y, z)
            }
            Node::Intervals { input, limits, values } => {
                let v = self.eval(*input, x, y, z);
                let i = limits.iter().position(|l| v < *l).unwrap_or(limits.len());
                self.eval(values[i], x, y, z)
            }
            Node::Noise { noise, xz, y: ys } => self.t.noises[*noise].at(x as f64 * xz, y as f64 * ys, z as f64 * xz),
            Node::Shifted { noise, xz, dx, dz } => {
                let (sx, sz) = (self.eval(*dx, x, y, z), self.eval(*dz, x, y, z));
                self.t.noises[*noise].at(x as f64 * xz + sx, 0.0, z as f64 * xz + sz)
            }
            Node::ShiftX(n) => self.t.noises[*n].at(x as f64 * 0.25, 0.0, z as f64 * 0.25) * 4.0,
            Node::ShiftZ(n) => self.t.noises[*n].at(z as f64 * 0.25, x as f64 * 0.25, 0.0) * 4.0,
            Node::Blended(b) => b.at(x, y, z),
            Node::Spline(s) => self.spline(s, x, y, z) as f64,
            Node::Flat(a, slot) => {
                let (i, j) = (((x >> 2) - self.x0) as usize, ((z >> 2) - self.z0) as usize);
                debug_assert!(i < self.w && j < self.w, "outside the covered box");
                let k = (slot * self.w + i) * self.w + j;
                if self.flat[k].is_nan() {
                    self.flat[k] = self.eval(*a, x & !3, 0, z & !3);
                }
                self.flat[k]
            }
            Node::Once(a, slot) => {
                if self.once[*slot].0 != [x, y, z] {
                    let v = self.eval(*a, x, y, z);
                    self.once[*slot] = ([x, y, z], v);
                }
                self.once[*slot].1
            }
            Node::Cells(a, slot) => {
                let (fx, fy, fz) = ((x & 3) as f64 / 4.0, (y & 7) as f64 / 8.0, (z & 3) as f64 / 4.0);
                let (cx, cy, cz) = (x >> 2, y >> 3, z >> 2);
                let mut c = |dx, dy, dz| self.corner(*a, *slot, cx + dx, cy + dy, cz + dz);
                // A side that counts zero is skipped; the result is the same number.
                let mut col = |dx, dz| if fy == 0.0 { c(dx, 0, dz) } else { lerp(fy, c(dx, 0, dz), c(dx, 1, dz)) };
                let mut row = |dz| if fx == 0.0 { col(0, dz) } else { lerp(fx, col(0, dz), col(1, dz)) };
                if fz == 0.0 { row(0) } else { lerp(fz, row(0), row(1)) }
            }
        }
    }

    fn corner(&mut self, a: Id, slot: usize, cx: i32, cy: i32, cz: i32) -> f64 {
        let (i, j, k) = ((cx - self.x0) as usize, (cy - self.y0) as usize, (cz - self.z0) as usize);
        debug_assert!(i < self.w && j < self.h && k < self.w, "outside the covered box");
        let at = ((slot * self.w + i) * self.w + k) * self.h + j;
        if self.corner[at].is_nan() {
            self.corner[at] = self.eval(a, cx * 4, cy * 8, cz * 4);
        }
        self.corner[at]
    }

    fn spline(&mut self, s: &Spline, x: i32, y: i32, z: i32) -> f32 {
        let Spline::Points { input, at, values, slopes } = s else {
            let Spline::Value(v) = s else { unreachable!() };
            return *v;
        };
        let v = self.eval(*input, x, y, z) as f32;
        let after = at.partition_point(|l| *l <= v);
        let extend = |value: f32, i: usize| if slopes[i] == 0.0 { value } else { value + slopes[i] * (v - at[i]) };
        if after == 0 {
            return extend(self.spline(&values[0], x, y, z), 0);
        }
        let i = after - 1;
        if after == at.len() {
            return extend(self.spline(&values[i], x, y, z), i);
        }
        let span = at[i + 1] - at[i];
        let t = (v - at[i]) / span;
        let (a, b) = (self.spline(&values[i], x, y, z), self.spline(&values[i + 1], x, y, z));
        let (p, q) = (slopes[i] * span - (b - a), -slopes[i + 1] * span + (b - a));
        let mix = |t: f32, a: f32, b: f32| a + t * (b - a);
        mix(t, a, b) + t * (1.0 - t) * mix(t, p, q)
    }
}
