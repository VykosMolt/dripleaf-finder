package dripleaffinder;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;

/**
 * The native scan calculates which chunks can overwrite the lower half of a small dripleaf. Only those and what is around
 * them get generated, in the order of every direction a player can come from.
 */
final class FastSearch {
    static final boolean AVAILABLE = true;
    /** How far the surroundings of a planting chunk count, and the size of an area as a power of two, both in chunks. */
    static final int RINGS = 2, AREA = 4;

    /** Where a player comes from: chunks on that side are generated first. */
    enum Way {
        W(1, 0), E(-1, 0), N(0, 1), S(0, -1), NW(1, 1), NE(-1, 1), SW(1, -1), SE(-1, -1);

        final int dx, dz;

        Way(int dx, int dz) {
            this.dx = dx;
            this.dz = dz;
        }

        /** Row by row, and in a row the closest to the line through the middle first. */
        Comparator<Long> order(long middle) {
            return Comparator.<Long>comparingInt(k -> Searcher.x(k) * dx + Searcher.z(k) * dz)
                .thenComparingInt(k -> Math.abs((Searcher.x(k) - Searcher.x(middle)) * dz - (Searcher.z(k) - Searcher.z(middle)) * dx))
                .thenComparing(Searcher.ORDER);
        }
    }

    /** Which chunk planted it can change with the direction. This is the first one seen. */
    record Hit(String below, long plantedBy, long cutBy, Set<Way> ways) {
    }

    static int run(ServerLevel level, Path nativeScan, int x, int z, int radius, int threads, Searcher.Out out) throws Exception {
        Path worldgen = Path.of("worldgen").toAbsolutePath();
        writeWorldgen(level, worldgen);
        String where = level.getSeed() + "\t" + geodeIndex(level) + "\t" + x + "\t" + z + "\t" + radius + "\t" + threads;
        out.line("status", "finding lush caves");
        for (String line : scan(nativeScan, "lush", worldgen, where)) out.line("lush", line);
        out.line("status", "scanning the seed");
        Map<Long, List<BlockPos>> cuts = new HashMap<>();
        for (String line : scan(nativeScan, "scan", worldgen, where)) {
            String[] f = line.split("\t");
            List<BlockPos> cells = new ArrayList<>();
            for (String cell : f[2].split(" ")) {
                String[] v = cell.split(",");
                cells.add(new BlockPos(Integer.parseInt(v[0]), Integer.parseInt(v[1]), Integer.parseInt(v[2])));
            }
            cuts.put(Searcher.key(Integer.parseInt(f[0]), Integer.parseInt(f[1])), cells);
        }

        Map<Long, List<Long>> grouped = cuts.keySet().stream()
            .collect(Collectors.groupingBy(k -> Searcher.key(Searcher.x(k) >> AREA, Searcher.z(k) >> AREA)));
        List<List<Long>> areas = new ArrayList<>(grouped.values());
        int cx = x >> 4, cz = z >> 4;
        areas.sort(Comparator.comparingDouble(a -> a.stream().mapToDouble(k -> Math.hypot(Searcher.x(k) - cx, Searcher.z(k) - cz)).min().orElse(0)));
        level.getChunkSource().getGeneratorState().ensureStructuresGenerated();
        var templates = FastGen.templates(level);
        Map<Long, Map<Structure, StructureStart>> starts = new ConcurrentHashMap<>();
        int found = 0;
        out.line("status", "generated 0 of " + areas.size() + " areas");
        // Never closed: the server ends with the search, and after an error nobody wants to wait for the rest.
        var done = new ExecutorCompletionService<Map<BlockPos, Hit>>(Executors.newFixedThreadPool(threads));
        for (List<Long> area : areas) done.submit(() -> search(new FastGen(level, templates, starts), area, cuts));
        for (int i = 1; i <= areas.size(); i++) {
            for (var e : done.take().get().entrySet()) {
                BlockPos top = e.getKey();
                Hit h = e.getValue();
                out.line("hit", top.getX() + "\t" + top.getY() + "\t" + top.getZ() + "\t" + h.below + "\t" + Searcher.chunk(h.plantedBy)
                    + "\t" + Searcher.chunk(h.cutBy) + "\t" + h.ways.stream().map(Way::name).collect(Collectors.joining(",")));
                found++;
            }
            out.line("status", "generated " + i + " of " + areas.size() + " areas");
        }
        return found;
    }

    /**
     * Most chunks never get a dripleaf where it could be cut, so a cheap pass looks for those that do: only the chunks
     * that can plant there, without what surrounds them. Every side once, so each of them comes before the cutting
     * chunk at least once. What is left is checked from all directions, with everything around it.
     */
    static Map<BlockPos, Hit> search(FastGen terrain, List<Long> cutters, Map<Long, List<BlockPos>> cuts) {
        Set<Long> met = new TreeSet<>();
        for (Way way : List.of(Way.W, Way.E, Way.N, Way.S)) met.addAll(walk(terrain, cutters, cuts, way, 0, null));
        Map<BlockPos, Hit> hits = new HashMap<>();
        if (!met.isEmpty()) for (Way way : Way.values()) walk(terrain, List.copyOf(met), cuts, way, RINGS, hits);
        return hits;
    }

    /** The chunks a dripleaf in one of these cells can come from. Its patch reaches 8 blocks to each side. */
    static Set<Long> planters(long cutter, List<BlockPos> cells) {
        Set<Long> chunks = new HashSet<>();
        for (BlockPos p : cells) {
            for (int dx = -8; dx <= 8; dx += 8) for (int dz = -8; dz <= 8; dz += 8) chunks.add(Searcher.key((p.getX() + dx) >> 4, (p.getZ() + dz) >> 4));
        }
        chunks.remove(cutter);
        return chunks;
    }

    /**
     * Decorates in the order of this direction and returns the chunks that had a small dripleaf to cut. Without hits it
     * stops there and does not cut.
     */
    static Set<Long> walk(FastGen terrain, List<Long> cutters, Map<Long, List<BlockPos>> cuts, Way way, int rings, Map<BlockPos, Hit> hits) {
        Comparator<Long> order = way.order(cutters.get(0));
        Set<Long> plants = new HashSet<>(), here = new HashSet<>(cutters), met = new HashSet<>();
        for (long b : cutters) {
            for (long k : Searcher.dilate(planters(b, cuts.get(b)), rings)) if (order.compare(k, b) < 0) plants.add(k);
        }
        Set<Long> chunks = new TreeSet<>(order);
        chunks.addAll(plants);
        if (hits != null) chunks.addAll(cutters);
        for (long k : chunks) terrain.prepare(Searcher.x(k), Searcher.z(k));
        chunks.addAll(cutters);
        FastGen gen = new FastGen(terrain);
        Map<BlockPos, Long> planted = new HashMap<>();
        for (long k : chunks) {
            List<BlockPos> cut = here.contains(k) ? cuts.get(k).stream().filter(p -> planted.containsKey(p) && stands(gen, p)).toList() : List.of();
            if (!cut.isEmpty()) met.add(k);
            if (!plants.contains(k) && (hits == null || cut.isEmpty())) continue;
            gen.decorate(Searcher.x(k), Searcher.z(k));
            if (hits != null) for (BlockPos p : cut) {
                if (stands(gen, p)) continue;
                var chunk = gen.terrain(p.getX() >> 4, p.getZ() >> 4);
                if (Splice.spliced(chunk, p.above(), chunk.getBlockState(p.above()), false, q -> true))
                    hits.computeIfAbsent(p.above(), top -> new Hit(WorldCompat.blockPath(chunk.getBlockState(p).getBlock()), planted.get(p), k,
                        EnumSet.noneOf(Way.class))).ways.add(way);
            }
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                long b = Searcher.key(Searcher.x(k) + dx, Searcher.z(k) + dz);
                if (!here.contains(b) || order.compare(b, k) <= 0) continue;
                for (BlockPos p : cuts.get(b)) {
                    if (gen.known(p.getX() >> 4, p.getZ() >> 4) && stands(gen, p)) planted.putIfAbsent(p, k);
                    else planted.remove(p);
                }
            }
        }
        return met;
    }

    private static boolean stands(FastGen gen, BlockPos p) {
        BlockState state = gen.terrain(p.getX() >> 4, p.getZ() >> 4).getBlockState(p);
        return Splice.isLeaf(state) && !Splice.isUpper(state);
    }

    /** Data packs included, the way this server loaded them. */
    static void writeWorldgen(ServerLevel level, Path dir) throws IOException {
        for (var e : level.getServer().getResourceManager().listResources("worldgen", id -> id.getPath().endsWith(".json")).entrySet()) {
            if (!e.getKey().getNamespace().equals("minecraft")) continue;
            Path file = dir.resolve(e.getKey().getPath().substring("worldgen/".length()));
            Files.createDirectories(file.getParent());
            try (InputStream in = e.getValue().open()) {
                Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    /** The position of the geode in its generation step, which goes into its random numbers. */
    static int geodeIndex(ServerLevel level) {
        var placed = level.registryAccess().lookupOrThrow(Registries.PLACED_FEATURE);
        var steps = net.minecraft.world.level.biome.FeatureSorter.buildFeaturesPerStep(
            List.copyOf(level.getChunkSource().getGenerator().getBiomeSource().possibleBiomes()),
            biome -> level.getChunkSource().getGenerator().getBiomeGenerationSettings(biome).features(), true);
        var step = steps.get(GenerationStep.Decoration.LOCAL_MODIFICATIONS.ordinal());
        for (var feature : step.features()) {
            var id = placed.getKey(feature);
            if (id != null && id.getPath().equals("amethyst_geode")) return step.indexMapping().applyAsInt(feature);
        }
        throw new IllegalStateException("this world has no geodes");
    }

    private static List<String> scan(Path binary, String what, Path worldgen, String where) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of(binary.toString(), what, worldgen.toString()));
        command.addAll(List.of(where.split("\t")));
        Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        String text = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (process.waitFor() != 0) throw new IOException("the native scan failed, see server.log");
        return text.lines().toList();
    }

    private FastSearch() {
    }
}
