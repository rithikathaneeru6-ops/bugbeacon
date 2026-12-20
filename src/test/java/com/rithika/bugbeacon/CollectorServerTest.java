package com.rithika.bugbeacon;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CollectorServerTest {
    private static final String VALID =
            "{\"appName\":\"app\",\"exceptionClass\":\"java.lang.RuntimeException\",\"message\":\"boom\","
                    + "\"frames\":[{\"className\":\"C\",\"methodName\":\"m\",\"fileName\":\"C.java\",\"lineNumber\":3}]}";

    private final HttpClient http = HttpClient.newHttpClient();
    private ReportStore store;
    private CollectorServer server;
    private String base;

    @BeforeEach
    void start() throws Exception {
        store = new ReportStore();
        server = new CollectorServer(0, store, "secret");
        server.start();
        base = "http://127.0.0.1:" + server.port();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private HttpResponse<String> send(String method, String path, String body, String key) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path));
        if (key != null) b.header("X-Api-Key", key);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void healthEndpointNeedsNoKey() throws Exception {
        HttpResponse<String> r = send("GET", "/health", null, null);
        assertEquals(200, r.statusCode());
        assertEquals("ok", ((Map<?, ?>) Json.parse(r.body())).get("status"));
    }

    @Test
    void acceptsValidReportAndCountsRepeats() throws Exception {
        assertEquals(201, send("POST", "/api/reports", VALID, "secret").statusCode());
        HttpResponse<String> second = send("POST", "/api/reports", VALID, "secret");
        assertEquals(201, second.statusCode());
        assertEquals(2L, ((Map<?, ?>) Json.parse(second.body())).get("count"));
    }

    @Test
    void listsGroupedReports() throws Exception {
        send("POST", "/api/reports", VALID, "secret");
        send("POST", "/api/reports", VALID, "secret");
        HttpResponse<String> r = send("GET", "/api/reports", null, "secret");
        assertEquals(200, r.statusCode());
        List<?> groups = (List<?>) ((Map<?, ?>) Json.parse(r.body())).get("groups");
        assertEquals(1, groups.size());
        assertEquals(2L, ((Map<?, ?>) groups.get(0)).get("count"));
    }

    @Test
    void rejectsMissingOrWrongApiKey() throws Exception {
        assertEquals(401, send("POST", "/api/reports", VALID, null).statusCode());
        assertEquals(401, send("POST", "/api/reports", VALID, "wrong").statusCode());
        assertEquals(401, send("GET", "/api/reports", null, "wrong").statusCode());
        assertEquals(0, store.size());
    }

    @Test
    void rejectsMalformedJsonAndNonObjectBodies() throws Exception {
        assertEquals(400, send("POST", "/api/reports", "{not json", "secret").statusCode());
        assertEquals(400, send("POST", "/api/reports", "[1,2]", "secret").statusCode());
    }

    @Test
    void rejectsReportsMissingRequiredFields() throws Exception {
        HttpResponse<String> r = send("POST", "/api/reports", "{\"appName\":\"a\"}", "secret");
        assertEquals(400, r.statusCode());
        assertTrue(r.body().contains("exceptionClass"));
    }

    @Test
    void rejectsOversizedBodies() throws Exception {
        String huge = "{\"appName\":\"a\",\"exceptionClass\":\"E\",\"message\":\""
                + "x".repeat(CollectorServer.MAX_BODY_BYTES) + "\"}";
        assertEquals(413, send("POST", "/api/reports", huge, "secret").statusCode());
    }

    @Test
    void wrongMethodAndUnknownPathsAreRejected() throws Exception {
        HttpResponse<String> r = send("DELETE", "/api/reports", null, "secret");
        assertEquals(405, r.statusCode());
        assertEquals("GET, POST", r.headers().firstValue("Allow").orElse(""));
        assertEquals(404, send("GET", "/api/reports/extra", null, "secret").statusCode());
        assertEquals(404, send("GET", "/health/extra", null, null).statusCode());
    }
}
