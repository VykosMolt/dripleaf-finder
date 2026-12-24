import java.io.PrintWriter;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.*;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.*;
import net.minecraft.world.level.biome.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/** Writes what the real game code answers, without a world: Probe <seed> <out> */
public class Probe {
    public static void main(String[] a) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        long seed = Long.parseLong(a[0]);
        HolderLookup.Provider reg = VanillaRegistries.createLookup();
        var settings = reg.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD);
        BiomeSource biomes = MultiNoiseBiomeSource.createFromPreset(reg.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST).getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD));
        var generator = new NoiseBasedChunkGenerator(biomes, settings);
        RandomState state = RandomState.create(reg, NoiseGeneratorSettings.OVERWORLD, seed);
        List<FeatureSorter.StepFeatureData> steps = FeatureSorter.buildFeaturesPerStep(List.copyOf(biomes.possibleBiomes()), b -> b.value().getGenerationSettings().features(), true);
        int geode = index(reg, steps, 2, "amethyst_geode"), clay = index(reg, steps, 9, "lush_caves_clay");
        System.out.println("feature numbers: geode " + geode + " of step 2, dripleaf clay " + clay + " of step 9");
        LevelHeightAccessor height = LevelHeightAccessor.create(-64, 384);
        Random rnd = new Random(7);
        try (PrintWriter out = new PrintWriter(a[1])) {
            out.println("seed\t" + seed + "\t" + geode + "\t" + clay);
            for (int i = 0; i < 200000; i++) {
                int cx = rnd.nextInt(200000) - 100000, cz = rnd.nextInt(200000) - 100000;
                var r = new WorldgenRandom(new XoroshiroRandomSource(1L));
                long dec = r.setDecorationSeed(seed, cx * 16, cz * 16);
                r.setFeatureSeed(dec, geode, 2);
                String at = "-";
                if (r.nextFloat() < 1.0F / 24) {
                    int x = r.nextInt(16) + cx * 16, z = r.nextInt(16) + cz * 16;
                    at = x + "," + net.minecraft.util.Mth.randomBetweenInclusive(r, -58, 30) + "," + z;
                }
                out.println("geode\t" + cx + "\t" + cz + "\t" + at);
            }
            var s = state.sampler();
            for (int i = 0; i < 20000; i++) {
                int x = (rnd.nextInt(400000) - 200000) & ~3, y = (rnd.nextInt(190) - 64) & ~3, z = (rnd.nextInt(400000) - 200000) & ~3;
                var c = new DensityFunction.SinglePointContext(x, y, z);
                out.println("climate\t" + x + "\t" + y + "\t" + z + "\t" + s.humidity().compute(c) + "\t" + s.continentalness().compute(c) + "\t" + s.erosion().compute(c) + "\t" + s.depth().compute(c) + "\t" + s.weirdness().compute(c));
            }
            for (int i = 0; i < 400000; i++) {
                int x = (rnd.nextInt(400000) - 200000) & ~3, y = (rnd.nextInt(190) - 64) & ~3, z = (rnd.nextInt(400000) - 200000) & ~3;
                out.println("lush\t" + x + "\t" + y + "\t" + z + "\t" + biomes.getNoiseBiome(x >> 2, y >> 2, z >> 2, s).is(Biomes.LUSH_CAVES));
            }
            for (int i = 0; i < 1500; i++) {
                int x = rnd.nextInt(400000) - 200000, z = rnd.nextInt(400000) - 200000;
                NoiseColumn col = generator.getBaseColumn(x, z, height, state);
                StringBuilder b = new StringBuilder();
                for (int y = -64; y < 320; y++) { var st = col.getBlock(y); b.append(st.isAir() ? '.' : st.getFluidState().isEmpty() ? '#' : '~'); }
                out.println("column\t" + x + "\t" + z + "\t" + b);
            }
            var shaft = reg.lookupOrThrow(Registries.STRUCTURE).getOrThrow(net.minecraft.world.level.levelgen.structure.BuiltinStructures.MINESHAFT).value();
            int shafts = 0;
            for (int i = 0; i < 600000; i++) {
                int cx = rnd.nextInt(200000) - 100000, cz = rnd.nextInt(200000) - 100000;
                var r = new WorldgenRandom(new LegacyRandomSource(0L));
                r.setLargeFeatureSeed(seed, cx, cz);
                String text = "-";
                if (r.nextDouble() < 0.004F) {
                    var pos = new net.minecraft.world.level.ChunkPos(cx, cz);
                    var context = new net.minecraft.world.level.levelgen.structure.Structure.GenerationContext(null, generator, biomes, state, null, seed, pos, height, b -> true);
                    StringBuilder b = new StringBuilder();
                    for (var p : shaft.findValidGenerationPoint(context).orElseThrow().getPiecesBuilder().build().pieces()) {
                        var box = p.getBoundingBox();
                        if (!b.isEmpty()) b.append(' ');
                        b.append(p.getClass().getSimpleName().substring(9)).append(':').append(box.minX() + "," + box.minY() + "," + box.minZ() + "," + box.maxX() + "," + box.maxY() + "," + box.maxZ());
                    }
                    text = b.toString();
                    shafts++;
                } else if (i % 50 != 0) continue;
                out.println("mineshaft\t" + cx + "\t" + cz + "\t" + text);
            }
            System.out.println(shafts + " mineshafts");
            NormalNoise n = NormalNoise.create(new WorldgenRandom(new LegacyRandomSource(seed)), -4, 1.0);
            for (int i = 0; i < 2000; i++) {
                int x = rnd.nextInt(400000) - 200000, y = rnd.nextInt(100) - 60, z = rnd.nextInt(400000) - 200000;
                out.println("shape\t" + x + "\t" + y + "\t" + z + "\t" + n.getValue(x, y, z));
            }
        }
    }
    static int index(HolderLookup.Provider reg, List<FeatureSorter.StepFeatureData> steps, int step, String name) {
        PlacedFeature f = reg.lookupOrThrow(Registries.PLACED_FEATURE).getOrThrow(ResourceKey.create(Registries.PLACED_FEATURE, Identifier.withDefaultNamespace(name))).value();
        return steps.get(step).indexMapping().applyAsInt(f);
    }
}
