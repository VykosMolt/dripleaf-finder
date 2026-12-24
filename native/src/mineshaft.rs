//! Mineshaft layouts. Only the pieces' boxes matter here, not what is built inside them.
use crate::rng::{Bits, Legacy};

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Kind {
    Room,
    Corridor,
    Crossing,
    Stairs,
}

#[derive(Clone, Copy, PartialEq)]
enum Dir {
    North,
    South,
    West,
    East,
}
use Dir::*;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Piece {
    pub kind: Kind,
    pub min: [i32; 3],
    pub max: [i32; 3],
}

/// The game stops branching this deep and this far out.
const DEPTH: i32 = 8;
const REACH: i32 = 80;

struct Builder {
    pieces: Vec<Piece>,
    r: Legacy,
}

/// The mineshaft that starts in this chunk. Badlands have their own kind close to the surface, which is not covered.
pub fn at(seed: i64, cx: i32, cz: i32) -> Option<Vec<Piece>> {
    if Legacy::large(seed, cx, cz).double() >= 0.004f32 as f64 {
        return None;
    }
    let mut r = Legacy::large(seed, cx, cz);
    r.double();
    let min = [cx * 16 + 2, 50, cz * 16 + 2];
    let max = [min[0] + 7 + r.int(6), 54 + r.int(6), min[2] + 7 + r.int(6)];
    let mut b = Builder { pieces: vec![Piece { kind: Kind::Room, min, max }], r };
    b.room(min, max);
    // Moved down to a random height below the sea.
    let (lo, hi) = (b.pieces.iter().map(|p| p.min[1]).min()?, b.pieces.iter().map(|p| p.max[1]).max()?);
    let mut top = hi - lo + 1 - 64 + 1;
    if top < 53 {
        top += b.r.int(53 - top);
    }
    for p in &mut b.pieces {
        p.min[1] += top - hi;
        p.max[1] += top - hi;
    }
    Some(b.pieces)
}

impl Builder {
    fn room(&mut self, min: [i32; 3], max: [i32; 3]) {
        let tall = (max[1] - min[1] + 1 - 4).max(1);
        for side in [North, South, West, East] {
            let along = if matches!(side, North | South) { 0 } else { 2 };
            let span = max[along] - min[along] + 1;
            let mut pos = 0;
            while pos < span {
                pos += self.r.int(span);
                if pos + 3 > span {
                    break;
                }
                let y = min[1] + self.r.int(tall) + 1;
                let foot = match side {
                    North => [min[0] + pos, y, min[2] - 1],
                    South => [min[0] + pos, y, max[2] + 1],
                    West => [min[0] - 1, y, min[2] + pos],
                    East => [max[0] + 1, y, min[2] + pos],
                };
                self.add(foot, side, 0);
                pos += 4;
            }
        }
    }

    fn add(&mut self, foot: [i32; 3], dir: Dir, depth: i32) {
        let start = self.pieces[0].min;
        if depth > DEPTH || (foot[0] - start[0]).abs() > REACH || (foot[2] - start[2]).abs() > REACH {
            return;
        }
        let depth = depth + 1;
        let pick = self.r.int(100);
        if pick >= 80 {
            let top = if self.r.int(4) == 0 { 6 } else { 2 };
            if let Some((min, max)) = self.free(foot, dir, 5, -1, 3, 0, top) {
                self.pieces.push(Piece { kind: Kind::Crossing, min, max });
                self.crossing(min, max, dir, depth);
            }
        } else if pick >= 70 {
            if let Some((min, max)) = self.free(foot, dir, 9, 0, 2, -5, 2) {
                self.pieces.push(Piece { kind: Kind::Stairs, min, max });
                self.add(ahead(min, max, dir, 0, min[1]), dir, depth);
            }
        } else {
            let mut sections = self.r.int(3) + 2;
            while sections > 0 {
                if let Some((min, max)) = self.free(foot, dir, sections * 5, 0, 2, 0, 2) {
                    let rails = self.r.int(3) == 0;
                    if !rails {
                        self.r.int(23); // spider corridor or not
                    }
                    self.pieces.push(Piece { kind: Kind::Corridor, min, max });
                    self.corridor(min, max, dir, depth);
                    return;
                }
                sections -= 1;
            }
        }
    }

    /// The box in front of `foot` if nothing is there yet: `long` blocks ahead, `from..=to` sideways.
    #[allow(clippy::too_many_arguments)]
    fn free(&self, foot: [i32; 3], dir: Dir, long: i32, from: i32, to: i32, low: i32, high: i32) -> Option<([i32; 3], [i32; 3])> {
        let l = long - 1;
        let (x, z) = match dir {
            North => ([from, to], [-l, 0]),
            South => ([from, to], [0, l]),
            West => ([-l, 0], [from, to]),
            East => ([0, l], [from, to]),
        };
        let min = [foot[0] + x[0], foot[1] + low, foot[2] + z[0]];
        let max = [foot[0] + x[1], foot[1] + high, foot[2] + z[1]];
        let hit = self.pieces.iter().any(|p| (0..3).all(|i| p.max[i] >= min[i] && p.min[i] <= max[i]));
        (!hit).then_some((min, max))
    }

    fn crossing(&mut self, min: [i32; 3], max: [i32; 3], dir: Dir, depth: i32) {
        let sides = match dir {
            North => [North, West, East],
            South => [South, West, East],
            West => [North, South, West],
            East => [North, South, East],
        };
        let foot = |side: Dir, y: i32| ahead(min, max, side, 1, y);
        for side in sides {
            self.add(foot(side, min[1]), side, depth);
        }
        if max[1] - min[1] + 1 > 3 {
            for side in [North, West, East, South] {
                if self.r.next(1) != 0 {
                    self.add(foot(side, min[1] + 4), side, depth);
                }
            }
        }
    }

    fn corridor(&mut self, min: [i32; 3], max: [i32; 3], dir: Dir, depth: i32) {
        let end = self.r.int(4);
        let y = min[1] - 1 + self.r.int(3);
        // At the end it goes on ahead or turns off beside the last section.
        let (foot, turn) = match (dir, end) {
            (_, 0 | 1) => (ahead(min, max, dir, 0, y), dir),
            (North, 2) => ([min[0] - 1, y, min[2]], West),
            (North, _) => ([max[0] + 1, y, min[2]], East),
            (South, 2) => ([min[0] - 1, y, max[2] - 3], West),
            (South, _) => ([max[0] + 1, y, max[2] - 3], East),
            (West, 2) => ([min[0], y, min[2] - 1], North),
            (West, _) => ([min[0], y, max[2] + 1], South),
            (East, 2) => ([max[0] - 3, y, min[2] - 1], North),
            (East, _) => ([max[0] - 3, y, max[2] + 1], South),
        };
        self.add(foot, turn, depth);
        if depth >= DEPTH {
            return;
        }
        let lengthways = if matches!(dir, North | South) { 2 } else { 0 };
        let mut at = min[lengthways] + 3;
        while at + 3 <= max[lengthways] {
            let pick = self.r.int(5);
            if pick < 2 {
                let (foot, side) = match (lengthways, pick) {
                    (0, 0) => ([at, min[1], min[2] - 1], North),
                    (0, _) => ([at, min[1], max[2] + 1], South),
                    (_, 0) => ([min[0] - 1, min[1], at], West),
                    _ => ([max[0] + 1, min[1], at], East),
                };
                self.add(foot, side, depth + 1);
            }
            at += 5;
        }
    }
}

/// One step out of a box on one side, `inset` blocks from its corner.
fn ahead(min: [i32; 3], max: [i32; 3], dir: Dir, inset: i32, y: i32) -> [i32; 3] {
    match dir {
        North => [min[0] + inset, y, min[2] - 1],
        South => [min[0] + inset, y, max[2] + 1],
        West => [min[0] - 1, y, min[2] + inset],
        East => [max[0] + 1, y, min[2] + inset],
    }
}
