package com.rithika.bugbeacon;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class BugBeaconClientTest {

    private static BugBeaconClient.Builder client(String url) {
        return BugBeaconClient.builder().endpoint(url).appName("test-app")
                .retryBaseDelay(Duration.ofMillis(5)).requestTimeout(Duration.ofSeconds(2));
    }

    /** A stub collector that answers with the given status codes in order, then repeats the last. */
    private static HttpServer stub(AtomicInteger hits, int... statuses) throws IOException {
        HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        s.createContext("/api/reports", ex -> {
            int i = Math.min(hits.getAndIncrement(), statuses.length - 1);
            ex.getRequestBody().readAllBytes();
            ex.sendResponseHeaders(statuses[i], -1);
            ex.close();
        });
        s.start();
        return s;
    }

    private static String url(HttpServer s) {
        return "http://127.0.0.1:" + s.getAddress().getPort() + "/api/reports";
    }

    @Test
    void deliversReportsToARealCollector() throws Exception {
        ReportStore store = new ReportStore();
        try (CollectorServer server = new CollectorServer(0, store, "k")) {
            server.start();
            try (BugBeaconClient c = client("http://127.0.0.1:" + server.port() + "/api/reports").apiKey("k").build()) {
                c.report(new IllegalStateException("one"), Map.of("user", "7"));
                assertTrue(c.flush(Duration.ofSeconds(5)));
                assertEquals(1, c.stats().sent());
            }
            assertEquals(1, store.size());
            ErrorReport latest = store.list().get(0).latest();
            assertEquals("one", latest.message());
            assertEquals("7", latest.context().get("user"));
        }
    }

    @Test
    void retriesServerErrorsThenSucceeds() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpServer s = stub(hits, 500, 201);
        try (BugBeaconClient c = client(url(s)).maxAttempts(3).build()) {
            c.report(new RuntimeException("x"));
            assertTrue(c.flush(Duration.ofSeconds(5)));
            assertEquals(2, hits.get());
            assertEquals(1, c.stats().sent());
            assertEquals(0, c.stats().failed());
        } finally {
            s.stop(0);
        }
    }

    @Test
    void doesNotRetryClientErrors() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpServer s = stub(hits, 400);
        try (BugBeaconClient c = client(url(s)).maxAttempts(3).build()) {
            c.report(new RuntimeException("x"));
            assertTrue(c.flush(Duration.ofSeconds(5)));
            assertEquals(1, hits.get());
            assertEquals(1, c.stats().failed());
        } finally {
            s.stop(0);
        }
    }

    @Test
    void givesUpAfterMaxAttempts() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpServer s = stub(hits, 503);
        try (BugBeaconClient c = client(url(s)).maxAttempts(3).build()) {
            c.report(new RuntimeException("x"));
            assertTrue(c.flush(Duration.ofSeconds(5)));
            assertEquals(3, hits.get());
            assertEquals(1, c.stats().failed());
        } finally {
            s.stop(0);
        }
    }

    @Test
    void neverThrowsWhenTheCollectorIsDown() {
        try (BugBeaconClient c = client("http://127.0.0.1:1/api/reports").maxAttempts(2).build()) {
            assertDoesNotThrow(() -> c.report(new RuntimeException("x")));
            assertDoesNotThrow(() -> c.report(null));
            assertTrue(c.flush(Duration.ofSeconds(10)));
            assertEquals(1, c.stats().failed());
            assertEquals(0, c.stats().sent());
        }
    }

    @Test
    void dropsReportsWhenTheQueueIsFullInsteadOfBlocking() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpServer slow = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        slow.createContext("/api/reports", ex -> {
            hits.incrementAndGet();
            try {
                Thread.sleep(300);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            ex.getRequestBody().readAllBytes();
            ex.sendResponseHeaders(201, -1);
            ex.close();
        });
        slow.start();
        try (BugBeaconClient c = client(url(slow)).queueCapacity(1).maxAttempts(1).build()) {
            long start = System.nanoTime();
            for (int i = 0; i < 20; i++) c.report(new RuntimeException("n" + i));
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;
            assertTrue(elapsedMs < 250, "report() must not block the caller, took " + elapsedMs + "ms");
            assertTrue(c.stats().dropped() > 0);
            c.flush(Duration.ofSeconds(10));
        } finally {
            slow.stop(0);
        }
    }

    @Test
    void uncaughtHandlerReportsAndStillCallsThePreviousHandler() throws Exception {
        Thread.UncaughtExceptionHandler original = Thread.getDefaultUncaughtExceptionHandler();
        ReportStore store = new ReportStore();
        AtomicBoolean previousCalled = new AtomicBoolean();
        try (CollectorServer server = new CollectorServer(0, store, null)) {
            server.start();
            Thread.setDefaultUncaughtExceptionHandler((t, e) -> previousCalled.set(true));
            try (BugBeaconClient c = client("http://127.0.0.1:" + server.port() + "/api/reports").build()) {
                c.installUncaughtExceptionHandler();
                Thread.getDefaultUncaughtExceptionHandler()
                        .uncaughtException(Thread.currentThread(), new RuntimeException("crash"));
            }
            assertTrue(previousCalled.get(), "the previous handler must still run");
            assertEquals(1, store.size());
            assertEquals("true", store.list().get(0).latest().context().get("uncaught"));
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(original);
        }
    }

    @Test
    void builderValidatesRequiredSettings() {
        assertThrows(IllegalStateException.class, () -> BugBeaconClient.builder().appName("a").build());
        assertThrows(IllegalStateException.class,
                () -> BugBeaconClient.builder().endpoint("http://x/").build());
        assertThrows(IllegalStateException.class,
                () -> client("http://x/").maxAttempts(0).build());
    }
}
