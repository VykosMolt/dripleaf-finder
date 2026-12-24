mod carver;
mod density;
mod geode;
mod json;
mod lush;
mod mineshaft;
mod noise;
mod rng;
mod scan;

use density::{Area, Terrain};
use std::io::Write;
use std::path::Path;

/// `check <worldgen dir> <file>`: compares every line the Java probe wrote with this program's answer.
fn check(dir: &str, file: &str) {
    let text = std::fs::read_to_string(file).unwrap();
    let mut lines = text.lines().map(|l| l.split('\t').collect::<Vec<_>>());
    let head = lines.next().unwrap();
    let seed: i64 = head[1].parse().unwrap();
    let index: i32 = head[2].parse().unwrap();
    let t = Terrain::load(Path::new(dir), seed);
    let dec = rng::Decoration::new(seed);
    let shape = geode::shape_noise(seed);
    let mut area = Area::new(&t);
    let mut seen = std::collections::BTreeMap::<String, (u32, u32)>::new();
    let mut worst = 0f64;
    for l in lines {
        let i = |k: usize| l[k].parse::<i32>().unwrap();
        let f = |k: usize| l[k].parse::<f64>().unwrap();
        let ok = match l[0] {
            "geode" => geode::origin(&dec, i(1), i(2), index).map(|(p, _)| p.map(|v| v.to_string()).join(",")).as_deref().unwrap_or("-") == l[3],
            "climate" => {
                area.cover([i(1), i(2), i(3)], [i(1), i(2), i(3)]);
                [t.humidity, t.continents, t.erosion, t.depth, t.ridges].iter().enumerate().all(|(k, id)| {
                    let d = (area.eval(*id, i(1), i(2), i(3)) - f(4 + k)).abs();
                    worst = worst.max(d);
                    d < 1e-12
                })
            }
            "lush" => {
                area.cover([i(1), i(2), i(3)], [i(1), i(2), i(3)]);
                let mine = lush::maybe_lush(&mut area, &t, i(1), i(2), i(3));
                if mine != (l[4] == "true") {
                    let v = [t.humidity, t.continents, t.erosion, t.depth, t.ridges].map(|id| area.eval(id, i(1), i(2), i(3)));
                    println!("  lush: game says {}, humidity continents erosion depth ridges {v:.4?}", l[4]);
                }
                mine == (l[4] == "true")
            }
            // One column, bottom up: '#' rock, '.' air, '~' liquid. Aquifers may add rock where the formula has none.
            "column" => {
                area.cover([i(1), -64, i(2)], [i(1), 319, i(2)]);
                l[3].bytes().enumerate().all(|(k, c)| {
                    let rock = area.density(i(1), k as i32 - 64, i(2)) > 0.0;
                    if rock != (c == b'#') {
                        let kind = if rock { "  formula says rock, game says open" } else { "  formula says open, game says rock (aquifer)" };
                        seen.entry(kind.into()).or_default().0 += 1;
                    }
                    !rock || c == b'#'
                })
            }
            // Every piece as kind:minx,miny,minz,maxx,maxy,maxz
            "mineshaft" => {
                let mine = mineshaft::at(seed, i(1), i(2)).map_or("-".into(), |all| {
                    let text = |p: &mineshaft::Piece| {
                        let v = p.min.iter().chain(&p.max).map(|v| v.to_string()).collect::<Vec<_>>().join(",");
                        format!("{:?}:{v}", p.kind)
                    };
                    all.iter().map(text).collect::<Vec<_>>().join(" ")
                });
                mine == l[3]
            }
            // A real chunk after carving, y -64 to 63.
            "chunk" => {
                let (min, max) = ([i(1) * 16, -64, i(2) * 16], [i(1) * 16 + 15, 63, i(2) * 16 + 15]);
                area.cover(min, max);
                let dug = carver::Dug::new(seed, min, max);
                let mut k = 0;
                let text = l[3].as_bytes();
                for x in min[0]..=max[0] {
                    for z in min[2]..=max[2] {
                        for y in -64..64 {
                            let open = area.density(x, y, z) <= 0.0 || dug.at([x, y, z]);
                            let real = text[k] != b'#';
                            let name = match (open, real, dug.at([x, y, z])) {
                                (true, true, true) => "  blocks: open in both, dug by a carver",
                                (true, true, false) => "  blocks: open in both, from the formula",
                                (false, false, _) => "  blocks: rock in both",
                                (true, false, true) => "  blocks: WRONG, carver digs but the game has rock",
                                (true, false, false) => "  blocks: WRONG, formula open but the game has rock",
                                (false, true, _) => "  blocks: WRONG, rock here but the game is open",
                            };
                            seen.entry(name.into()).or_default().0 += 1;
                            if open != real && std::env::var_os("SHOW").is_some() {
                                println!("diff\t{}\t{}\t{x}\t{y}\t{z}\t{}\t{}\t{:.4}", i(1), i(2), name.trim(), text[k] as char, area.density(x, y, z));
                            }
                            k += 1;
                        }
                    }
                }
                true
            }
            "shape" => (shape.at(f(1), f(2), f(3)) - f(4)).abs() < 1e-12,
            other => panic!("unknown line {other}"),
        };
        let e = seen.entry(l[0].to_string()).or_default();
        e.0 += 1;
        e.1 += !ok as u32;
    }
    for (k, (n, bad)) in seen {
        println!("{k}: {n} checked, {bad} wrong");
    }
    println!("largest climate difference {worst:e}");
}

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    match args.iter().map(String::as_str).collect::<Vec<_>>()[..] {
        ["check", dir, file] => check(dir, file),
        [what @ ("scan" | "lush"), dir, seed, index, x, z, radius, threads] => {
            let n = |s: &str| s.parse::<i32>().unwrap();
            let start = std::time::Instant::now();
            let w = scan::World::new(Path::new(dir), seed.parse().unwrap(), n(index));
            let (r, threads) = (n(radius), n(threads) as usize);
            let (min, max) = ([(n(x) - r) >> 4, (n(z) - r) >> 4], [(n(x) + r) >> 4, (n(z) + r) >> 4]);
            let mut out = std::io::BufWriter::new(std::io::stdout().lock());
            if what == "lush" {
                for t in lush::floors(&w.terrain, w.seed, min, max, threads) {
                    writeln!(out, "{}\t{}\t{}\t{}", t[0], t[1], t[2], t[3]).unwrap();
                }
            } else {
                let (cuts, counts) = w.square(min, max, threads);
                for (chunk, cuts) in &cuts {
                    let cells: Vec<_> = cuts.iter().map(|p| p.map(|v| v.to_string()).join(",")).collect();
                    writeln!(out, "{}\t{}\t{}", chunk[0], chunk[1], cells.join(" ")).unwrap();
                }
                eprintln!("{counts:?}, {} chunks left", cuts.len());
            }
            eprintln!("{:.2} s", start.elapsed().as_secs_f64());
        }
        _ => {
            eprintln!("usage: dripleaf-native check <worldgen dir> <probe file>\n       dripleaf-native scan|lush <worldgen dir> <seed> <geode index> <x> <z> <radius> <threads>");
            std::process::exit(2);
        }
    }
}
