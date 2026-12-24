package dripleaffinder;

import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.*;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.ticks.ProtoChunkTicks;

/**
 * Runs the game's own generation steps on private chunks: one instance per thread and area, no chunk queue, nothing
 * saved. The steps and their order are the game's; only the bookkeeping around them is ours.
 */
final class FastGen {
    /** The last step before decoration. */
    static final ChunkStatus TERRAIN = ChunkStatus.FEATURES.getParent();
    private final ServerLevel level;
    private final WorldGenContext context;
    private final Map<Long, Holder> chunks = new HashMap<>();
    private final FastGen base;
    /** Stands in for the blocks of chunks that only say which structures start there. */
    private final LevelChunkSection[] none;
    /** Which structures start in a chunk, for all areas. Nothing changes them: decorating works on copies. */
    private final Map<Long, Map<Structure, StructureStart>> starts;

    FastGen(ServerLevel level, StructureTemplateManager templates, Map<Long, Map<Structure, StructureStart>> starts) {
        this.level = level;
        this.starts = starts;
        base = null;
        none = new LevelChunkSection[level.getSectionsCount()];
        Arrays.fill(none, new LevelChunkSection(level.palettedContainerFactory()));
        context = new WorldGenContext(level, level.getChunkSource().getGenerator(), templates, level.getChunkSource().getLightEngine(),
            Runnable::run, pos -> {});
    }

    /** Shares the terrain of another one, which has to be finished for everything that gets decorated here. */
    FastGen(FastGen base) {
        this.base = base;
        level = base.level;
        context = base.context;
        none = null;
        starts = null;
    }

    /** One copy for all threads. The game's templates remember lookups in a plain map, which only works for one thread. */
    static StructureTemplateManager templates(ServerLevel level) {
        MinecraftServer server = level.getServer();
        try {
            Field storage = MinecraftServer.class.getDeclaredField("storageSource");
            storage.setAccessible(true);
            Field palettes = StructureTemplate.class.getDeclaredField("palettes"), cache = StructureTemplate.Palette.class.getDeclaredField("cache");
            palettes.setAccessible(true);
            cache.setAccessible(true);
            return new StructureTemplateManager(server.getResourceManager(), (LevelStorageSource.LevelStorageAccess) storage.get(server),
                server.getFixerUpper(), level.registryAccess().lookupOrThrow(Registries.BLOCK)) {
                private final Map<Identifier, Optional<StructureTemplate>> shared = new ConcurrentHashMap<>();

                @Override
                public Optional<StructureTemplate> get(Identifier id) {
                    return shared.computeIfAbsent(id, key -> {
                        Optional<StructureTemplate> template = super.get(key);
                        try {
                            if (template.isPresent())
                                for (Object palette : (List<?>) palettes.get(template.get())) cache.set(palette, new ConcurrentHashMap<>());
                        } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
                        return template;
                    });
                }

                @Override
                public StructureTemplate getOrCreate(Identifier id) {
                    return get(id).orElseGet(() -> super.getOrCreate(id));
                }
            };
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    /** Strongholds keep their layout in static fields while they are made, so only one at a time. */
    private void structures(Holder h) {
        var state = level.getChunkSource().getGeneratorState();
        int x = h.getPos().x(), z = h.getPos().z();
        var known = starts.get(Searcher.key(x, z));
        if (known != null) {
            h.chunk.setAllStarts(known);
            return;
        }
        var here = state.possibleStructureSets().stream().map(s -> s.value().placement()).filter(p -> p.isStructureChunk(state, x, z)).toList();
        if (here.isEmpty()) return;
        if (here.stream().anyMatch(ConcentricRingsStructurePlacement.class::isInstance)) {
            synchronized (FastGen.class) { create(h, state); }
        } else create(h, state);
        starts.put(Searcher.key(x, z), Map.copyOf(h.chunk.getAllStarts()));
    }

    private void create(Holder h, ChunkGeneratorStructureState state) {
        level.getChunkSource().getGenerator().createStructures(level.registryAccess(), state, level.structureManager(), h.chunk,
            context.structureManager(), level.dimension());
    }

    private final class Holder extends GenerationChunkHolder {
        ProtoChunk chunk;
        ChunkStatus done = ChunkStatus.EMPTY;

        Holder(int x, int z) {
            super(new ChunkPos(x, z));
            chunk = chunk(none);
        }

        ProtoChunk chunk(LevelChunkSection[] sections) {
            return new ProtoChunk(getPos(), UpgradeData.EMPTY, sections, new ProtoChunkTicks<>(), new ProtoChunkTicks<>(), level,
                level.palettedContainerFactory(), null);
        }

        /** The same chunk without the noise that is only kept for its next step. */
        void forgetNoise() {
            ProtoChunk old = chunk;
            chunk = chunk(old.getSections());
            chunk.setPersistedStatus(old.getPersistedStatus());
            for (var h : old.getHeightmaps()) chunk.setHeightmap(h.getKey(), h.getValue().getRawData());
            chunk.setAllStarts(old.getAllStarts());
            chunk.setAllReferences(old.getAllReferences());
        }

        /** Blocks and structures both change while decorating, so both are copied. Structures the way the game saves and loads them. */
        Holder(Holder from) {
            super(from.getPos());
            done = from.done;
            ProtoChunk old = from.chunk;
            var sections = old.getSections();
            if (!done.isBefore(TERRAIN)) {
                sections = sections.clone();
                for (int i = 0; i < sections.length; i++) sections[i] = sections[i].copy();
            }
            chunk = chunk(sections);
            chunk.setPersistedStatus(old.getPersistedStatus());
            for (var h : old.getHeightmaps()) chunk.setHeightmap(h.getKey(), h.getValue().getRawData().clone());
            var pieces = new StructurePieceSerializationContext(level.getServer().getResourceManager(), level.registryAccess(), context.structureManager());
            Map<Structure, StructureStart> starts = new HashMap<>();
            old.getAllStarts().forEach((k, v) -> starts.put(k, StructureStart.loadStaticStart(pieces, v.createTag(pieces, getPos()), level.getSeed())));
            chunk.setAllStarts(starts);
            chunk.setAllReferences(old.getAllReferences());
        }
        @Override public net.minecraft.world.level.chunk.ChunkAccess getChunkIfPresentUnchecked(ChunkStatus status) { return chunk; }
        @Override protected void addSaveDependency(CompletableFuture<?> sync) {}
        @Override public int getTicketLevel() { return 33; }
        @Override public int getQueueLevel() { return 33; }
    }

    private Holder holder(int x, int z) {
        long key = Searcher.key(x, z);
        Holder h = chunks.get(key);
        if (h == null) {
            Holder from = base == null ? null : base.chunks.get(key);
            if (from == null) h = new Holder(x, z);
            else h = from.done.isBefore(TERRAIN) && from.chunk.getAllStarts().isEmpty() ? from : new Holder(from);
            chunks.put(key, h);
        }
        return h;
    }

    private void run(int x, int z, ChunkStatus status) {
        Holder h = holder(x, z);
        if (!status.isAfter(h.done)) return;
        if (base != null && status != ChunkStatus.FEATURES) throw new IllegalStateException("terrain is missing at " + x + " " + z);
        run(x, z, status.getParent());
        // The game's own table says how far along the chunks around have to be. What the step before asked for is there already.
        ChunkStep step = ChunkPyramid.GENERATION_PYRAMID.getStepTo(status);
        ChunkDependencies need = step.directDependencies(), had = ChunkPyramid.GENERATION_PYRAMID.getStepTo(status.getParent()).directDependencies();
        for (int d = 1; d < need.size(); d++) {
            if (d < had.size() && !need.get(d).isAfter(had.get(d))) continue;
            for (int dx = -d; dx <= d; dx++) for (int dz = -d; dz <= d; dz++) if (Math.max(Math.abs(dx), Math.abs(dz)) == d) run(x + dx, z + dz, need.get(d));
        }
        if (h.done == ChunkStatus.STRUCTURE_STARTS) {
            var here = h.chunk.getAllStarts();
            h.chunk = new ProtoChunk(h.getPos(), UpgradeData.EMPTY, level, level.palettedContainerFactory(), null);
            h.chunk.setPersistedStatus(ChunkStatus.STRUCTURE_STARTS);
            h.chunk.setAllStarts(here);
        }
        if (status == ChunkStatus.STRUCTURE_STARTS) structures(h);
        else step.apply(context, StaticCache2D.<GenerationChunkHolder>create(x, z, need.size() - 1, this::holder), h.chunk).join();
        h.done = status;
        if (status == TERRAIN) h.forgetNoise();
    }

    /** Everything that decorating this chunk reads. */
    void prepare(int x, int z) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) run(x + dx, z + dz, TERRAIN);
    }

    boolean known(int x, int z) {
        Holder h = chunks.get(Searcher.key(x, z));
        return h != null && !h.done.isBefore(TERRAIN);
    }

    ProtoChunk terrain(int x, int z) {
        run(x, z, TERRAIN);
        return holder(x, z).chunk;
    }

    void decorate(int x, int z) {
        run(x, z, ChunkStatus.FEATURES);
    }
}
