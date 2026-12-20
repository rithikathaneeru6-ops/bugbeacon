package com.rithika.bugbeacon;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A captured exception plus the environment it happened in. Immutable. */
public record ErrorReport(
        String id,
        Instant timestamp,
        String appName,
        String environment,
        String exceptionClass,
        String message,
        List<StackFrameInfo> frames,
        String rootCause,
        String threadName,
        String javaVersion,
        String os,
        String host,
        Map<String, String> context,
        String fingerprint) {

    static final int MAX_FRAMES = 100;
    static final int MAX_TEXT = 2000;
    static final int MAX_CONTEXT_ENTRIES = 50;

    public ErrorReport {
        frames = List.copyOf(frames == null ? List.of() : frames);
        context = Collections.unmodifiableMap(new LinkedHashMap<>(context == null ? Map.of() : context));
    }

    /** Captures a Throwable. The fingerprint is computed here so every report carries one. */
    public static ErrorReport from(Throwable t, String appName, String environment,
                                   Map<String, String> context, String threadName) {
        List<StackFrameInfo> frames = new ArrayList<>();
        for (StackTraceElement e : t.getStackTrace()) {
            if (frames.size() >= MAX_FRAMES) break;
            frames.add(StackFrameInfo.from(e));
        }
        Throwable root = t;
        for (int depth = 0; root.getCause() != null && root.getCause() != root && depth < 20; depth++) {
            root = root.getCause();
        }
        String rootCause = root == t ? null : truncate(root.getClass().getName() + ": " + root.getMessage());
        String exceptionClass = t.getClass().getName();
        return new ErrorReport(
                UUID.randomUUID().toString(), Instant.now(), appName, environment, exceptionClass,
                truncate(t.getMessage()), frames, rootCause, threadName,
                System.getProperty("java.version"), System.getProperty("os.name"), hostName(),
                limitContext(context), Fingerprint.of(exceptionClass, frames));
    }

    /**
     * Rebuilds a report from parsed JSON. Used by the collector, so it validates input and never
     * trusts a client-supplied fingerprint: it is always recomputed.
     */
    public static ErrorReport fromMap(Map<?, ?> m) {
        String exceptionClass = requiredString(m, "exceptionClass");
        String appName = requiredString(m, "appName");

        List<StackFrameInfo> frames = new ArrayList<>();
        Object rawFrames = m.get("frames");
        if (rawFrames != null) {
            if (!(rawFrames instanceof List<?> list)) {
                throw new IllegalArgumentException("frames must be an array");
            }
            for (Object item : list) {
                if (frames.size() >= MAX_FRAMES) break;
                if (!(item instanceof Map<?, ?> fm)) {
                    throw new IllegalArgumentException("each frame must be an object");
                }
                frames.add(StackFrameInfo.fromMap(fm));
            }
        }

        Map<String, String> context = new LinkedHashMap<>();
        Object rawContext = m.get("context");
        if (rawContext != null) {
            if (!(rawContext instanceof Map<?, ?> cm)) {
                throw new IllegalArgumentException("context must be an object");
            }
            for (Map.Entry<?, ?> e : cm.entrySet()) {
                if (context.size() >= MAX_CONTEXT_ENTRIES) break;
                context.put(truncate(String.valueOf(e.getKey())), truncate(String.valueOf(e.getValue())));
            }
        }

        Instant timestamp = Instant.now();
        Object rawTime = m.get("timestamp");
        if (rawTime != null) {
            try {
                timestamp = Instant.parse(String.valueOf(rawTime));
            } catch (DateTimeParseException ex) {
                throw new IllegalArgumentException("timestamp must be ISO-8601, e.g. 2026-12-20T10:15:30Z");
            }
        }

        Object rawId = m.get("id");
        String id = rawId == null ? UUID.randomUUID().toString() : truncate(String.valueOf(rawId));

        return new ErrorReport(
                id, timestamp, truncate(appName), optional(m, "environment"), truncate(exceptionClass),
                optional(m, "message"), frames, optional(m, "rootCause"), optional(m, "threadName"),
                optional(m, "javaVersion"), optional(m, "os"), optional(m, "host"), context,
                Fingerprint.of(exceptionClass, frames));
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("timestamp", timestamp.toString());
        m.put("appName", appName);
        m.put("environment", environment);
        m.put("exceptionClass", exceptionClass);
        m.put("message", message);
        List<Object> frameMaps = new ArrayList<>();
        for (StackFrameInfo f : frames) frameMaps.add(f.toMap());
        m.put("frames", frameMaps);
        m.put("rootCause", rootCause);
        m.put("threadName", threadName);
        m.put("javaVersion", javaVersion);
        m.put("os", os);
        m.put("host", host);
        m.put("context", context);
        m.put("fingerprint", fingerprint);
        return m;
    }

    private static String requiredString(Map<?, ?> m, String key) {
        Object v = m.get(key);
        if (v == null || String.valueOf(v).isBlank()) {
            throw new IllegalArgumentException(key + " is required");
        }
        return String.valueOf(v);
    }

    private static String optional(Map<?, ?> m, String key) {
        Object v = m.get(key);
        return v == null ? null : truncate(String.valueOf(v));
    }

    private static String truncate(String s) {
        if (s == null) return null;
        return s.length() <= MAX_TEXT ? s : s.substring(0, MAX_TEXT) + "...";
    }

    private static Map<String, String> limitContext(Map<String, String> context) {
        Map<String, String> out = new LinkedHashMap<>();
        if (context == null) return out;
        for (Map.Entry<String, String> e : context.entrySet()) {
            if (out.size() >= MAX_CONTEXT_ENTRIES) break;
            out.put(truncate(e.getKey()), truncate(e.getValue()));
        }
        return out;
    }

    private static String hostName() {
        String h = System.getenv("HOSTNAME");
        if (h == null) h = System.getenv("COMPUTERNAME");
        return h == null ? "unknown" : h;
    }
}
