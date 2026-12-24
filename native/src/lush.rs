//! Where lush caves are, from the climate alone.
use crate::density::{Area, Terrain};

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
