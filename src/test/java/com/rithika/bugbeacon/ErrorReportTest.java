package com.rithika.bugbeacon;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ErrorReportTest {

    static Throwable failWith(Throwable t) {
        return t;
    }

    static Throwable capture(String message) {
        try {
            throw new IllegalStateException(message);
        } catch (IllegalStateException e) {
            return e;
        }
    }

    @Test
    void capturesClassMessageAndFrames() {
        ErrorReport r = ErrorReport.from(capture("boom"), "app", "test", Map.of("k", "v"), "main");
        assertEquals("java.lang.IllegalStateException", r.exceptionClass());
        assertEquals("boom", r.message());
        assertEquals("capture", r.frames().get(0).methodName());
        assertEquals(ErrorReportTest.class.getName(), r.frames().get(0).className());
        assertEquals(Map.of("k", "v"), r.context());
        assertNotNull(r.fingerprint());
    }

    @Test
    void recordsRootCause() {
        Throwable t = new RuntimeException("outer", new IllegalArgumentException("inner"));
        ErrorReport r = ErrorReport.from(t, "app", "test", Map.of(), "main");
        assertEquals("java.lang.IllegalArgumentException: inner", r.rootCause());
    }

    @Test
    void survivesCircularCauseChains() {
        Exception a = new Exception("a");
        Exception b = new Exception("b", a);
        a.initCause(b);
        assertDoesNotThrow(() -> ErrorReport.from(a, "app", "test", Map.of(), "main"));
    }

    @Test
    void roundTripsThroughJson() {
        ErrorReport original = ErrorReport.from(capture("round trip"), "app", "prod", Map.of("a", "b"), "t1");
        Object parsed = Json.parse(Json.write(original.toMap()));
        ErrorReport copy = ErrorReport.fromMap((Map<?, ?>) parsed);
        assertEquals(original.exceptionClass(), copy.exceptionClass());
        assertEquals(original.message(), copy.message());
        assertEquals(original.frames(), copy.frames());
        assertEquals(original.timestamp(), copy.timestamp());
        assertEquals(original.fingerprint(), copy.fingerprint());
    }

    @Test
    void serverSideRecomputesFingerprintInsteadOfTrustingTheClient() {
        Map<String, Object> m = ErrorReport.from(capture("x"), "app", "prod", Map.of(), "t").toMap();
        m.put("fingerprint", "forged");
        assertNotEquals("forged", ErrorReport.fromMap(m).fingerprint());
    }

    @Test
    void validatesRequiredFields() {
        assertThrows(IllegalArgumentException.class, () -> ErrorReport.fromMap(Map.of("appName", "a")));
        assertThrows(IllegalArgumentException.class, () -> ErrorReport.fromMap(Map.of("exceptionClass", "E")));
        assertThrows(IllegalArgumentException.class,
                () -> ErrorReport.fromMap(Map.of("exceptionClass", "E", "appName", " ")));
    }

    @Test
    void rejectsBadTimestampAndBadFrames() {
        assertThrows(IllegalArgumentException.class,
                () -> ErrorReport.fromMap(Map.of("exceptionClass", "E", "appName", "a", "timestamp", "yesterday")));
        assertThrows(IllegalArgumentException.class,
                () -> ErrorReport.fromMap(Map.of("exceptionClass", "E", "appName", "a", "frames", "nope")));
    }

    @Test
    void truncatesHugeMessages() {
        ErrorReport r = ErrorReport.from(new RuntimeException("x".repeat(10_000)), "a", "t", Map.of(), "m");
        assertTrue(r.message().length() < 2100);
    }
}
