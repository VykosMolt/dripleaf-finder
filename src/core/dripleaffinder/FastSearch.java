package dripleaffinder;

import java.nio.file.Path;
import net.minecraft.server.level.ServerLevel;

/** Versions without the fast search. The others replace this file. */
final class FastSearch {
    static final boolean AVAILABLE = false;

    static int run(ServerLevel level, Path nativeScan, int x, int z, int radius, int threads, Searcher.Out out) {
        throw new UnsupportedOperationException();
    }

    private FastSearch() {
    }
}
