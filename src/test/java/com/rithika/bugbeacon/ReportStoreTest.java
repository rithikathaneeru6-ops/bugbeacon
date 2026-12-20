package com.rithika.bugbeacon;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ReportStoreTest {

    private static ErrorReport report(String app, String exceptionClass, String message) {
        return ErrorReport.fromMap(Map.of("appName", app, "exceptionClass", exceptionClass, "message", message));
    }

    @Test
    void groupsRepeatsOfTheSameBug() {
        ReportStore store = new ReportStore();
        store.add(report("app", "E", "first"));
        ReportStore.Group g = store.add(report("app", "E", "second"));
        assertEquals(2, g.count());
        assertEquals("second", g.latestMessage());
        assertEquals(1, store.size());
    }

    @Test
    void keepsDifferentBugsAndDifferentAppsSeparate() {
        ReportStore store = new ReportStore();
        store.add(report("app", "E1", "m"));
        store.add(report("app", "E2", "m"));
        store.add(report("other", "E1", "m"));
        assertEquals(3, store.size());
    }

    @Test
    void listsNewestFirst() throws InterruptedException {
        ReportStore store = new ReportStore();
        store.add(report("app", "Old", "m"));
        Thread.sleep(5);
        store.add(report("app", "New", "m"));
        assertEquals("New", store.list().get(0).exceptionClass());
    }

    @Test
    void evictsLeastRecentlySeenWhenFull() throws InterruptedException {
        ReportStore store = new ReportStore(2);
        store.add(report("app", "A", "m"));
        Thread.sleep(5);
        store.add(report("app", "B", "m"));
        Thread.sleep(5);
        store.add(report("app", "C", "m"));
        assertEquals(2, store.size());
        assertTrue(store.list().stream().noneMatch(g -> g.exceptionClass().equals("A")));
    }

    @Test
    void isSafeUnderConcurrentWrites() throws InterruptedException {
        ReportStore store = new ReportStore();
        Thread[] threads = new Thread[8];
        for (int i = 0; i < threads.length; i++) {
            threads[i] = new Thread(() -> {
                for (int j = 0; j < 250; j++) store.add(report("app", "E", "m"));
            });
            threads[i].start();
        }
        for (Thread t : threads) t.join();
        assertEquals(2000, store.list().get(0).count());
    }
}
