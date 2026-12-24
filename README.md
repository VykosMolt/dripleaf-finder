# Dripleaf Finder

This branch is for Minecraft 26.2. For 26.3 use the [`26.3`](../../tree/26.3) branch.

Finds spliced small dripleaf, which is an upper half without its lower half. There are two ways to use it:

- **AUTISM Client addon**: boxes the ones in loaded chunks and searches from the seed.
- **Web page**: only the seed search, with a map. Runs on your own computer, no game needed.

The seed search works for worlds from 1.18 to 26.3. Normal 1.17 worlds have no lush caves. For every version it downloads the matching Minecraft server jar from Mojang and checks its hash.

## How sure is a find?

Small dripleaf gets spliced when another chunk puts a geode or a mineshaft into it later. So it depends on which chunk is generated first, not only on the seed. For 26.2 and 26.3 worlds the finder tries all 8 directions you can come from and tells you in how many of them the splice is there, and which ones.

I walked up to 27 finds on real vanilla servers, from every side the finder listed. How often the splice was there:

- 3 of 8: 19 out of 21 times
- 2 of 8: 10 out of 16 times
- 1 of 8: 4 out of 12 times
- from a side it did not list: 0 out of 25 times

So go for the threes and come from the right side. Paper and Folia are not tested yet.

It only works in land nobody has loaded before.

## Speed

Radius 4000 for a 26.2 or 26.3 world takes about 2 minutes on my laptop, with a quarter of its threads and 1.2 GB of memory. The old way took 11 minutes. A bigger radius takes longer, but not more memory.

Older versions still use the slow way, and so does everything that isn't 64-bit Linux.

## Addon

Put `dripleaf-finder-1.4.0+mc26.2.jar` from `dist/` into your mods folder, next to AUTISM Client and Fabric API. The settings are in the client's menu, or use the command:

- `dripleaf on` / `off`: the finder in loaded chunks
- `dripleaf seed <seed>`: set the world seed. SeedcrackerX can set it too, if you have it.
- `dripleaf version <version>`: the version the world was generated with. Auto takes the one the server reports.
- `dripleaf search [radius]`, `dripleaf search stop`: search from the seed
- `dripleaf predictions`: the nearest finds
- `dripleaf lush`: the nearest lush caves

If a server was updated, old chunks still have the caves of the old version. Pick that version for them.

## Web page

Build it first, then:

```bash
dist/web/dripleaf-web
```

Open http://localhost:8378. It needs Java 25 and Linux.

## Build

```bash
./build.sh
```

This needs Java 25 and Rust. It builds the addon, the web page and one search engine per Minecraft version. The notes about testing are in `smoke/`.
