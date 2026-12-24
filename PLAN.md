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

## Done
- `native/`: Rust, no dependencies. Random, noise, terrain formula (reads the game's JSON), geodes, lush caves, carvers,
  mineshaft layouts.
- Checked against the real 26.2 classes (`native/check/probe/Probe.java`), seed above: 200,000 geode chunks,
  20,000 climate points (bit-identical), 1,500 full columns, 2,329 mineshafts: 0 wrong. Lush caves 400,000 points: 2
  extra, none missing.
- Carved terrain against 300 real chunks: 0.6% of the blocks differ (mostly aquifers, 1 chunk has 5,475). Not looked into yet.
- `native/check/src`: `Checker` (takes the list from the native scan) and `FastGen` (runs the game's own
  generation steps on private chunks, one area per thread, no chunk queue, nothing saved).
  `verify`: 200 spots, 176,947,200 blocks, 0 different from the server's own chunks.

## Results (seed 6608149111735331168, 0 0, radius 4000, Core Ultra laptop, 24 threads)
| | both orders |
|---|---|
| old search | 681 s |
| native scan (251,001 chunks to 2,641) | 1.3 s |
| candidates through the server's chunk queue | 120 s |
| candidates through `FastGen`, 2 orders without neighbours | 24 to 38 s |
| candidates through `FastGen`, 8 directions with 3 rings of neighbours | 75 to 92 s |

Native scan of radius 40,000 (25 million chunks): 122 s, 240,736 chunks left.

## The catch: order
Whether a splice appears depends on what was generated around it before, not on the seed alone. So nothing the old search
or this one lists is certain. `FastGen` makes terrain once per area and decorates 8 copies of it, one for every direction a
player can come from. Radius 4000 on 26.3: 6 to 9 places, each in 1 of 8 directions, and the direction changes a bit with
the size of the areas (`-Dtile=3|4|5`).

Checked with the real 26.3 server (`walk=` in Checker: a loaded square of view distance 8 moves up to the place):
- from the listed direction: 2 of 11 there (3583 21 -3425 from NW, 174 -6 -1310 from S)
- from the opposite one: 0 of 11
Small numbers, vanilla only. Paper and Folia use another chunk system and are not tested.

The generation step has to stay: 2,641 chunks after the calculation, 6 to 9 real ones. The calculation alone would be
wrong about 99.7% of the time.

26.3: native scan gives exactly the same list as 26.2. `FastGen` runs on both from one source; 200 spots,
176,947,200 blocks each, 0 different from the server, also when a copy is decorated after another order.

## Next
- show "x of 8" and the directions, best ones first
- put `Checker`/`FastGen` into the real search engine (`cuts=` in search.properties), old way for versions without it
- world versions: JSON out of the server jar, feature numbers per version
- web GUI with map, then the addon; branch 26.3 of the addon
- trial chambers as cutters (seen: tuff bricks took a whole plant twice, never only the lower half)
- same kernel in Rattle and Blood as an experiment
