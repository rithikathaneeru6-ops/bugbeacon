package com.rithika.bugbeacon;

import java.util.LinkedHashMap;
import java.util.Map;

/** One frame of a captured stack trace, in a form that is easy to serialize. */
public record StackFrameInfo(String className, String methodName, String fileName, int lineNumber) {

    static StackFrameInfo from(StackTraceElement e) {
        return new StackFrameInfo(e.getClassName(), e.getMethodName(), e.getFileName(), e.getLineNumber());
    }

    Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("className", className);
        m.put("methodName", methodName);
        m.put("fileName", fileName);
        m.put("lineNumber", lineNumber);
        return m;
    }

    static StackFrameInfo fromMap(Map<?, ?> m) {
        Object line = m.get("lineNumber");
        int lineNumber = line instanceof Number n ? n.intValue() : -1;
        return new StackFrameInfo(
                String.valueOf(m.get("className")),
                String.valueOf(m.get("methodName")),
                m.get("fileName") == null ? null : String.valueOf(m.get("fileName")),
                lineNumber);
    }
}
