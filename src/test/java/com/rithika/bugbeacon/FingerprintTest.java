package com.rithika.bugbeacon;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class FingerprintTest {

    private static List<StackFrameInfo> frames(String... methods) {
        return java.util.Arrays.stream(methods)
                .map(m -> new StackFrameInfo("com.example.Svc", m, "Svc.java", 10))
                .toList();
    }

    @Test
    void isDeterministicAndShort() {
        String a = Fingerprint.of("E", frames("a", "b"));
        assertEquals(a, Fingerprint.of("E", frames("a", "b")));
        assertEquals(16, a.length());
    }

    @Test
    void ignoresLineNumbers() {
        List<StackFrameInfo> one = List.of(new StackFrameInfo("C", "m", "C.java", 10));
        List<StackFrameInfo> two = List.of(new StackFrameInfo("C", "m", "C.java", 99));
        assertEquals(Fingerprint.of("E", one), Fingerprint.of("E", two));
    }

    @Test
    void differsByExceptionClassAndTopFrames() {
        assertNotEquals(Fingerprint.of("E1", frames("a")), Fingerprint.of("E2", frames("a")));
        assertNotEquals(Fingerprint.of("E", frames("a")), Fingerprint.of("E", frames("b")));
    }

    @Test
    void onlyTopFramesMatter() {
        String a = Fingerprint.of("E", frames("1", "2", "3", "4", "5", "deep-a"));
        String b = Fingerprint.of("E", frames("1", "2", "3", "4", "5", "deep-b"));
        assertEquals(a, b);
    }

    @Test
    void handlesEmptyStack() {
        assertDoesNotThrow(() -> Fingerprint.of("E", List.of()));
    }
}
