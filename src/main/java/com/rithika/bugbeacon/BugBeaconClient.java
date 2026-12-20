package com.rithika.bugbeacon;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Captures exceptions and ships them to a collector without ever hurting the host application.
 *
 * <ul>
 *   <li>Reporting is asynchronous: the calling thread only enqueues.</li>
 *   <li>The queue is bounded; when it is full new reports are dropped and counted.</li>
 *   <li>Network failures are retried with exponential backoff; 4xx responses are not retried.</li>
 *   <li>{@link #report} never throws.</li>
 * </ul>
 */
public final class BugBeaconClient implements AutoCloseable {

    /** Delivery counters, handy for health checks and tests. */
    public record Stats(long sent, long failed, long dropped) {}

    private final URI endpoint;
    private final String apiKey;
    private final String appName;
    private final String environment;
    private final int maxAttempts;
    private final Duration retryBaseDelay;
    private final Duration requestTimeout;
    private final HttpClient http;
    private final ThreadPoolExecutor executor;

    private final AtomicInteger pending = new AtomicInteger();
    private final AtomicLong sent = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();

    private BugBeaconClient(Builder b) {
        this.endpoint = b.endpoint;
        this.apiKey = b.apiKey;
        this.appName = b.appName;
        this.environment = b.environment;
        this.maxAttempts = b.maxAttempts;
        this.retryBaseDelay = b.retryBaseDelay;
        this.requestTimeout = b.requestTimeout;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        this.executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(b.queueCapacity), r -> {
                    Thread t = new Thread(r, "bugbeacon-sender");
                    t.setDaemon(true);
                    return t;
                });
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Queues an exception for delivery. Safe to call from anywhere; never throws. */
    public void report(Throwable t) {
        report(t, Map.of());
    }

    public void report(Throwable t, Map<String, String> context) {
        if (t == null) return;
        try {
            ErrorReport report = ErrorReport.from(t, appName, environment, context,
                    Thread.currentThread().getName());
            enqueue(report);
        } catch (RuntimeException e) {
            failed.incrementAndGet();
        }
    }

    /**
     * Reports uncaught exceptions from any thread, then hands them to whatever handler was installed
     * before, so existing crash behavior is preserved.
     */
    public void installUncaughtExceptionHandler() {
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, ex) -> {
            try {
                report(ex, Map.of("uncaught", "true", "thread", thread.getName()));
                flush(Duration.ofSeconds(2));
            } catch (RuntimeException ignored) {
                // Reporting must never mask the original crash.
            }
            if (previous != null) {
                previous.uncaughtException(thread, ex);
            } else {
                System.err.print("Exception in thread \"" + thread.getName() + "\" ");
                ex.printStackTrace();
            }
        });
    }

    /** Waits until queued reports have been attempted. Returns false if the timeout passed first. */
    public boolean flush(Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (pending.get() > 0) {
            if (System.nanoTime() >= deadline) return false;
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    public Stats stats() {
        return new Stats(sent.get(), failed.get(), dropped.get());
    }

    @Override
    public void close() {
        flush(Duration.ofSeconds(2));
        executor.shutdown();
    }

    // ------------------------------------------------------------------ internals

    private void enqueue(ErrorReport report) {
        pending.incrementAndGet();
        try {
            executor.execute(() -> {
                try {
                    deliver(report);
                } finally {
                    pending.decrementAndGet();
                }
            });
        } catch (RejectedExecutionException e) {
            pending.decrementAndGet();
            dropped.incrementAndGet();
        }
    }

    private void deliver(ErrorReport report) {
        String body = Json.write(report.toMap());
        HttpRequest.Builder request = HttpRequest.newBuilder(endpoint)
                .timeout(requestTimeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (apiKey != null) request.header("X-Api-Key", apiKey);
        HttpRequest built = request.build();

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                int status = http.send(built, HttpResponse.BodyHandlers.discarding()).statusCode();
                if (status >= 200 && status < 300) {
                    sent.incrementAndGet();
                    return;
                }
                if (status >= 400 && status < 500) {
                    failed.incrementAndGet(); // the collector rejected it; retrying will not help
                    return;
                }
            } catch (IOException e) {
                // network problem: fall through to retry
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                failed.incrementAndGet();
                return;
            }
            if (attempt < maxAttempts && !sleepBackoff(attempt)) {
                failed.incrementAndGet();
                return;
            }
        }
        failed.incrementAndGet();
    }

    private boolean sleepBackoff(int attempt) {
        try {
            Thread.sleep(retryBaseDelay.toMillis() * (1L << (attempt - 1)));
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    // ------------------------------------------------------------------ builder

    public static final class Builder {
        private URI endpoint;
        private String apiKey;
        private String appName;
        private String environment = "production";
        private int maxAttempts = 3;
        private Duration retryBaseDelay = Duration.ofMillis(200);
        private Duration requestTimeout = Duration.ofSeconds(5);
        private int queueCapacity = 100;

        public Builder endpoint(String url) {
            this.endpoint = URI.create(url);
            return this;
        }

        public Builder apiKey(String apiKey) {
            this.apiKey = apiKey;
            return this;
        }

        public Builder appName(String appName) {
            this.appName = appName;
            return this;
        }

        public Builder environment(String environment) {
            this.environment = environment;
            return this;
        }

        public Builder maxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
            return this;
        }

        public Builder retryBaseDelay(Duration delay) {
            this.retryBaseDelay = delay;
            return this;
        }

        public Builder requestTimeout(Duration timeout) {
            this.requestTimeout = timeout;
            return this;
        }

        public Builder queueCapacity(int capacity) {
            this.queueCapacity = capacity;
            return this;
        }

        public BugBeaconClient build() {
            if (endpoint == null) throw new IllegalStateException("endpoint is required");
            if (appName == null || appName.isBlank()) throw new IllegalStateException("appName is required");
            if (maxAttempts < 1) throw new IllegalStateException("maxAttempts must be at least 1");
            if (queueCapacity < 1) throw new IllegalStateException("queueCapacity must be at least 1");
            return new BugBeaconClient(this);
        }
    }
}
