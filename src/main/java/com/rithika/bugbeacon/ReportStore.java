package com.rithika.bugbeacon;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Thread-safe in-memory store that groups reports by app and fingerprint. When the store is full
 * it evicts the group that was seen least recently, so memory use stays bounded.
 */
public final class ReportStore {

    /** All occurrences of one bug, summarized. */
    public record Group(String fingerprint, String appName, String exceptionClass, String latestMessage,
                        long count, Instant firstSeen, Instant lastSeen, ErrorReport latest) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("fingerprint", fingerprint);
            m.put("appName", appName);
            m.put("exceptionClass", exceptionClass);
            m.put("latestMessage", latestMessage);
            m.put("count", count);
            m.put("firstSeen", firstSeen.toString());
            m.put("lastSeen", lastSeen.toString());
            m.put("latest", latest.toMap());
            return m;
        }
    }

    private final Map<String, Group> groups = new LinkedHashMap<>();
    private final int maxGroups;

    public ReportStore() {
        this(1000);
    }

    public ReportStore(int maxGroups) {
        if (maxGroups < 1) throw new IllegalArgumentException("maxGroups must be at least 1");
        this.maxGroups = maxGroups;
    }

    /** Records a report and returns the updated group for its bug. */
    public synchronized Group add(ErrorReport report) {
        String key = report.appName() + "/" + report.fingerprint();
        Instant now = Instant.now();
        Group existing = groups.get(key);
        Group updated;
        if (existing == null) {
            if (groups.size() >= maxGroups) evictOldest();
            updated = new Group(report.fingerprint(), report.appName(), report.exceptionClass(),
                    report.message(), 1, now, now, report);
        } else {
            updated = new Group(existing.fingerprint(), existing.appName(), existing.exceptionClass(),
                    report.message(), existing.count() + 1, existing.firstSeen(), now, report);
        }
        groups.put(key, updated);
        return updated;
    }

    /** Groups, most recently seen first. */
    public synchronized List<Group> list() {
        List<Group> all = new ArrayList<>(groups.values());
        all.sort(Comparator.comparing(Group::lastSeen).reversed());
        return all;
    }

    public synchronized int size() {
        return groups.size();
    }

    private void evictOldest() {
        String oldestKey = null;
        Instant oldest = null;
        for (Map.Entry<String, Group> e : groups.entrySet()) {
            if (oldest == null || e.getValue().lastSeen().isBefore(oldest)) {
                oldest = e.getValue().lastSeen();
                oldestKey = e.getKey();
            }
        }
        if (oldestKey != null) groups.remove(oldestKey);
    }
}
