package dripleaffinder;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The seed search without the game: a page that only this computer can open. */
public final class Web {
    static final int MAX_FAST_RADIUS = 10_000, LIMIT = 29_000_000;
    private static final Gson GSON = new GsonBuilder().serializeNulls().create();

    record Request(String seed, String version, int x, int z, int radius) {
    }

    record Hit(int x, int y, int z, List<String> ways, String text) {
    }

    /** One search, filled by its own thread and read by the page. */
    static final class Search {
        final Request request;
        final Map<String, Hit> hits = new LinkedHashMap<>();
        final List<int[]> lush = new ArrayList<>();
        final long started = System.currentTimeMillis();
        String phase = "starting", error;
        boolean running = true, stopped;
        long seconds;
        transient SearchRun run;

        Search(Request request) {
            this.request = request;
        }

        void work(Path home) {
            try {
                Path cache = home.resolve("dripleaf-finder").resolve("cache");
                Path scan = Searchers.fast(request.version) ? Searchers.nativeScan(cache) : null;
                if (scan == null && request.radius > SeedSearch.MAX_RADIUS)
                    throw new IOException("for " + request.version + " the radius can be " + SeedSearch.MAX_RADIUS + " at most");
                phase("getting " + request.version);
                Searchers.Launch launch = Searchers.prepare(cache, request.version);
                List<String> orders = scan == null ? SearchRun.ORDERS : SearchRun.FAST;
                for (String order : orders) {
                    synchronized (this) {
                        if (stopped) return;
                        phase = "starting";
                        run = SearchRun.start(home, request.seed, order, request.x, request.z, request.radius, order.equals("asc"), launch, scan);
                    }
                    boolean done = false;
                    for (boolean alive = true; alive; Thread.sleep(250)) {
                        alive = run.process.isAlive();
                        for (String line : run.newLines()) done |= read(line.split("\t"), order, orders.indexOf(order) + 1, orders.size());
                    }
                    run.deleteWorld();
                    synchronized (this) {
                        if (stopped) return;
                        if (error != null) return;
                        if (!done) throw new IOException("the search server stopped, its log: " + run.dir.resolve("server.log"));
                    }
                }
            } catch (Exception e) {
                synchronized (this) {
                    if (!stopped) error = e.getMessage() == null ? e.toString() : e.getMessage();
                }
            } finally {
                synchronized (this) {
                    seconds = (System.currentTimeMillis() - started) / 1000;
                    running = false;
                }
            }
        }

        private synchronized void phase(String text) {
            phase = text;
        }

        private synchronized boolean read(String[] f, String order, int pass, int passes) {
            switch (f[0]) {
                case "status" -> {
                    String text = SearchRun.phase(f[1]);
                    if (text != null) phase = (passes > 1 ? pass + "/" + passes + " " : "") + text;
                }
                case "lush" -> lush.add(new int[] {Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[4])});
                case "hit" -> {
                    int x = Integer.parseInt(f[1]), z = Integer.parseInt(f[3]);
                    boolean ways = f.length > 7;
                    hits.put(f[1] + " " + f[2] + " " + f[3], new Hit(x, Integer.parseInt(f[2]), z, ways ? List.of(f[7].split(",")) : List.of(),
                        ways ? "cut by " + Guidance.cutter(f[4]) + ". Walk in from the " + Guidance.sides(f[7]) + "." : Guidance.text(x, z, f[4], f[5], f[6])));
                }
                case "error" -> error = f[1];
                default -> {
                }
            }
            return f[0].equals("done");
        }

        synchronized void stop() {
            if (!running) return;
            stopped = true;
            if (run != null) run.kill();
        }

        synchronized JsonObject json() {
            JsonObject out = GSON.toJsonTree(this).getAsJsonObject();
            out.add("hits", GSON.toJsonTree(hits.values()));
            if (running) out.addProperty("seconds", (System.currentTimeMillis() - started) / 1000);
            return out;
        }
    }

    private final Path home;
    private final int port;
    private Search search;

    private Web(Path home, int port) {
        this.home = home;
        this.port = port;
    }

    public static void main(String[] args) throws IOException {
        String data = System.getenv("XDG_DATA_HOME");
        Path home = data == null || data.isBlank() ? Path.of(System.getProperty("user.home"), ".local", "share") : Path.of(data);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), args.length > 0 ? Integer.parseInt(args[0]) : 8378), 0);
        Web web = new Web(home, server.getAddress().getPort());
        server.createContext("/", web::handle);
        Runtime.getRuntime().addShutdownHook(new Thread(web::stop));
        server.start();
        System.out.println("Dripleaf Finder: http://localhost:" + web.port);
    }

    private synchronized void stop() {
        if (search != null) search.stop();
    }

    private void handle(HttpExchange http) throws IOException {
        try (http) {
            String host = http.getRequestHeaders().getFirst("Host"), what = http.getRequestMethod() + " " + http.getRequestURI().getPath();
            // Other websites must not reach this: neither under a name of their own nor by posting here.
            boolean ours = ("localhost:" + port).equals(host) || ("127.0.0.1:" + port).equals(host);
            if (!ours || !what.startsWith("GET ") && http.getRequestHeaders().getFirst("X-Dripleaf") == null) {
                send(http, 403, "text/plain", "no");
                return;
            }
            switch (what) {
                case "GET /" -> {
                    try (InputStream page = Web.class.getClassLoader().getResourceAsStream("web/index.html")) {
                        send(http, 200, "text/html; charset=utf-8", new String(page.readAllBytes(), StandardCharsets.UTF_8));
                    }
                }
                case "GET /versions" -> send(http, 200, "application/json", GSON.toJson(versions()));
                case "GET /state" -> {
                    Search now;
                    synchronized (this) {
                        now = search;
                    }
                    send(http, 200, "application/json", now == null ? "null" : now.json().toString());
                }
                case "POST /search" -> {
                    try {
                        start(GSON.fromJson(new String(http.getRequestBody().readNBytes(4096), StandardCharsets.UTF_8), Request.class));
                        send(http, 200, "text/plain", "");
                    } catch (RuntimeException e) {
                        send(http, 400, "text/plain", e instanceof IllegalArgumentException ? e.getMessage() : "Can't read that.");
                    }
                }
                case "POST /stop" -> {
                    stop();
                    send(http, 200, "text/plain", "");
                }
                default -> send(http, 404, "text/plain", "nothing here");
            }
        }
    }

    /** Version to largest radius, newest first. */
    static Map<String, Integer> versions() {
        Map<String, Integer> out = new LinkedHashMap<>();
        // No lush caves before 1.18.
        for (String v : Searchers.versions()) if (!v.startsWith("1.17")) out.put(v, Searchers.fast(v) ? MAX_FAST_RADIUS : SeedSearch.MAX_RADIUS);
        return out;
    }

    private synchronized void start(Request r) {
        if (search != null && search.running) throw new IllegalArgumentException("A search is already running.");
        if (r.seed == null || r.seed.isBlank()) throw new IllegalArgumentException("The seed is missing.");
        Integer most = versions().get(String.valueOf(r.version));
        if (most == null) throw new IllegalArgumentException("No search for this version.");
        if (Versions.java(r.version) > Runtime.version().feature())
            throw new IllegalArgumentException(r.version + " needs Java " + Versions.java(r.version) + ", this is Java " + Runtime.version().feature() + ".");
        if (r.radius < MenuModel.MIN_RADIUS || r.radius > most) throw new IllegalArgumentException("The radius has to be " + MenuModel.MIN_RADIUS + " to " + most + ".");
        if (Math.abs((long) r.x) > LIMIT || Math.abs((long) r.z) > LIMIT) throw new IllegalArgumentException("That is outside of the world.");
        Search next = new Search(new Request(r.seed.trim(), r.version, r.x, r.z, r.radius));
        search = next;
        Thread thread = new Thread(() -> next.work(home), "Dripleaf seed search");
        thread.setDaemon(true);
        thread.start();
    }

    private static void send(HttpExchange http, int code, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        http.getResponseHeaders().set("Content-Type", type);
        http.getResponseHeaders().set("Cache-Control", "no-store");
        http.sendResponseHeaders(code, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) http.getResponseBody().write(bytes);
    }
}
