package dripleaffinder;

import static dripleaffinder.SelfCheck.chunk;
import static dripleaffinder.SelfCheck.expect;
import static dripleaffinder.SelfCheck.set;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

public final class ClientCheck {
    public static void main(String[] args) throws java.io.IOException {
        SelfCheck.main(args);
        lushNeighborhood();

        for (int x = 2; x <= 4; x++) for (int y = 100; y <= 101; y++) for (int z = 2; z <= 4; z++) {
            set(x, y, z, (x + y + z) % 2 == 0 ? Blocks.AZALEA_LEAVES.defaultBlockState() : Blocks.FLOWERING_AZALEA_LEAVES.defaultBlockState());
        }
        set(3, 99, 3, Blocks.OAK_LOG.defaultBlockState());
        set(10, 120, 10, Blocks.AZALEA_LEAVES.defaultBlockState());
        set(11, 121, 11, Blocks.FLOWERING_AZALEA_LEAVES.defaultBlockState());
        set(10, 119, 10, Blocks.OAK_LOG.defaultBlockState());
        set(13, 130, 13, Blocks.AZALEA_LEAVES.defaultBlockState());
        set(13, 131, 13, Blocks.AZALEA_LEAVES.defaultBlockState());
        expect("azalea canopies", new HashSet<>(Azalea.canopies(chunk, chunk)),
            Set.of(new AABB(50, 100, -30, 53, 102, -27), new AABB(58, 120, -22, 60, 122, -20)));

        java.util.List<Prediction> predictions = java.util.stream.Stream.of("x\ty\tz\thalf\tother\torder\tsurvived\tdist",
            "1406\t-48\t-148\ttop\tair\tasc\tyes\t1413", "1\t2\t3").map(Prediction::parse).filter(java.util.Objects::nonNull).toList();
        java.util.List<int[]> lushRows = java.util.stream.Stream.of("70936\t-29\t114920\t22313\t1120", "1\t2\t3\tmany")
            .map(line -> Data.ints(line, 4)).filter(java.util.Objects::nonNull).toList();
        expect("data rows", java.util.List.of(predictions.size(), predictions.isEmpty() ? "none" : predictions.get(0).half(),
            lushRows.size(), lushRows.isEmpty() ? "none" : lushRows.get(0)[3]), java.util.List.of(1, "top", 1, 22313));

        java.util.List<String> vertices = new java.util.ArrayList<>();
        Boxes.edges(new AABB(0, 0, 0, 1, 2, 3), (x, y, z, n) -> vertices.add(x + " " + y + " " + z + " / " + n.x + " " + n.y + " " + n.z));
        int[] flat = {0};
        Boxes.edges(new AABB(0, 5, 0, 1, 5, 1), (x, y, z, n) -> flat[0]++);
        expect("box edges", java.util.List.of(vertices.size(), vertices.get(0), vertices.get(1), vertices.get(9), vertices.get(23), flat[0]),
            java.util.List.of(24, "0.0 0.0 0.0 / 1.0 0.0 0.0", "1.0 0.0 0.0 / 1.0 0.0 0.0", "0.0 2.0 0.0 / 0.0 1.0 0.0",
                "1.0 2.0 3.0 / 0.0 0.0 1.0", 16));

        Memory memory = new Memory();
        BlockPos p = new BlockPos(1, 2, 3);
        memory.enter("a");
        boolean first = memory.announced.add(p);
        memory.enter("a");
        boolean again = memory.announced.add(p);
        memory.enter("b");
        boolean other = memory.announced.add(p);
        expect("memory", java.util.List.of(first, again, other, memory.key()), java.util.List.of(true, false, true, "b"));
        memory.lushPinged.add(p);
        memory.settled.add(p);
        memory.predictionsAnnounced = true;
        memory.predictionsChanged();
        expect("prediction memory", java.util.List.of(memory.key(), memory.announced.contains(p), memory.lushPinged.isEmpty(),
                memory.settled.isEmpty(), memory.predictionsAnnounced), java.util.List.of("b", true, true, true, false));

        expect("data keys", java.util.List.of(DataKey.of("Play.Example.org:25565", null),
                DataKey.of(null, "New World (2)"), DataKey.of(null, null), DataKey.of(null, ".."),
                DataKey.of("play.example.org:25601", null), DataKey.of("play.example.org", null)),
            java.util.List.of("play.example.org", "local-new_world__2_-df9b4745bd0c6fab2c3d386b91d20112", "local", "local", "play.example.org_25601", "play.example.org"));
        java.util.List<String> worlds = java.util.List.of("世界", "种子", "New World", "New_World", "New World", "new world", "é", "e\u0301",
            "/saves/one/world", "/saves/two/world", "a".repeat(254) + "b", "a".repeat(254) + "c");
        java.util.List<String> worldKeys = worlds.stream().map(world -> DataKey.of(null, world)).toList();
        expect("singleplayer identities", java.util.List.of(new HashSet<>(worldKeys).size(), worldKeys.get(2).equals(worldKeys.get(4)),
                worldKeys.stream().allMatch(key -> key.matches("local-[a-z0-9._-]+-[a-f0-9]{32}")),
                DataKey.of(null, "a".repeat(300)).length() < 255), java.util.List.of(11, true, true, true));

        expect("splice guidance", java.util.List.of(
            Guidance.text(3705, 62, "air", "231,3", "232,3"),
            Guidance.text(3705, 62, "cave_air", "230,2", "231,3"),
            Guidance.text(3705, 62, "smooth_basalt", "231,3", "231,3"),
            Guidance.text(3705, 62, "smooth_basalt", "-", "-"),
            Guidance.text(3705, 62, "air", "231,3", "-"),
            Guidance.text(3705, 62, "air", "231,3", "x,3"),
            Guidance.direction(0, -1) + " " + Guidance.direction(1, 1)),
            java.util.List.of(
                "cut by a geode; real only if its own chunk generated before the chunk to its east (in unexplored land: walk in from the west)",
                "cut by a mineshaft or trial chamber corridor; real only if the chunk to its north-west generated before its own chunk"
                    + " (in unexplored land: walk in from the north-west)",
                "cut by a geode; real in any chunk order",
                "cut by a geode; the chunk order it needs is unknown",
                "cut by a geode; the chunk order it needs is unknown",
                "cut by a geode; the chunk order it needs is unknown",
                "north south-east"));
        expect("server versions", java.util.Arrays.asList(Versions.fromStatus("Paper 1.21.4", 769), Versions.fromStatus("1.20.1", 763),
            Versions.fromStatus("Velocity 3.3.0-SNAPSHOT (git-abc) 1.7.2-1.21.11", 774), Versions.fromStatus("Waterfall", 767),
            Versions.fromStatus("1.21.3", 768), Versions.fromStatus("26.2", 776), Versions.fromStatus("Spigot 1.99.1", 9999),
            Versions.fromStatus("Paper 1.21.4", 9999), Versions.fromStatus("Velocity 1.7.2-1.21.4", 769),
            Versions.fromStatus("BungeeCord 1.8.x-1.21.x", 774)),
            java.util.Arrays.asList("1.21.4", "1.20.1", null, "1.21.1", "1.21.3", "26.2", null, "1.21.4", null, null));
        expect("server types", java.util.stream.Stream.of("Paper", "Folia", "Paper (Velocity)", "DonutFolia", "vanilla", null)
                .map(ServerType::fromBrand).toList(),
            java.util.List.of("Paper/Spigot", "Folia", "Paper/Spigot", "Folia", "Paper/Spigot", "Paper/Spigot"));
        java.util.List<Prediction> rows = java.util.stream.Stream.of("100\t40\t200\ttop\tair\tboth\tyes\t300\t6,12\t6,12",
            "116\t40\t200\ttop\tair\tasc\tyes\t300\t7,12\t8,12", "132\t40\t200\ttop\tair\tasc\tyes\t300\t-\t-",
            "148\t40\t200\ttop\tair\tasc\tyes\t300", "164\t40\t200\ttop\tcave_air\tdesc\tyes\t300\t10,12\t10,12")
            .map(Prediction::parse).toList();
        expect("prediction guidance", rows.stream().map(Prediction::text).toList(),
            java.util.List.of("top half, cut by a geode; real in any chunk order",
                "top half, cut by a geode; real only if its own chunk generated before the chunk to its east (in unexplored land: walk in from the west)",
                "top half, cut by a geode; the chunk order it needs is unknown", "top half, asc",
                "top half, cut by a mineshaft or trial chamber corridor; real in any chunk order"));
        expect("direction guidance", java.util.stream.Stream.of("1\t2\t3\ttop\tair\tE,S,SE\tyes\t3\t0,1\t0,0", "1\t2\t3\ttop\tcave_air\tNW\tyes\t3\t0,1\t0,0")
                .map(line -> Prediction.parse(line).text()).toList(),
            java.util.List.of("top half, cut by a geode; there in 3 of 8 directions: in unexplored land, walk in from the east, south or south-east",
                "top half, cut by a mineshaft or trial chamber corridor; there in 1 of 8 directions: in unexplored land, walk in from the north-west"));
        expect("fast search phase", SeedSearch.phase("generated 14 of 283 areas"), "generating 4%");
        expect("host names", java.util.List.of(DataKey.host("Java.HugoSMP.net:25565"), DataKey.host("hugosmp.net."),
                DataKey.host(null), DataKey.host(".."), DataKey.host("[::1]:25565"), DataKey.of("[2001:DB8::1]:25565", null),
                DataKey.of("[2001:db8::2]:25566", null), DataKey.of("2001:db8::3", null), DataKey.of("майн.рф", null),
                DataKey.of("МАЙН.РФ:25570", null), DataKey.host("example.com:abc"), DataKey.of("[fe80::1%1]", null),
                DataKey.of("[fe80::2%1]:25566", null), DataKey.of("[fe80::1%eth0]", null), DataKey.of("[fe80::1%ETH0]", null)),
            java.util.List.of("java.hugosmp.net", "hugosmp.net", "local", "unknown", "[__1]", "[2001_db8__1]", "[2001_db8__2]_25566",
                "[2001_db8__3]", "xn--80ashg.xn--p1ai", "xn--80ashg.xn--p1ai_25570", "unknown", "[fe80__1_scope_31]",
                "[fe80__2_scope_31]_25566", "[fe80__1_scope_65746830]", "[fe80__1_scope_45544830]"));
        expect("status addresses", java.util.List.of(ServerVersion.address("[::1]:25566").getHost(),
                ServerVersion.address("[::1]:25566").getPort(), ServerVersion.address("[2001:db8::1]").getPort(),
                ServerVersion.address("майн.рф:25567").getHost(), ServerVersion.address("майн.рф:25567").getPort()),
            java.util.List.of("::1", 25566, 25565, "xn--80ashg.xn--p1ai", 25567));
        expect("windows device names", java.util.List.of(DataKey.of("CON", null), DataKey.of("aux.example.net:25601", null), DataKey.of("nul.", null),
                DataKey.of("com1", null), DataKey.of("lpt9.example.net", null), DataKey.of("com10.net", null), DataKey.of("console.net", null),
                DataKey.of("example.aux", null), DataKey.of(null, "con")),
            java.util.List.of("_con", "_aux.example.net_25601", "_nul", "_com1", "_lpt9.example.net", "com10.net", "console.net", "example.aux",
                "local-con-1143da2bc54c495c4be31d3868785d39"));
        long gib = 1L << 30;
        expect("search memory", java.util.Arrays.asList(Settings.memoryGb(null, 32 * gib), Settings.memoryGb(null, 15 * gib + gib / 2),
                Settings.memoryGb(null, 8 * gib), Settings.memoryGb(null, 4 * gib), Settings.memoryGb(null, 2 * gib), Settings.memoryGb(12, 8 * gib),
                Settings.memoryGb(0, 8 * gib), Settings.memoryGb(5, 16 * gib), SeedSearch.serversThatFit(Settings.memoryGb(null, 15 * gib) * 1024L,
                    MenuModel.DEFAULT_RADIUS)),
            java.util.Arrays.asList(16, 7, 4, 2, 1, 6, 3, 5, 2));
        expect("brief status", java.util.List.of(
                SeedSearch.brief("Failed: java.lang.IllegalStateException: Not enough chunks loaded", 40),
                SeedSearch.brief("Could not start: java.net.UnknownHostException: piston-meta.mojang.com", 40),
                SeedSearch.brief("Failed: a.b.Outer$Inner", 40), SeedSearch.brief("Failed: out of memory", 40)),
            java.util.List.of("Failed: IllegalStateException: Not enou…", "Could not start: UnknownHostException: …",
                "Failed: Outer$Inner", "Failed: out of memory"));
        java.util.List<String> menuRows = java.util.List.of(FinderMenu.candidates(3, ServerType.PAPER, true),
            FinderMenu.candidates(5, ServerType.FOLIA, true), FinderMenu.candidates(1234, ServerType.FOLIA, false),
            FinderMenu.candidates(123456, ServerType.PAPER, true));
        expect("candidates row", java.util.List.of(menuRows.get(0), menuRows.get(1), menuRows.get(2),
                menuRows.stream().allMatch(row -> row.length() <= SeedSearch.STATUS_LENGTH)),
            java.util.List.of("3 here · Paper/Spigot (auto)", "5 here · Folia (auto)", "1234 here · Folia", true));
        java.util.List<String> asides = java.util.stream.Stream.of("1.5", "15", "种子", "семя", "-42").map(seed -> Seeds.asideName("predictions", seed))
            .toList();
        expect("set-aside names", java.util.List.of(new HashSet<>(asides).size(), asides.get(1).startsWith("predictions-15-"),
                asides.get(2).matches("predictions-[0-9a-f]{8}"), asides.get(4).matches("predictions--42-[0-9a-f]{8}"), Seeds.asideName("predictions", "15"),
                Seeds.asideName("lush", "15")),
            java.util.List.of(5, true, true, true, asides.get(1), "lush" + asides.get(1).substring("predictions".length())));
        setAside(asides.get(1));
        java.util.Map<BlockPos, String[]> found = new java.util.LinkedHashMap<>();
        found.put(new BlockPos(500, 40, 500), new String[] {"air", "asc", "-", "-"});
        java.util.List<String> old = java.util.List.of("10\t40\t10\ttop\tair\tasc\tyes\t1", "300\t40\t300\ttop\tair\tasc\tyes\t1",
            "5000\t40\t5000\ttop\tair\tasc\tyes\t1", "500\t40\t500\ttop\tair\tdesc\tyes\t1");
        java.util.function.BiFunction<int[], Boolean, java.util.List<String>> merged = (spawn, replace) -> SeedSearch.mergePredictions(old, found,
                new BlockPos(0, 64, 0), 1000, spawn, replace).stream().map(line -> line.split("\t")[0] + line.split("\t")[5]).toList();
        expect("merged predictions", java.util.List.of(merged.apply(new int[] {0, 0, 64}, true), merged.apply(null, true), merged.apply(null, false)),
            java.util.List.of(java.util.List.of("10asc", "5000asc", "500asc"), java.util.List.of("5000asc", "500asc"),
                java.util.List.of("10asc", "300asc", "5000asc", "500asc")));
        expect("spawn chunks kept", SeedSearch.mergePredictions(java.util.List.of("70\t40\t-64\ttop\tair\tasc\tyes\t1", "-65\t40\t0\ttop\tair\tasc\tyes\t1",
                "80\t40\t0\ttop\tair\tasc\tyes\t1"), java.util.Map.of(), new BlockPos(0, 64, 0), 1000, new int[] {8, 8, 64}, true)
            .stream().map(line -> line.split("\t")[0]).toList(), java.util.List.of("70"));
        BlockPos at = new BlockPos(-100, 70, 25);
        expect("overworld centre", java.util.List.of(SeedSearch.overworld(at, net.minecraft.world.level.Level.OVERWORLD),
                SeedSearch.overworld(at, net.minecraft.world.level.Level.NETHER), SeedSearch.overworld(at, net.minecraft.world.level.Level.END)),
            java.util.List.of(at, new BlockPos(-800, 70, 200), new BlockPos(0, 70, 0)));
        expect("unchecked candidates", java.util.List.of(SeedSearch.unchecked("10 of 12 still there after ticking (2 never loaded, not checked)"),
                SeedSearch.unchecked("12 of 12 still there after ticking"), SeedSearch.unchecked("finding lush caves")),
            java.util.List.of(2, 0, 0));
        java.util.List<String> statuses = java.util.List.of(
            SeedSearch.progress("2/2 " + SeedSearch.phase("decorated 4500 of 10000 chunks"), 754, 12),
            SeedSearch.progress("2/2 " + SeedSearch.phase("123 candidates among 4567 small dripleaf blocks; checking them after their chunks tick for 10 s"),
                754, 12),
            SeedSearch.progress(SeedSearch.phase("123 candidates among 4567 small dripleaf blocks; checking them after their chunks tick for 10 s"), 754, 12),
            SeedSearch.progress("1/2 downloading 1.21.11", 5, 0),
            SeedSearch.progress("2/2 " + SeedSearch.phase("1234 candidates among 4567 small dripleaf blocks; checking them"), 7380, 123));
        expect("search status", java.util.List.of(statuses.subList(0, 4), statuses.stream().allMatch(s -> s.length() <= SeedSearch.STATUS_LENGTH)),
            java.util.List.of(java.util.List.of("2/2 decorating 45%, 12:34, 12 found", "2/2 checking 123 halves, 12:34, 12 found",
                "checking 123 halves, 12:34, 12 found", "1/2 downloading 1.21.11, 0:05"), true));
        commandLine();
        searchCache();
        generationFolders();

        System.out.println("CLIENT CHECK PASSED: 2 azalea trees, trunkless leaves dropped; data rows, box edges, memory, data keys, host names,"
            + " server versions, server types, prediction guidance, splice guidance, search memory, brief status, candidates row, set-aside names, set aside,"
            + " merged predictions, spawn chunks kept, overworld centre, unchecked candidates, search status, search command line, search cache, generation folders, lush neighborhood");
    }

    static void setAside(String name) throws java.io.IOException {
        java.nio.file.Path folder = java.nio.file.Files.createTempDirectory("dripleaf-aside");
        java.nio.file.Files.writeString(folder.resolve("predictions.tsv"), "new predictions");
        java.nio.file.Files.writeString(folder.resolve("lush.tsv"), "new lush");
        java.nio.file.Files.writeString(folder.resolve(name + ".tsv"), "old predictions");
        java.util.List<String> moved = Seeds.setAside(folder, "15").stream().map(path -> path.getFileName().toString()).toList();
        java.util.List<String> left = new java.util.ArrayList<>();
        try (java.util.stream.Stream<java.nio.file.Path> all = java.nio.file.Files.list(folder)) {
            for (java.nio.file.Path p : all.sorted().toList()) {
                left.add(p.getFileName() + "=" + java.nio.file.Files.readString(p));
                java.nio.file.Files.delete(p);
            }
        }
        java.nio.file.Files.delete(folder);
        String lush = "lush" + name.substring("predictions".length());
        expect("set aside", java.util.List.of(moved, left), java.util.List.of(java.util.List.of(name + "-2.tsv", lush + "-2.tsv"),
            java.util.List.of(lush + "-2.tsv=new lush", name + "-2.tsv=new predictions", name + ".tsv=old predictions")));
    }

    static void lushNeighborhood() {
        var owner = new net.minecraft.core.HolderOwner<net.minecraft.world.level.biome.Biome>() {};
        var lush = net.minecraft.core.Holder.Reference.createStandAlone(owner, net.minecraft.world.level.biome.Biomes.LUSH_CAVES);
        var plains = net.minecraft.core.Holder.Reference.createStandAlone(owner, net.minecraft.world.level.biome.Biomes.PLAINS);
        var fuzzy = new net.minecraft.world.level.biome.BiomeManager(
            (x, y, z) -> x == -2 && y == 14 && z == -2 ? lush : plains,
            net.minecraft.world.level.biome.BiomeManager.obfuscateSeed(0));
        var upper = Blocks.SMALL_DRIPLEAF.defaultBlockState().setValue(net.minecraft.world.level.block.DoublePlantBlock.HALF,
            net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER);
        BlockPos target = new BlockPos(0, 64, 0);
        int[][] cases = {{0, 3, 0, 3, 0, 3, 1}, {4, 7, 0, 3, 0, 3, 1}, {-4, -1, 0, 3, 0, 3, 1},
            {0, 3, 0, 3, 4, 7, 1}, {4, 7, 4, 7, -4, -1, 1}, {8, 11, 4, 7, 8, 11, 1},
            {-11, -8, -7, -4, -11, -8, 1}, {1, 1, 1, 1, 1, 1, 1}, {9, 12, 0, 3, 0, 3, 0},
            {0, 3, 5, 8, 0, 3, 0}, {0, 3, 0, 3, -12, -9, 0}};
        for (int i = 0; i <= cases.length; i++) {
            int[] c = i < cases.length ? cases[i] : null;
            var level = (net.minecraft.world.level.LevelReader) java.lang.reflect.Proxy.newProxyInstance(
                net.minecraft.world.level.LevelReader.class.getClassLoader(), new Class<?>[] {net.minecraft.world.level.LevelReader.class},
                (proxy, method, args) -> {
                    return switch (method.getName()) {
                        case "getBiome" -> {
                            BlockPos at = ((BlockPos) args[0]).subtract(target);
                            if (Math.abs(at.getX()) > 8 || Math.abs(at.getY()) > 4 || Math.abs(at.getZ()) > 8)
                                throw new AssertionError("biome sampled outside the lush neighborhood");
                            if (c == null) yield fuzzy.getBiome((BlockPos) args[0]);
                            yield at.getX() >= c[0] && at.getX() <= c[1] && at.getY() >= c[2] && at.getY() <= c[3]
                                && at.getZ() >= c[4] && at.getZ() <= c[5] ? lush : plains;
                        }
                        case "getBlockState" -> {
                            BlockPos at = (BlockPos) args[0];
                            yield at.equals(target) ? upper : at.equals(target.below()) ? Blocks.SMOOTH_BASALT.defaultBlockState()
                                : at.equals(target.above(2)) ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState();
                        }
                        case "getMaxY" -> 320;
                        default -> throw new UnsupportedOperationException(method.toString());
                    };
                });
            boolean expected = c == null || c[6] != 0;
            expect("lush neighborhood " + java.util.Arrays.toString(c), java.util.List.of(
                    Splice.spliced(level, target, upper, false, pos -> true), Splice.lushNear(level, target),
                    Splice.settle(level, target, Splice.SETTLE_TICKS, false, pos -> Splice.lushNear(level, pos))),
                java.util.List.of(true, expected, expected));
        }
    }

    static void commandLine() throws java.io.IOException {
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("dripleaf-check"), user = root.resolve("Mačak");
        java.nio.file.Path game = user.resolve("mc"), dir = game.resolve("dripleaf-finder/search/asc"), cache = game.resolve("dripleaf-finder/cache");
        java.nio.file.Files.createDirectories(dir);
        java.util.List<java.nio.file.Path> jars = java.util.stream.Stream.of(cache.resolve("1.21.3/server.jar"), cache.resolve("searchers/engine.jar"),
            game.resolve("mods/dripleaf.jar"), cache.resolve("1.21.3/intermediary.jar"), user.resolve("knihovny/čtení.jar")).toList();
        for (java.nio.file.Path jar : jars) {
            java.nio.file.Files.createDirectories(jar.getParent());
            java.nio.file.Files.writeString(jar, "jar");
        }
        java.nio.file.Path loader = user.resolve("загрузчик.jar"), classes = user.resolve("クラス");
        java.nio.file.Files.writeString(loader, "loader");
        java.nio.file.Files.createDirectories(classes.resolve("dripleaffinder"));
        java.nio.file.Files.writeString(classes.resolve("dripleaffinder/Sample.class"), "bytecode");
        String localLoader = "jars/" + Searchers.sha1(loader) + ".jar";
        java.util.List<String> command = SearchRun.command(dir, 300, new Searchers.Launch(jars.get(0), jars.subList(1, 3),
            java.util.List.of(loader.toString()), jars.subList(3, 5)));
        String localJar = "jars/" + Searchers.sha1(jars.get(4)) + ".jar";
        boolean copied = java.nio.file.Files.readString(dir.resolve(localJar)).equals("jar");
        java.util.List<java.nio.file.Path> renamed = java.util.List.of(user.resolve("种子.jar"), user.resolve("世界.jar"));
        java.nio.file.Files.writeString(renamed.get(0), "first");
        java.nio.file.Files.writeString(renamed.get(1), "second");
        java.util.List<String> collision = SearchRun.command(dir, 300, new Searchers.Launch(jars.get(0), renamed,
            java.util.List.of(loader.toString(), classes.toString()), java.util.List.of()));
        String[] copies = collision.get(4).substring("-Dfabric.addMods=".length()).split(java.util.regex.Pattern.quote(java.io.File.pathSeparator));
        expect("renamed search jars", java.util.List.of(copies.length, !copies[0].equals(copies[1]),
                java.nio.file.Files.readString(dir.resolve(copies[0])), java.nio.file.Files.readString(dir.resolve(copies[1])),
                java.util.Arrays.stream(copies).allMatch(s -> s.chars().allMatch(c -> c < 128))),
            java.util.List.of(2, true, "first", "second", true));
        String[] classpath = collision.get(7).split(java.util.regex.Pattern.quote(java.io.File.pathSeparator));
        expect("Unicode search classpath", java.util.List.of(classpath.length, java.nio.file.Files.readString(dir.resolve(classpath[0])),
                java.nio.file.Files.readString(dir.resolve(classpath[1]).resolve("dripleaffinder/Sample.class")),
                java.util.Arrays.stream(classpath).allMatch(s -> !java.nio.file.Path.of(s).isAbsolute() && s.chars().allMatch(c -> c < 128))),
            java.util.List.of(2, "loader", "bytecode", true));
        try (java.util.stream.Stream<java.nio.file.Path> all = java.nio.file.Files.walk(root)) {
            for (java.nio.file.Path p : all.sorted(java.util.Comparator.reverseOrder()).toList()) java.nio.file.Files.delete(p);
        }
        expect("search command line", java.util.List.of(command.subList(1, command.size()), copied), java.util.List.of(java.util.List.of(
            "-Xmx1124M", "-XX:+ExitOnOutOfMemoryError", "-Dfabric.gameJarPath=../../cache/1.21.3/server.jar",
            "-Dfabric.addMods=../../cache/searchers/engine.jar:../../../mods/dripleaf.jar", "-Ddripleaffinder.search=search.properties", "-cp",
            localLoader + ":../../cache/1.21.3/intermediary.jar:" + localJar, "net.fabricmc.loader.impl.launch.knot.KnotServer",
            "nogui"), true));
    }

    static void searchCache() throws java.io.IOException {
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("dripleaf-cache-check"), dir = root.resolve("search");
        java.util.List<java.nio.file.Path> jars = java.util.stream.Stream.of("game.jar", "engine.jar", "loader.jar", "intermediary.jar")
            .map(root::resolve).toList();
        try {
            for (java.nio.file.Path jar : jars) java.nio.file.Files.writeString(jar, "old");
            Searchers.Launch launch = new Searchers.Launch(jars.get(0), java.util.List.of(jars.get(1)),
                java.util.List.of(jars.get(2).toString()), java.util.List.of(jars.get(3)));
            String stamp = SearchRun.jars(launch);
            SearchRun.clear(dir, stamp);
            java.nio.file.Path cached = dir.resolve(".fabric/remapped.jar"), stale = dir.resolve("world/chunk");
            java.nio.file.Files.writeString(cached, "cached");
            java.nio.file.Files.createDirectories(stale.getParent());
            java.nio.file.Files.writeString(stale, "stale");
            SearchRun.clear(dir, stamp);
            expect("unchanged search cache", java.util.List.of(java.nio.file.Files.readString(cached), java.nio.file.Files.exists(stale)),
                java.util.List.of("cached", false));
            for (java.nio.file.Path jar : jars) {
                java.nio.file.Files.writeString(cached, "cached");
                java.nio.file.attribute.FileTime modified = java.nio.file.Files.getLastModifiedTime(jar);
                java.nio.file.Files.writeString(jar, "new");
                java.nio.file.Files.setLastModifiedTime(jar, modified);
                String changed = SearchRun.jars(launch);
                SearchRun.clear(dir, changed);
                expect("changed search jar " + jar.getFileName(), java.util.List.of(changed.equals(stamp), java.nio.file.Files.exists(cached)),
                    java.util.List.of(false, false));
                stamp = changed;
            }
            java.nio.file.Path classes = root.resolve("classes"), file = classes.resolve("Example.class");
            java.nio.file.Files.createDirectories(classes);
            java.nio.file.Files.writeString(file, "old");
            Searchers.Launch directories = new Searchers.Launch(jars.get(0), java.util.List.of(jars.get(1)),
                java.util.List.of(classes.toString()), java.util.List.of(jars.get(3)));
            String before = SearchRun.jars(directories);
            SearchRun.clear(dir, before);
            java.nio.file.Files.writeString(cached, "cached");
            String unchangedDirectory = SearchRun.jars(directories);
            SearchRun.clear(dir, unchangedDirectory);
            expect("directory search cache", java.util.List.of(before.equals(unchangedDirectory), java.nio.file.Files.exists(cached)),
                java.util.List.of(false, false));
            java.nio.file.attribute.FileTime modified = java.nio.file.Files.getLastModifiedTime(file);
            java.nio.file.Files.writeString(file, "new");
            java.nio.file.Files.setLastModifiedTime(file, modified);
            expect("changed classpath directory", before.equals(SearchRun.jars(directories)), false);
        } finally {
            try (java.util.stream.Stream<java.nio.file.Path> all = java.nio.file.Files.walk(root)) {
                for (java.nio.file.Path path : all.sorted(java.util.Comparator.reverseOrder()).toList()) java.nio.file.Files.delete(path);
            }
        }
    }

    static void generationFolders() throws java.io.IOException {
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("dripleaf-generations"), server = root.resolve("server");
        String seed = "private seed/with unicode 种子";
        java.nio.file.Path current = Seeds.resultsFolder(server, seed, "26.2");
        java.nio.file.Path older = Seeds.resultsFolder(server, seed, "1.18");
        java.nio.file.Path otherSeed = Seeds.resultsFolder(server, "another seed", "26.2");
        java.nio.file.Path otherServer = Seeds.resultsFolder(root.resolve("other-server"), seed, "26.2");
        java.util.List<java.nio.file.Path> folders = java.util.List.of(current, older, otherSeed, otherServer);
        try {
            expect("generation folder identities", java.util.List.of(new HashSet<>(folders).size(), current.equals(Seeds.resultsFolder(server, seed, "26.2")),
                    current.startsWith(server.resolve("generations")), current.getParent().getFileName().toString().matches("[a-f0-9]{32}"),
                    current.getFileName().toString(), current.toString().contains(seed)),
                java.util.List.of(4, true, true, true, "26.2", false));
            expect("generation folder validation", java.util.Arrays.asList(Seeds.resultsFolder(server, null, "26.2"),
                    Seeds.resultsFolder(server, " ", "26.2"), Seeds.resultsFolder(server, seed, null),
                    Seeds.resultsFolder(server, seed, "../26.2"), Seeds.resultsFolder(server, seed, "1.16.5"),
                    Seeds.resultsFolder(null, seed, "26.2")), java.util.Collections.nCopies(6, null));
            for (int i = 0; i < folders.size(); i++) {
                java.nio.file.Files.createDirectories(folders.get(i));
                java.nio.file.Files.writeString(folders.get(i).resolve("predictions.tsv"), "predictions " + i);
                java.nio.file.Files.writeString(folders.get(i).resolve("lush.tsv"), "lush " + i);
            }
            java.nio.file.Files.writeString(server.resolve("predictions.tsv"), "legacy predictions");
            java.nio.file.Files.writeString(server.resolve("lush.tsv"), "legacy lush");
            expect("legacy generation isolation", Seeds.setAside(server, seed).size(), 2);
            for (int i = 0; i < folders.size(); i++) {
                expect("stored generation " + i, java.util.List.of(java.nio.file.Files.readString(folders.get(i).resolve("predictions.tsv")),
                        java.nio.file.Files.readString(folders.get(i).resolve("lush.tsv"))), java.util.List.of("predictions " + i, "lush " + i));
            }
        } finally {
            try (java.util.stream.Stream<java.nio.file.Path> all = java.nio.file.Files.walk(root)) {
                for (java.nio.file.Path path : all.sorted(java.util.Comparator.reverseOrder()).toList()) java.nio.file.Files.delete(path);
            }
        }
    }
}
