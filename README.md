# BugBeacon

A small Java library that captures exceptions and reports them to a collector server, plus the collector itself. It has **no runtime dependencies**: just the JDK (17+).

![CI](https://github.com/rithikathaneeru6-ops/bugbeacon/actions/workflows/ci.yml/badge.svg)

> Learning project. The collector keeps data in memory and has no TLS, so it is meant for local use and experiments, not production.

## Features

- **Safe by design:** `report()` never throws, never blocks the calling thread, and cannot take down the host app.
- **Async delivery** through a bounded queue. When it is full, new reports are dropped and counted instead of eating memory.
- **Retries with exponential backoff** for network errors and 5xx responses. 4xx responses are not retried.
- **Bug grouping:** each report gets a fingerprint (exception class plus top stack frames, ignoring message and line numbers), so repeats of one bug become one entry with a count.
- **Uncaught exception handler** that reports crashes and then calls the handler that was installed before it.
- **Collector server** on the JDK's built-in HTTP server: API-key auth (constant-time compare), 1 MB body limit, input validation, loopback-only by default.
- **Own JSON writer/parser** with a nesting-depth limit, so no library is needed.

## Architecture

```mermaid
flowchart LR
    A[Your app] -->|report / uncaught exception| B[BugBeaconClient]
    B -->|bounded queue| C[Sender thread]
    C -->|POST /api/reports + X-Api-Key, retries| D[CollectorServer]
    D --> E[ReportStore<br/>grouped by fingerprint]
    F[You] -->|GET /api/reports| D
```

| Class | Responsibility |
|---|---|
| `BugBeaconClient` | Builder-configured client: enqueue, send, retry, flush, stats |
| `ErrorReport` / `StackFrameInfo` | Immutable report model, input validation, size limits |
| `Fingerprint` | SHA-256 of class and top 5 frames, used for grouping |
| `CollectorServer` | HTTP endpoints, auth, validation |
| `ReportStore` | Thread-safe in-memory grouping with least-recently-seen eviction |
| `Json` | Dependency-free JSON writer and parser |

## Quick start

```bash
mvn -B verify                      # build and run all tests
java -cp target/classes com.rithika.bugbeacon.Demo
```

The demo starts a collector, reports one bug three times and another once, then prints the grouped result.

Run the collector on its own:

```bash
BUGBEACON_API_KEY=changeme java -cp target/classes com.rithika.bugbeacon.CollectorServer 8080
```

### Use the client

```java
try (BugBeaconClient client = BugBeaconClient.builder()
        .endpoint("http://127.0.0.1:8080/api/reports")
        .apiKey("changeme")
        .appName("my-app")
        .environment("production")
        .build()) {

    client.installUncaughtExceptionHandler();

    try {
        riskyOperation();
    } catch (Exception e) {
        client.report(e, Map.of("userId", "42"));
    }
}   // close() waits briefly for queued reports to send
```

## API

| Method | Path | Notes |
|---|---|---|
| `GET` | `/health` | No key needed |
| `POST` | `/api/reports` | JSON body; `appName` and `exceptionClass` required. Returns `201` with `id`, `fingerprint`, `count`. `400` invalid, `401` bad key, `413` too large |
| `GET` | `/api/reports` | Groups, most recently seen first |

## Testing

42 JUnit 5 tests cover JSON edge cases, fingerprint stability, validation, concurrent store writes, every server status code, and the client's retry, drop and never-throws behavior against real local HTTP servers. CI runs on Java 17 and 21.

## Limitations and next steps

- In-memory store only. A file or SQLite store is the natural next step.
- No TLS or rate limiting. Put it behind a reverse proxy.
- No dashboard UI yet.

## Acknowledgements

The idea was inspired by Square's open-source [Squash](https://github.com/SquareSquash) exception reporter (Apache-2.0). BugBeacon is an independent implementation and shares no code with it.

## License

MIT. See [LICENSE](LICENSE).
