package com.rithika.bugbeacon;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;

/**
 * Computes a stable id for "the same bug". Two reports with the same exception class and the same
 * top stack frames get the same fingerprint, even if the message or line numbers differ, so the
 * collector can group repeated occurrences instead of storing them as unrelated errors.
 */
public final class Fingerprint {
    static final int FRAMES_USED = 5;

    private Fingerprint() {}

    public static String of(String exceptionClass, List<StackFrameInfo> frames) {
        StringBuilder sb = new StringBuilder(exceptionClass);
        int n = Math.min(FRAMES_USED, frames.size());
        for (int i = 0; i < n; i++) {
            StackFrameInfo f = frames.get(i);
            sb.append('|').append(f.className()).append('.').append(f.methodName());
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                hex.append(String.format("%02x", digest[i]));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java spec", e);
        }
    }
}
