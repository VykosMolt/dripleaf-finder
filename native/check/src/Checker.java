package dripleaffinder;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Asks the real server about the chunks the native scan left over. A plant only gets cut when its chunk is decorated
 * before the chunk that cuts it, so one run covers all pairs in ascending order and another one the rest.
 */
public final class Checker implements ModInitializer {
    static final Comparator<Long> ORDER = Comparator.<Long>comparingInt(Checker::x).thenComparingInt(Checker::z);
    static final int TILE = Integer.getInteger("tile", 3), RINGS = Integer.getInteger("rings", 3);

    @Override
    public void onInitialize() {
        String spec = System.getProperty("dripleaffinder.search");
        if (spec == null) return;
        Thread t = new Thread(() -> {
            try {
                while (!(FabricLoader.getInstance().getGameInstance() instanceof MinecraftServer s && s.isReady())) Thread.sleep(100);
                Properties p = new Properties();
                try (Reader in = Files.newBufferedReader(Path.of(spec))) { p.load(in); }
                try (PrintWriter out = new PrintWriter(p.getProperty("out"))) {
                    if (p.containsKey("walk")) walk((MinecraftServer) FabricLoader.getInstance().getGameInstance(), Path.of(p.getProperty("walk")), out);
                    else if (p.containsKey("cuts")) run((MinecraftServer) FabricLoader.getInstance().getGameInstance(), Path.of(p.getProperty("cuts")), out);
                    else verify((MinecraftServer) FabricLoader.getInstance().getGameInstance(), Integer.parseInt(p.getProperty("radius")), out);
                }
            } catch (Throwable e) { e.printStackTrace(); }
            Runtime.getRuntime().halt(0);
        }, "Dripleaf check");
        t.setDaemon(true);
        t.start();
    }

    record Hit(BlockPos top, String below, long cutter) {}

    static void run(MinecraftServer server, Path file, PrintWriter out) throws Exception {
        long start = System.nanoTime();
        ServerLevel level = server.overworld();
        level.getChunkSource().getGeneratorState().ensureStructuresGenerated();
        Map<Long, List<BlockPos>> cuts = new HashMap<>();
        for (String line : Files.readAllLines(file)) {
            String[] f = line.split("\t");
            List<BlockPos> cells = new ArrayList<>();
            for (String c : f[2].split(" ")) {
                String[] v = c.split(",");
                cells.add(new BlockPos(Integer.parseInt(v[0]), Integer.parseInt(v[1]), Integer.parseInt(v[2])));
            }
            cuts.put(key(Integer.parseInt(f[0]), Integer.parseInt(f[1])), cells);
        }
        // One pool for everything: a thread's templates take a while to load.
        var templates = ThreadLocal.withInitial(() -> FastGen.templates(level));
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(Integer.getInteger("threads", Runtime.getRuntime().availableProcessors()))) {
            Map<Long, List<Long>> tiles = new TreeMap<>(ORDER);
            for (long b : cuts.keySet()) tiles.computeIfAbsent(key(x(b) >> TILE, z(b) >> TILE), k -> new ArrayList<>()).add(b);
            List<java.util.concurrent.Future<Map<Hit, Set<Way>>>> jobs = new ArrayList<>();
            var made = new java.util.concurrent.atomic.LongAdder[] {new java.util.concurrent.atomic.LongAdder(), new java.util.concurrent.atomic.LongAdder()};
            for (List<Long> tile : tiles.values()) jobs.add(pool.submit(() -> search(new FastGen(level, templates.get()), tile, cuts, made)));
            Map<Hit, Set<Way>> hits = new HashMap<>();
            for (int i = 0; i < jobs.size(); i++) {
                hits.putAll(jobs.get(i).get());
                if (i % 16 == 15 || i == jobs.size() - 1) { out.println("status\t" + (i + 1) + " of " + jobs.size() + " areas, " + hits.size() + " found"); out.flush(); }
            }
            hits.entrySet().stream().sorted(Comparator.comparingInt(e -> -e.getValue().size())).forEach(e -> {
                Hit h = e.getKey();
                out.println("hit\t" + h.top.getX() + "\t" + h.top.getY() + "\t" + h.top.getZ() + "\t" + h.below + "\t" + x(h.cutter) + "," + z(h.cutter)
                    + "\t" + e.getValue().size() + "/8\t" + e.getValue());
            });
            out.println("done\t" + hits.size() + "\t" + made[1] + " terrain chunks, " + made[0] + " decorated, " + (System.nanoTime() - start) / 1_000_000 + " ms");
            out.flush();
        }
    }

    /** Terrain once, then decorated once for every way to get there. */
    static Map<Hit, Set<Way>> search(FastGen terrain, List<Long> cutters, Map<Long, List<BlockPos>> cuts, java.util.concurrent.atomic.LongAdder[] made) {
        Map<Hit, Set<Way>> hits = new HashMap<>();
        long middle = cutters.get(0);
        for (Way w : Way.values()) {
            Comparator<Long> order = w.order(middle);
            // Only what comes before a cutting chunk and is close enough to matter.
            Set<Long> all = new TreeSet<>(order);
            for (long b : cutters) for (int dx = -RINGS; dx <= RINGS; dx++) for (int dz = -RINGS; dz <= RINGS; dz++) {
                long k = key(x(b) + dx, z(b) + dz);
                if (order.compare(k, b) <= 0) all.add(k);
            }
            for (long k : all) terrain.prepare(x(k), z(k));
            FastGen gen = new FastGen(terrain);
            Set<Long> here = new HashSet<>(cutters);
            for (long k : all) {
                if (here.contains(k)) for (Hit h : cut(gen, k, cuts.get(k))) hits.computeIfAbsent(h, x -> EnumSet.noneOf(Way.class)).add(w);
                else gen.decorate(x(k), z(k));
            }
            made[0].add(gen.features);
        }
        made[1].add(terrain.terrain);
        return hits;
    }

    /** Where a player comes from: chunks on that side are generated first. */
    enum Way {
        W(1, 0), E(-1, 0), N(0, 1), S(0, -1), NW(1, 1), NE(-1, 1), SW(1, -1), SE(-1, -1);
        final int dx, dz;
        Way(int dx, int dz) { this.dx = dx; this.dz = dz; }

        /** Row by row, and in a row the closest to the line through the middle first. */
        Comparator<Long> order(long middle) {
            return Comparator.<Long>comparingInt(k -> x(k) * dx + z(k) * dz)
                .thenComparingInt(k -> Math.abs((x(k) - x(middle)) * dz - (z(k) - z(middle)) * dx)).thenComparing(ORDER);
        }
    }

    /** The real chunk system with something like a player: a loaded square that moves past every find from one side, two chunks a second or faster. */
    static void walk(MinecraftServer server, Path file, PrintWriter out) throws Exception {
        ServerLevel level = server.overworld();
        int view = Integer.getInteger("view", 8);
        for (String line : Files.readAllLines(file)) {
            String[] f = line.split("\t");
            BlockPos at = new BlockPos(Integer.parseInt(f[0]), Integer.parseInt(f[1]), Integer.parseInt(f[2]));
            Way w = Way.valueOf(f[3]);
            int cx = at.getX() >> 4, cz = at.getZ() >> 4;
            net.minecraft.world.level.ChunkPos last = null;
            for (int step = -view - 6; step <= 0; step++) {
                var pos = new net.minecraft.world.level.ChunkPos(cx + w.dx * step, cz + w.dz * step);
                var before = last;
                var loaded = server.submit(() -> {
                    var future = level.getChunkSource().addTicketAndLoadWithRadius(net.minecraft.server.level.TicketType.FORCED, pos, view);
                    if (before != null) level.getChunkSource().removeTicketWithRadius(net.minecraft.server.level.TicketType.FORCED, before, view);
                    return future;
                }).join();
                if (Boolean.getBoolean("wait")) loaded.join(); else { Thread.sleep(500); if (step == 0) loaded.join(); }
                last = pos;
            }
            var end = last;
            out.println("walk\t" + line + "\t" + server.submit(() -> {
                List<String> found = new ArrayList<>();
                for (BlockPos p : BlockPos.betweenClosed(at.offset(-12, -12, -12), at.offset(12, 12, 12))) {
                    BlockState st = level.getBlockState(p);
                    if (Splice.isLeaf(st) && Splice.isUpper(st) && !Splice.isLeaf(level.getBlockState(p.below())))
                        found.add(p.getX() + " " + p.getY() + " " + p.getZ() + " on " + WorldCompat.blockPath(level.getBlockState(p.below()).getBlock()));
                }
                level.getChunkSource().removeTicketWithRadius(net.minecraft.server.level.TicketType.FORCED, end, view);
                return found.toString();
            }).join());
            out.flush();
        }
        out.println("done");
        out.flush();
    }

    /** Decorates scattered chunks with the server's own chunk system and with ours, and compares every block of the 3x3 around them. */
    static void verify(MinecraftServer server, int count, PrintWriter out) {
        ServerLevel level = server.overworld();
        Random rnd = new Random(5);
        List<int[]> spots = new ArrayList<>();
        for (int i = 0; i < count; i++) spots.add(new int[] {rnd.nextInt(20000) - 10000, rnd.nextInt(20000) - 10000});
        var templates = ThreadLocal.withInitial(() -> FastGen.templates(level));
        var ours = new java.util.concurrent.ConcurrentHashMap<Integer, FastGen>();
        long blocks = 0, wrong = 0, structures = 0;
        int bad = 0;
        for (int i = 0; i < count; i++) {
            int cx = spots.get(i)[0], cz = spots.get(i)[1];
            if (i % 32 == 0) java.util.stream.IntStream.range(i, Math.min(i + 32, count)).mapToObj(n -> n).collect(java.util.stream.Collectors.collectingAndThen(java.util.stream.Collectors.toList(), l -> Boolean.getBoolean("single") ? l.stream() : l.parallelStream())).forEach(n -> {
                FastGen g = new FastGen(level, templates.get());
                int ax = spots.get(n)[0], az = spots.get(n)[1];
                if (Boolean.getBoolean("copy")) {
                    // Another order runs on the same terrain first and must leave no trace.
                    for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) g.prepare(ax + dx, az + dz);
                    FastGen other = new FastGen(g);
                    for (int dx = 1; dx >= -1; dx--) for (int dz = 1; dz >= -1; dz--) other.decorate(ax + dx, az + dz);
                    g = new FastGen(g);
                }
                g.decorate(ax, az);
                ours.put(n, g);
            });
            FastGen gen = ours.remove(i);
            var kinds = new TreeMap<String, Integer>(); var names = new TreeSet<String>(); int[] low = {999, -999};
            long[] n = server.submit(() -> {
                level.getChunkSource().getChunk(cx, cz, net.minecraft.world.level.chunk.status.ChunkStatus.FEATURES, true);
                long[] c = new long[3];
                var at = new BlockPos.MutableBlockPos();
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                    var real = level.getChunkSource().getChunk(cx + dx, cz + dz, FastGen.TERRAIN, true);
                    var mine = gen.terrain(cx + dx, cz + dz);
                    c[2] += real.getAllReferences().size();
                    real.getAllReferences().forEach((st, refs) -> { if (!refs.isEmpty()) names.add(level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE).getKey(st).getPath()); });
                    var a = new TreeMap<String, Object>(); real.getAllReferences().forEach((st, refs) -> a.put(level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE).getKey(st).getPath(), new TreeSet<>(refs)));
                    var b = new TreeMap<String, Object>(); mine.getAllReferences().forEach((st, refs) -> b.put(level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE).getKey(st).getPath(), new TreeSet<>(refs)));
                    if (!a.equals(b)) names.add("REFS " + a + " vs " + b);
                    for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) for (int y = level.getMinY(); y <= level.getMaxY(); y++) {
                        at.set((cx + dx) * 16 + x, y, (cz + dz) * 16 + z);
                        c[0]++;
                        if (real.getBlockState(at) != mine.getBlockState(at)) {
                            c[1]++;
                            kinds.merge(WorldCompat.blockPath(real.getBlockState(at).getBlock()) + ">" + WorldCompat.blockPath(mine.getBlockState(at).getBlock()) + (dx == 0 && dz == 0 ? "" : "*"), 1, Integer::sum);
                            low[0] = Math.min(low[0], y); low[1] = Math.max(low[1], y);
                        }
                    }
                }
                return c;
            }).join();
            blocks += n[0]; wrong += n[1]; structures += n[2];
            if (n[1] > 0) { bad++; out.println("differs\t" + cx + "," + cz + "\t" + n[1] + "\ty " + low[0] + ".." + low[1] + "\t" + names + "\t" + kinds.entrySet().stream().sorted((p, q) -> q.getValue() - p.getValue()).limit(5).toList()); }
        }
        out.println("verified\t" + count + " spots, " + blocks + " blocks, " + wrong + " wrong in " + bad + " spots, " + structures + " structures around them");
        out.flush();
    }

    /** Decorates a chunk and returns the plants whose lower half it replaced. */
    static List<Hit> cut(FastGen gen, long b, List<BlockPos> cells) {
        List<BlockPos> before = standing(gen, cells);
        gen.decorate(x(b), z(b));
        List<Hit> hits = new ArrayList<>();
        for (BlockPos p : before) {
            var chunk = gen.terrain(p.getX() >> 4, p.getZ() >> 4);
            if (Splice.spliced(chunk, p.above(), chunk.getBlockState(p.above()), false, q -> true))
                hits.add(new Hit(p.above(), WorldCompat.blockPath(chunk.getBlockState(p).getBlock()), b));
        }
        return hits;
    }

    static List<BlockPos> standing(FastGen gen, List<BlockPos> cells) {
        List<BlockPos> found = new ArrayList<>();
        for (BlockPos p : cells) {
            BlockState s = gen.terrain(p.getX() >> 4, p.getZ() >> 4).getBlockState(p);
            if (Splice.isLeaf(s) && !Splice.isUpper(s)) found.add(p);
        }
        return found;
    }

    static long key(int x, int z) { return ((long) x << 32) | (z & 0xffffffffL); }
    static int x(long key) { return (int) (key >> 32); }
    static int z(long key) { return (int) key; }
}
