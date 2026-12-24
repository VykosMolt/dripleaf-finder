package dripleaffinder;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;

final class SearchCompat {
    static Climate.Sampler column(ServerLevel level, int qx, int qz) {
        return level.getChunkSource().randomState().createClimateSampler(SamplerContext.EMPTY_UNCACHED);
    }

    static boolean lushNoise(ServerLevel level, Climate.Sampler sampler, int qx, int qy, int qz) {
        ServerChunkCache cache = level.getChunkSource();
        return ((MultiNoiseBiomeSource) cache.getGenerator().getBiomeSource()).getNoiseBiome(sampler.sample(qx, qy, qz)).is(Biomes.LUSH_CAVES);
    }

    static boolean lushStored(ServerLevel level, ChunkAccess chunk, int qx, int qy, int qz) {
        return chunk.getNoiseBiome(qx, qy, qz).is(Biomes.LUSH_CAVES);
    }

    static void requestTerrain(ServerLevel level, int x, int z) {
        level.getChunkSource().getChunkFuture(x, z, ChunkStatus.TERRAIN, true);
    }

    static ChunkAccess terrain(ServerLevel level, int x, int z) {
        return level.getChunkSource().getChunk(x, z, ChunkStatus.TERRAIN, true);
    }

    static ChunkAccess decorate(ServerLevel level, int x, int z) {
        return level.getChunkSource().getChunk(x, z, ChunkStatus.FEATURES, true);
    }

    static boolean decoratedAlready(ServerLevel level, int x, int z) {
        return level.getChunkSource().getChunk(x, z, ChunkStatus.EMPTY, true).getPersistedStatus().isAfter(ChunkStatus.TERRAIN);
    }

    static BlockPos spawn(ServerLevel level) {
        return SpawnCompat.spawn(level);
    }

    static int minY(ChunkAccess chunk) {
        return chunk.getMinY();
    }

    private SearchCompat() {
    }
}
