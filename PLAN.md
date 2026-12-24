# Fast seed search

Goal: find spliced small dripleaf from the seed without generating the whole area.

## What it should become
- Two front ends over one Rust core: a web page with a map, and the client addon.
- Both let you pick the world generation version (1.18 to 26.3) and the server type (Vanilla, Paper, Folia, ...).
- Branches `26.2` and `26.3` are the client versions of the addon; the world version is independent of them.
- Later, as an experiment: the same core in Rattle or Blood.

## Why it is slow
The old search generates and decorates every lush cave chunk, twice (ascending and descending order). Reference:
radius 4000 around 0 0, seed 6608149111735331168, 66,348 chunks per order. Times: see Results.

## The idea
A spliced top half needs ANOTHER chunk to replace the lower half later. In 5 logged worlds that was always a geode or a
mineshaft, and both depend on the seed alone. So check from cheap to expensive:
1. geode or mineshaft here? (random numbers only)
2. lush caves near it? (climate noise)
3. a cave floor that it overwrites while the block above stays? (terrain formula + carvers)
4. the game's own generation for the chunks that are left, in the order that produces the splice

## Rules
- Nothing real may get lost in steps 1 to 3. Checked against the old search and a server that logs every cut plant.
- Test servers run without network (`native/check/build.sh`, `native/check/run.sh`).
- Tests are not weakened to pass.

## How it works now
- `native/`: Rust, no dependencies. `scan` lists the chunks that can cut a small dripleaf (geodes, mineshafts), `lush` the
  lush caves with an estimate of their floor. Reads the game's own worldgen JSON, which the search server writes out.
- `src/era/fast-26`: `FastGen` runs the game's generation steps on private chunks, `FastSearch` decides which ones.
  1. Cheap pass: only the chunks a dripleaf can come from (a patch reaches 8 blocks), without their surroundings, from
     W, E, N and S. Most areas end here.
  2. What had a dripleaf in the way: all 8 directions, with 2 rings around it.
- `Web`: a local page around the same search. `dist.py` puts it into `dist/web`.
- Both branches have the same code. They only differ in `nodes/nodes.tsv` (which version the addon is for) and the README.
- The addon compiles against `src/autism-stubs`, no AUTISM jar needed.

## Checked
- Rust against the real 26.2 classes (`native/check/probe/Probe.java`): 200,000 geode chunks, 20,000 climate points
  (bit-identical), 1,500 full columns, 2,329 mineshafts: 0 wrong. Lush caves 400,000 points: 2 extra, none missing.
- `FastGen` against the server's own chunks, 160 spots each on 26.2 and 26.3, 283 million blocks: 0 different.
- Carved terrain in Rust against 300 real chunks: 0.6% of the blocks differ (mostly aquifers, 1 chunk has 5,475). Not
  looked into yet.
- Lush cave floor in Rust against the game: same caves, 23% more floor in total because water counts as air.
- The rows of `smoke/engines.tsv` for the old way.

## Results (seed 6608149111735331168, 0 0, radius 4000, Core Ultra laptop)
| | time | CPU seconds | memory |
|---|---|---|---|
| old search, both orders at once | 681 s | | |
| now, 26.2, 6 threads | 139 s | 670 | 1.2 GB |
| now, 26.3, 6 threads | 101 s | 476 | 1.1 GB |
| now, 26.3, 10 threads, radius 10,000 | 306 s | 2220 | 1.1 GB |

Radius 1500 around 1500 -160, each with three other runs next to it: 424 CPU seconds for all 8 directions everywhere, 173
with the cheap pass.

## The catch: order
Whether a splice appears depends on what was generated around it before. The same spot from W and from NW agrees only
about a third of the time. So a find is "x of 8 directions".

What the cheap pass misses, measured on 154 dripleafs near possible cuts (radius 1500): of those there in 3 directions it
catches 12 of 14, in 2 directions 26 of 31, in 1 direction 67 of 109. Looking at the neighbours too would catch 14 of 14 for
about 45% more CPU.

Walked up to on real vanilla servers (`WALK=` in `native/check/run.sh`), 3 places on 26.2 and 24 on 26.3 (radius 10,000):
| | listed side | another side |
|---|---|---|
| 3 of 8 | 19 of 21 | 0 of 6 |
| 2 of 8 | 10 of 16 | 0 of 8 |
| 1 of 8 | 4 of 12 | 0 of 11 |

Paper and Folia use another chunk system and are not tested.

The generation step has to stay: the calculation leaves 2,641 chunks, a handful have a splice.

## Not done
- Paper and Folia: measure the order their chunk system uses. The server type picker only makes sense after that.
- fast search for 1.18 to 26.1: `FastGen` needs one variant per chunk API, the Rust reader the older JSON
- the addon in the 26.3 client: built and checked, not looked at in the game yet
- trial chambers as cutters (seen: tuff bricks took a whole plant twice, never only the lower half)
- same kernel in Rattle and Blood as an experiment (needs compilers, ask first)
