//! The funnel: every chunk goes through cheap checks first, and only a few get to the expensive ones.
use crate::carver::Dug;
use crate::density::{Area, Terrain};
use crate::geode::{self, Geode, REACH};
use crate::lush::maybe_lush;
use crate::mineshaft::{self, Kind, Piece};
use crate::noise::Normal;
use crate::rng::Decoration;
use std::collections::BTreeMap;
use std::sync::atomic::{AtomicI32, Ordering};

/// How far a plant can be from a block that counts as lush caves: patches reach 8 blocks from their centre, and the
/// game blurs biome borders by up to 4 more.
const LUSH_NEAR: i32 = 12;

pub struct World {
    pub terrain: Terrain,
    decoration: Decoration,
    shape: Normal,
    pub seed: i64,
    geode_index: i32,
}

/// Blocks a chunk may overwrite where the lower half of a small dripleaf could have been.
pub type Cuts = BTreeMap<[i32; 2], Vec<[i32; 3]>>;

/// How many geodes reached each step.
#[derive(Default, Clone, Copy, Debug)]
pub struct Counts {
    pub chunks: u64,
    pub geodes: u64,
    pub lush: u64,
    pub placed: u64,
    pub floors: u64,
    pub shafts: u64,
    pub shaft_pieces: u64,
    pub shaft_floors: u64,
}

impl Counts {
    fn add(&mut self, o: &Counts) {
        self.chunks += o.chunks;
        self.geodes += o.geodes;
        self.lush += o.lush;
        self.placed += o.placed;
        self.floors += o.floors;
        self.shafts += o.shafts;
        self.shaft_pieces += o.shaft_pieces;
        self.shaft_floors += o.shaft_floors;
    }
}

impl World {
    pub fn new(dir: &std::path::Path, seed: i64, geode_index: i32) -> World {
        World { terrain: Terrain::load(dir, seed), decoration: Decoration::new(seed), shape: geode::shape_noise(seed), seed, geode_index }
    }

    pub fn chunk(&self, area: &mut Area, cx: i32, cz: i32, n: &mut Counts, out: &mut Cuts) {
        n.chunks += 1;
        if let Some(cuts) = self.geode(area, cx, cz, n) {
            out.entry([cx, cz]).or_default().extend(cuts);
        }
        if let Some(pieces) = mineshaft::at(self.seed, cx, cz) {
            n.shafts += 1;
            for p in pieces {
                self.mineshaft(area, &p, n, out);
            }
        }
    }

    /// Mineshafts build chunk by chunk, so the chunk that overwrites a block is the one the block is in.
    fn mineshaft(&self, area: &mut Area, piece: &Piece, n: &mut Counts, out: &mut Cuts) {
        let (min, max) = (piece.min.map(|v| v - LUSH_NEAR), piece.max.map(|v| v + LUSH_NEAR));
        area.cover(min, max);
        if !self.any_lush(area, min, max) {
            return;
        }
        n.shaft_pieces += 1;
        // Layers that are dug while the one above can stay.
        let (low, high) = (piece.min[1], piece.max[1]);
        let layers: Vec<i32> = match piece.kind {
            Kind::Corridor => vec![low + 1, low + 2],
            Kind::Crossing if high > low + 2 => vec![low + 2, high],
            Kind::Crossing => vec![high],
            Kind::Room | Kind::Stairs => (low..=high).collect(),
        };
        let mut found = false;
        let mut dug = None;
        let (dig_min, dig_max) = (piece.min.map(|v| v - 1), piece.max.map(|v| v + 1));
        let mut open = |area: &mut Area, p: [i32; 3]| {
            area.density(p[0], p[1], p[2]) <= 0.0 || dug.get_or_insert_with(|| Dug::new(self.seed, dig_min, dig_max)).at(p)
        };
        for x in piece.min[0]..=piece.max[0] {
            for z in piece.min[2]..=piece.max[2] {
                for &y in &layers {
                    if open(area, [x, y + 1, z]) && (!open(area, [x, y, z]) || !open(area, [x, y - 1, z])) {
                        if self.plant_near(area, [x, y, z]) {
                            out.entry([x >> 4, z >> 4]).or_default().push([x, y, z]);
                            found = true;
                        }
                    }
                }
            }
        }
        n.shaft_floors += found as u64;
    }

    fn geode(&self, area: &mut Area, cx: i32, cz: i32, n: &mut Counts) -> Option<Vec<[i32; 3]>> {
        let (origin, random) = geode::origin(&self.decoration, cx, cz, self.geode_index)?;
        n.geodes += 1;
        let around = |by: i32| (origin.map(|v| v - by), origin.map(|v| v + by));
        let (min, max) = around(REACH + LUSH_NEAR);
        area.cover(min, max);
        if !self.any_lush(area, min, max) {
            return None;
        }
        n.lush += 1;
        // Points sit 4 to 6 blocks off the origin, so one box holds the points and the whole geode.
        let (min, max) = around(REACH + 1);
        let mut dug = None;
        let mut open = |area: &mut Area, p: [i32; 3]| {
            area.density(p[0], p[1], p[2]) <= 0.0 || dug.get_or_insert_with(|| Dug::new(self.seed, min, max)).at(p)
        };
        let geode = Geode::new(origin, random, |p| open(area, p))?;
        n.placed += 1;
        let mut cuts = Vec::new();
        for x in min[0] + 1..max[0] {
            for z in min[2] + 1..max[2] {
                // Going down: the first covered block below an uncovered one is a top edge.
                let mut above = false;
                for y in (min[1] + 1..max[1]).rev() {
                    let covered = y > -64 && geode.covers(&self.shape, [x, y, z]);
                    if covered && !above && open(area, [x, y + 1, z]) && (!open(area, [x, y, z]) || !open(area, [x, y - 1, z])) {
                        cuts.push([x, y, z]);
                    }
                    above = covered;
                }
            }
        }
        cuts.retain(|p| self.plant_near(area, *p));
        if cuts.is_empty() {
            return None;
        }
        n.floors += 1;
        Some(cuts)
    }

    /// Could a patch of dripleaf reach this block? Its centre is up to 8 blocks away sideways and 6 up or down (5 for
    /// the patch, 1 for the plant), and has to be in lush caves, where biome borders are blurred by up to 4 more.
    fn plant_near(&self, area: &mut Area, p: [i32; 3]) -> bool {
        self.any_lush(area, [p[0] - 12, p[1] - 10, p[2] - 12], [p[0] + 12, p[1] + 10, p[2] + 12])
    }

    fn any_lush(&self, area: &mut Area, min: [i32; 3], max: [i32; 3]) -> bool {
        let steps = |i: usize| (min[i] >> 2..=max[i] >> 2).map(|q| q * 4);
        steps(0).any(|x| steps(2).any(|z| steps(1).any(|y| maybe_lush(area, &self.terrain, x, y, z))))
    }

    /// Everything in a square of chunks, using every thread.
    pub fn square(&self, min: [i32; 2], max: [i32; 2], threads: usize) -> (Cuts, Counts) {
        let next = AtomicI32::new(min[0]);
        let (mut cuts, mut counts) = (Cuts::new(), Counts::default());
        std::thread::scope(|s| {
            let work = || {
                let mut area = Area::new(&self.terrain);
                let (mut cuts, mut n) = (Cuts::new(), Counts::default());
                loop {
                    let cx = next.fetch_add(1, Ordering::Relaxed);
                    if cx > max[0] {
                        return (cuts, n);
                    }
                    for cz in min[1]..=max[1] {
                        self.chunk(&mut area, cx, cz, &mut n, &mut cuts);
                    }
                }
            };
            let all: Vec<_> = (0..threads).map(|_| s.spawn(work)).collect();
            for t in all {
                let (c, n) = t.join().unwrap();
                for (k, v) in c {
                    cuts.entry(k).or_default().extend(v);
                }
                counts.add(&n);
            }
        });
        for v in cuts.values_mut() {
            v.sort();
            v.dedup();
        }
        (cuts, counts)
    }
}
