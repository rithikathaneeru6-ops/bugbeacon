package com.rithika.bugbeacon;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A tiny HTTP collector built on the JDK's own server.
 *
 * <pre>
 *   GET  /health        liveness check
 *   POST /api/reports   submit one error report (JSON)
 *   GET  /api/reports   list grouped reports, newest first
 * </pre>
 *
 * It listens on the loopback interface only and, if an API key is set, requires it in the
 * {@code X-Api-Key} header. It has no TLS: put it behind a reverse proxy for anything real.
 */
public final class CollectorServer implements AutoCloseable {
    static final int MAX_BODY_BYTES = 1_048_576;

    private final HttpServer server;
    private final ExecutorService pool;
    private final ReportStore store;
    private final byte[] apiKey;

    public CollectorServer(int port, ReportStore store, String apiKey) throws IOException {
        this.store = store;
        this.apiKey = apiKey == null || apiKey.isEmpty() ? null : apiKey.getBytes(StandardCharsets.UTF_8);
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        this.pool = Executors.newFixedThreadPool(4);
        server.setExecutor(pool);
        server.createContext("/health", this::handleHealth);
        server.createContext("/api/reports", this::handleReports);
    }

    public void start() {
        server.start();
    }

    /** The port actually bound, useful when constructed with port 0. */
    public int port() {
        return server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
        pool.shutdownNow();
    }

    private void handleHealth(HttpExchange ex) throws IOException {
        try {
            if (!ex.getRequestURI().getPath().equals("/health")) {
                send(ex, 404, Map.of("error", "not found"));
            } else {
                send(ex, 200, Map.of("status", "ok"));
            }
        } finally {
            ex.close();
        }
    }

    private void handleReports(HttpExchange ex) throws IOException {
        try {
            if (!ex.getRequestURI().getPath().equals("/api/reports")) {
                send(ex, 404, Map.of("error", "not found"));
                return;
            }
            if (!authorized(ex)) {
                send(ex, 401, Map.of("error", "missing or invalid X-Api-Key"));
                return;
            }
            switch (ex.getRequestMethod()) {
                case "POST" -> handlePost(ex);
                case "GET" -> handleList(ex);
                default -> {
                    ex.getResponseHeaders().set("Allow", "GET, POST");
                    send(ex, 405, Map.of("error", "method not allowed"));
                }
            }
        } catch (RuntimeException e) {
            send(ex, 500, Map.of("error", "internal error"));
        } finally {
            ex.close();
        }
    }

    private void handlePost(HttpExchange ex) throws IOException {
        byte[] body = ex.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            send(ex, 413, Map.of("error", "body larger than " + MAX_BODY_BYTES + " bytes"));
            return;
        }
        ErrorReport report;
        try {
            Object parsed = Json.parse(new String(body, StandardCharsets.UTF_8));
            if (!(parsed instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("body must be a JSON object");
            }
            report = ErrorReport.fromMap(map);
        } catch (IllegalArgumentException e) {
            send(ex, 400, Map.of("error", String.valueOf(e.getMessage())));
            return;
        }
        ReportStore.Group group = store.add(report);
        Map<String, Object> reply = new LinkedHashMap<>();
        reply.put("id", report.id());
        reply.put("fingerprint", group.fingerprint());
        reply.put("count", group.count());
        send(ex, 201, reply);
    }

    private void handleList(HttpExchange ex) throws IOException {
        List<Object> groups = new ArrayList<>();
        for (ReportStore.Group g : store.list()) groups.add(g.toMap());
        Map<String, Object> reply = new LinkedHashMap<>();
        reply.put("groups", groups);
        send(ex, 200, reply);
    }

    private boolean authorized(HttpExchange ex) {
        if (apiKey == null) return true;
        String provided = ex.getRequestHeaders().getFirst("X-Api-Key");
        if (provided == null) return false;
        // Constant-time comparison so response timing does not leak the key.
        return MessageDigest.isEqual(provided.getBytes(StandardCharsets.UTF_8), apiKey);
    }

    private static void send(HttpExchange ex, int status, Object json) throws IOException {
        byte[] bytes = Json.write(json).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    /** Run standalone: {@code java -cp target/classes com.rithika.bugbeacon.CollectorServer [port]}. */
    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8080;
        String key = System.getenv("BUGBEACON_API_KEY");
        CollectorServer server = new CollectorServer(port, new ReportStore(), key);
        Runtime.getRuntime().addShutdownHook(new Thread(server::close));
        server.start();
        System.out.println("BugBeacon collector listening on http://127.0.0.1:" + server.port()
                + (key == null ? " (no API key set)" : " (API key required)"));
    }
}
