import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** Lab only: writes real chunks after carving. search.properties: out, x, z = centre, radius = chunks to pick, order = seed for picking */
public class Dump implements ModInitializer {
    public void onInitialize() {
        String spec = System.getProperty("dripleaffinder.search");
        if (spec == null) return;
        Thread t = new Thread(() -> {
            try {
                while (!(FabricLoader.getInstance().getGameInstance() instanceof MinecraftServer s && s.isReady())) Thread.sleep(200);
                MinecraftServer server = (MinecraftServer) FabricLoader.getInstance().getGameInstance();
                Properties p = new Properties();
                try (Reader in = Files.newBufferedReader(Path.of(spec))) { p.load(in); }
                ServerLevel level = server.overworld();
                Random rnd = new Random(3);
                int n = Integer.parseInt(p.getProperty("radius"));
                try (PrintWriter out = new PrintWriter(p.getProperty("out"))) {
                    for (int i = 0; i < n; i++) {
                        int cx = rnd.nextInt(8000) - 4000, cz = rnd.nextInt(8000) - 4000;
                        String row = server.submit(() -> {
                            var chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.CARVERS, true);
                            StringBuilder b = new StringBuilder("chunk\t" + cx + "\t" + cz + "\t");
                            var at = new BlockPos.MutableBlockPos();
                            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) for (int y = -64; y < 64; y++) {
                                var st = chunk.getBlockState(at.set(cx * 16 + x, y, cz * 16 + z));
                                b.append(st.isAir() ? '.' : st.getFluidState().isEmpty() ? '#' : '~');
                            }
                            return b.toString();
                        }).join();
                        out.println(row);
                    }
                }
            } catch (Throwable e) { e.printStackTrace(); }
            Runtime.getRuntime().halt(0);
        });
        t.setDaemon(true);
        t.start();
    }
}
