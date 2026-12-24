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

/** Compares the fast search with the real server: block by block, or by walking up to a find. */
public final class Checker implements ModInitializer {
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
                    else verify((MinecraftServer) FabricLoader.getInstance().getGameInstance(), Integer.parseInt(p.getProperty("radius")), out);
                }
            } catch (Throwable e) { e.printStackTrace(); }
            Runtime.getRuntime().halt(0);
        }, "Dripleaf check");
        t.setDaemon(true);
        t.start();
    }

    /** The real chunk system with something like a player: a loaded square that moves past every find from one side, two chunks a second or faster. */
    static void walk(MinecraftServer server, Path file, PrintWriter out) throws Exception {
        ServerLevel level = server.overworld();
        int view = Integer.getInteger("view", 8);
        for (String line : Files.readAllLines(file)) {
            String[] f = line.split("\t");
            BlockPos at = new BlockPos(Integer.parseInt(f[0]), Integer.parseInt(f[1]), Integer.parseInt(f[2]));
            var w = FastSearch.Way.valueOf(f[3]);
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
        var templates = FastGen.templates(level);
        var starts = new java.util.concurrent.ConcurrentHashMap<Long, Map<net.minecraft.world.level.levelgen.structure.Structure, net.minecraft.world.level.levelgen.structure.StructureStart>>();
        var ours = new java.util.concurrent.ConcurrentHashMap<Integer, FastGen>();
        long blocks = 0, wrong = 0, structures = 0;
        int bad = 0;
        for (int i = 0; i < count; i++) {
            int cx = spots.get(i)[0], cz = spots.get(i)[1];
            if (i % 32 == 0) java.util.stream.IntStream.range(i, Math.min(i + 32, count)).mapToObj(n -> n).collect(java.util.stream.Collectors.collectingAndThen(java.util.stream.Collectors.toList(), l -> Boolean.getBoolean("single") ? l.stream() : l.parallelStream())).forEach(n -> {
                FastGen g = new FastGen(level, templates, starts);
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
}
