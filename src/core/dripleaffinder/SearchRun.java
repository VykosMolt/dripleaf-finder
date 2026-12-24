package dripleaffinder;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

final class SearchRun {
    static final int EXIT_WAIT_SECONDS = 30, DELETE_ATTEMPTS = 8, OUT_OF_MEMORY_EXIT = 3;
    static final List<String> ORDERS = List.of("asc", "desc"), FAST = List.of("fast");
    /** The fast search only holds a few small areas at a time, so the radius does not matter. */
    static final int FAST_HEAP_MB = 768;

    final String order;
    final Path dir;
    final Process process;
    boolean finished, ok;
    String progress = "starting";
    private long read;

    private SearchRun(String order, Path dir, Process process) {
        this.order = order;
        this.dir = dir;
        this.process = process;
    }

    /** What the status line of the search server means for a person, or null. */
    static String phase(String status) {
        String[] w = status.split(" ");
        if (status.matches("(finding|scanning|measuring) .*")) return status;
        if (status.startsWith("decorated ")) return "decorating " + 100 * Long.parseLong(w[1]) / Math.max(1, Long.parseLong(w[3])) + "%";
        if (status.startsWith("generated ")) return "generating " + 100 * Long.parseLong(w[1]) / Math.max(1, Long.parseLong(w[3])) + "%";
        return status.contains(" candidates among ") ? "checking " + w[0] + " halves" : null;
    }

    static int heapMb(int radius) {
        return 1024 + radius / 3;
    }

    static int serverMb(int radius) {
        return heapMb(radius) + 800;
    }

    static Path searches(Path gameDir) {
        return gameDir.resolve("dripleaf-finder").resolve("search");
    }

    static SearchRun start(Path gameDir, String seed, String order, int x, int z, int radius, boolean floors, Searchers.Launch launch,
            Path nativeScan) throws IOException {
        Path searches = searches(gameDir), dir = searches.resolve(order);
        try {
            clear(dir, jars(launch));
        } catch (IOException stillOpen) {
            dir = Files.createTempDirectory(searches, order + "-");
        }
        Properties server = new Properties();
        server.setProperty("level-seed", seed);
        for (String[] kv : new String[][] {{"online-mode", "false"}, {"server-ip", "127.0.0.1"}, {"server-port", "0"},
                {"enable-status", "false"}, {"enable-query", "false"}, {"enable-rcon", "false"}, {"max-tick-time", "-1"},
                {"pause-when-empty-seconds", "-1"}, {"view-distance", "2"}, {"simulation-distance", "2"}, {"spawn-protection", "0"},
                {"sync-chunk-writes", "false"}, {"region-file-compression", "lz4"}, {"spawn-monsters", "false"}, {"spawn-animals", "false"},
                {"white-list", "true"}}) {
            server.setProperty(kv[0], kv[1]);
        }
        try (Writer out = Files.newBufferedWriter(dir.resolve("server.properties"), StandardCharsets.UTF_8)) {
            server.store(out, "Dripleaf Finder seed search (throwaway world)");
        }
        Files.writeString(dir.resolve("eula.txt"), "eula=true\n");
        Properties spec = new Properties();
        spec.setProperty("out", dir.resolve("results.tsv").toString());
        spec.setProperty("x", String.valueOf(x));
        spec.setProperty("z", String.valueOf(z));
        spec.setProperty("radius", String.valueOf(radius));
        spec.setProperty("order", order);
        spec.setProperty("floors", String.valueOf(floors));
        spec.setProperty("splices", "true");
        List<String> command = command(dir, radius, launch);
        if (nativeScan != null) {
            // The game goes on while this runs.
            int threads = Math.max(1, Runtime.getRuntime().availableProcessors() / 4);
            spec.setProperty("native", nativeScan.toString());
            spec.setProperty("threads", String.valueOf(threads));
            command = new ArrayList<>(command);
            command.set(1, "-Xmx" + FAST_HEAP_MB + "M");
            command.addAll(2, List.of("-XX:+UseSerialGC", "-XX:CICompilerCount=3", "-Dmax.bg.threads=" + threads));
            if (Files.isExecutable(Path.of("/usr/bin/nice"))) command.addAll(0, List.of("/usr/bin/nice", "-n", "10"));
        }
        try (Writer out = Files.newBufferedWriter(dir.resolve("search.properties"), StandardCharsets.UTF_8)) {
            spec.store(out, null);
        }
        Files.writeString(dir.resolve("results.tsv"), "");
        Process process = new ProcessBuilder(command).directory(dir.toRealPath().toFile()).redirectErrorStream(true)
            .redirectOutput(dir.resolve("server.log").toFile()).start();
        return new SearchRun(order, dir, process);
    }

    static void clear(Path dir, String jars) throws IOException {
        Path stamp = dir.resolve(".fabric").resolve("dripleaf-finder-jars");
        boolean keep = Files.isRegularFile(stamp) && Files.readString(stamp).equals(jars);
        Files.createDirectories(dir);
        try (Stream<Path> files = Files.list(dir)) {
            for (Path file : files.toList()) if (!keep || !file.getFileName().toString().equals(".fabric")) delete(file);
        }
        Files.createDirectories(stamp.getParent());
        Files.writeString(stamp, jars);
    }

    static String jars(Searchers.Launch launch) throws IOException {
        List<Path> all = new ArrayList<>(List.of(launch.gameJar()));
        all.addAll(launch.mods());
        all.addAll(launch.libraries());
        for (String entry : launch.classpath()) all.add(Path.of(entry));
        StringBuilder out = new StringBuilder();
        for (Path jar : all) {
            out.append(jar.toAbsolutePath());
            if (Files.isRegularFile(jar)) out.append('\t').append(Searchers.sha1(jar));
            else if (Files.isDirectory(jar)) out.append('\t').append(UUID.randomUUID());
            out.append('\n');
        }
        return out.toString();
    }

    static List<String> command(Path dir, int radius, Searchers.Launch launch) throws IOException {
        List<String> mods = new ArrayList<>(), classpath = new ArrayList<>();
        for (Path mod : launch.mods()) mods.add(local(dir, mod));
        for (String entry : launch.classpath()) {
            Path path = Path.of(entry);
            if (Files.exists(path)) classpath.add(local(dir, path));
        }
        for (Path library : launch.libraries()) classpath.add(local(dir, library));
        return List.of(ProcessHandle.current().info().command().orElse("java"), "-Xmx" + heapMb(radius) + "M", "-XX:+ExitOnOutOfMemoryError",
            "-Dfabric.gameJarPath=" + local(dir, launch.gameJar()), "-Dfabric.addMods=" + String.join(File.pathSeparator, mods),
            "-Ddripleaffinder.search=search.properties", "-cp", String.join(File.pathSeparator, classpath),
            "net.fabricmc.loader.impl.launch.knot.KnotServer", "nogui");
    }

    private static String local(Path dir, Path jar) throws IOException {
        Path from = dir.toRealPath(), real = jar.toRealPath();
        try {
            String relative = from.relativize(real).toString();
            if (relative.chars().allMatch(c -> c < 128)) return relative;
        } catch (IllegalArgumentException otherDrive) {
        }
        Path copies = from.resolve("jars");
        Files.createDirectories(copies);
        Path copy;
        if (Files.isDirectory(real)) {
            copy = Files.createTempDirectory(copies, "classes-");
            try (Stream<Path> files = Files.walk(real, FileVisitOption.FOLLOW_LINKS)) {
                for (Path file : files.toList()) {
                    Path target = copy.resolve(real.relativize(file));
                    if (Files.isDirectory(file)) Files.createDirectories(target);
                    else Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } else {
            copy = copies.resolve(Searchers.sha1(real) + ".jar");
            Files.copy(real, copy, StandardCopyOption.REPLACE_EXISTING);
        }
        return from.relativize(copy).toString();
    }

    static void deleteFallbacks(Path gameDir) {
        try (DirectoryStream<Path> dirs = Files.newDirectoryStream(searches(gameDir), "{asc,desc}-*")) {
            for (Path dir : dirs) {
                try {
                    deleteOnce(dir);
                } catch (IOException stillOpen) {
                }
            }
        } catch (IOException e) {
        }
    }

    void kill() {
        // A launcher wrapper (or a helper the JVM starts) must not be left behind either.
        process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    boolean reap(long seconds) {
        try {
            if (process.waitFor(seconds, TimeUnit.SECONDS)) return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        try {
            return process.waitFor(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    void awaitExit() {
        try {
            process.waitFor(EXIT_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    void deleteWorld() {
        awaitExit();
        try {
            delete(dir.resolve("world"));
        } catch (IOException e) {
        }
    }

    private static void delete(Path path) throws IOException {
        for (int attempt = 1; ; attempt++) {
            try {
                deleteOnce(path);
                return;
            } catch (IOException e) {
                if (attempt == DELETE_ATTEMPTS) throw e;
                try {
                    Thread.sleep(250);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    private static void deleteOnce(Path path) throws IOException {
        if (!Files.exists(path)) return;
        try (Stream<Path> all = Files.walk(path)) {
            for (Path p : all.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    List<String> newLines() {
        List<String> lines = new ArrayList<>();
        try (RandomAccessFile file = new RandomAccessFile(dir.resolve("results.tsv").toFile(), "r")) {
            if (file.length() <= read) return lines;
            byte[] bytes = new byte[(int) (file.length() - read)];
            file.seek(read);
            file.readFully(bytes);
            String text = new String(bytes, StandardCharsets.UTF_8);
            int end = text.lastIndexOf('\n');
            if (end < 0) return lines;
            read += text.substring(0, end + 1).getBytes(StandardCharsets.UTF_8).length;
            for (String line : text.substring(0, end).split("\n")) if (!line.isEmpty()) lines.add(line);
        } catch (IOException e) {
        }
        return lines;
    }
}
