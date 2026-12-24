//! Where lush caves are, from the climate alone.
use crate::carver::Dug;
use crate::density::{Area, Terrain};
use std::collections::BTreeMap;
use std::sync::atomic::{AtomicI32, Ordering};

fn quantize(v: f64) -> i64 {
    (v as f32 * 10000.0f32) as i64
}

fn outside(v: i64, min: i64, max: i64) -> i64 {
    let d = (v - max).max(min - v).max(0);
    d * d
}

/// The biome with the smallest distance wins. Surface biomes cover every climate at depth 0 and 1, so their
/// distance is the depth alone, and only the other cave biomes need their own line. A tie counts as lush: the
/// game's pick then depends on its search tree.
pub fn maybe_lush(area: &mut Area, t: &Terrain, x: i32, y: i32, z: i32) -> bool {
    let (x, y, z) = (x & !3, y & !3, z & !3);
    let depth = quantize(area.eval(t.depth, x, y, z));
    let surface = (depth * depth).min((depth - 10000) * (depth - 10000));
    let cave = outside(depth, 2000, 9000);
    let lush = outside(quantize(area.eval(t.humidity, x, y, z)), 7000, 10000) + cave;
    if lush > surface {
        return false;
    }
    let continents = quantize(area.eval(t.continents, x, y, z));
    // Only mushroom fields go below -1, down to -1.2.
    let ocean = outside(continents, -10000, 10000) - outside(continents, -12000, 10000);
    if lush + ocean > surface || lush + outside(continents, -10000, 10000) > outside(continents, 8000, 10000) + cave {
        return false;
    }
    let erosion = quantize(area.eval(t.erosion, x, y, z));
    if lush > outside(erosion, -10000, -3750) + (depth - 11000) * (depth - 11000) {
        return false;
    }
    let ridges = quantize(area.eval(t.ridges, x, y, z));
    lush + outside(erosion, -10000, 10000) + outside(ridges, -10000, 10000) <= outside(continents, -1900, 5500) + outside(erosion, 4500, 10000) + outside(ridges, -11000, -8500) + cave
}

/// Cave floor in lush caves, one line per 8x8 chunks: x, y and z of its best chunk and the floor area in blocks.
/// Estimated from every fourth column, and water counts as air. Largest first.
pub fn floors(t: &Terrain, seed: i64, min: [i32; 2], max: [i32; 2], threads: usize) -> Vec<[i64; 4]> {
    let next = AtomicI32::new(min[0] >> 3);
    let mut all = std::thread::scope(|s| {
        let work = || {
            let mut area = Area::new(t);
            let mut out = vec![];
            loop {
                let tx = next.fetch_add(1, Ordering::Relaxed);
                if tx > max[0] >> 3 {
                    return out;
                }
                for tz in min[1] >> 3..=max[1] >> 3 {
                    let mut best = BTreeMap::new();
                    for cx in (tx * 8).max(min[0])..=(tx * 8 + 7).min(max[0]) {
                        for cz in (tz * 8).max(min[1])..=(tz * 8 + 7).min(max[1]) {
                            let (cells, heights) = floor(&mut area, t, seed, cx, cz);
                            if cells > 0 {
                                best.insert((cells, -cx, -cz), heights);
                            }
                        }
                    }
                    if let Some((&(cells, cx, cz), &heights)) = best.last_key_value() {
                        let total: i64 = best.keys().map(|k| k.0).sum();
                        out.push([-cx as i64 * 16 + 8, heights.div_euclid(cells), -cz as i64 * 16 + 8, total * 16]);
                    }
                }
            }
        };
        let threads: Vec<_> = (0..threads).map(|_| s.spawn(work)).collect();
        threads.into_iter().flat_map(|t| t.join().unwrap()).collect::<Vec<_>>()
    });
    all.sort_by_key(|t| (-t[3], t[0], t[2]));
    all
}

/// Floor blocks in the sampled columns of a chunk, and the sum of their heights.
fn floor(area: &mut Area, t: &Terrain, seed: i64, cx: i32, cz: i32) -> (i64, i64) {
    let (mut cells, mut heights) = (0, 0);
    let (min, max) = ([cx * 16, -64, cz * 16], [cx * 16 + 15, 128, cz * 16 + 15]);
    area.cover(min, max);
    let mut dug = None;
    for i in 0..16 {
        let (x, z) = (cx * 16 + (i & 3) * 4, cz * 16 + (i >> 2) * 4);
        // Too dry for lush caves at any depth.
        if outside(quantize(area.eval(t.humidity, x, 0, z)), 7000, 10000) > 5000 * 5000 {
            continue;
        }
        for quart in -16..32 {
            if !maybe_lush(area, t, x, quart * 4, z) {
                continue;
            }
            let dug = dug.get_or_insert_with(|| Dug::new(seed, min, max));
            for y in quart * 4..quart * 4 + 4 {
                let mut open = |y: i32| area.density(x, y, z) <= 0.0 || dug.at([x, y, z]);
                if y > -64 && open(y) && !open(y - 1) {
                    cells += 1;
                    heights += y as i64;
                }
            }
        }
    }
    (cells, heights)
}
