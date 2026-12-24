# Dripleaf Finder

An AUTISM Client addon for Minecraft 26.2 that finds spliced small dripleaf, which is an upper half without its lower half. It looks in two ways:

- **In the world**: it boxes the ones in loaded chunks.
- **From the seed**: it generates the lush caves around a point with the real server code and lists where spliced ones will be, before you go there.

The seed search works for worlds from 1.18 to 26.2. Normal 1.17 worlds have no lush caves. For every version it downloads the matching Minecraft server jar from Mojang and checks its hash.

## Use

Put `dripleaf-finder-1.3.2+mc26.2.jar` from `dist/` into your mods folder, next to AUTISM Client and Fabric API. The settings are in the client's menu, or use the command:

- `dripleaf on` / `off`: the finder in loaded chunks
- `dripleaf seed <seed>`: set the world seed. SeedcrackerX can set it too, if you have it.
- `dripleaf version <version>`: the version the world was generated with. Auto takes the one the server reports.
- `dripleaf search [radius]`, `dripleaf search stop`: search from the seed
- `dripleaf predictions`: the nearest finds
- `dripleaf lush`: the nearest lush caves

If a server was updated, old chunks still have the caves of the old version. Pick that version for them.

## Build

```bash
./build.sh
```

This builds the addon and one search engine per Minecraft version. The notes about testing are in `smoke/`.
