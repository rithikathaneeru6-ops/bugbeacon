package com.rithika.bugbeacon;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonTest {

    @Test
    void roundTripsNestedStructures() {
        String text = "{\"a\":[1,2.5,true,null,\"x\"],\"b\":{\"c\":\"d\"}}";
        Object parsed = Json.parse(text);
        assertEquals(text, Json.write(parsed));
    }

    @Test
    void escapesQuotesBackslashesAndControlCharacters() {
        String nasty = "line1\nline2\t\"quoted\" back\\slash \u0001";
        String json = Json.write(Map.of("v", nasty));
        assertFalse(json.contains("\n"), "raw newline must be escaped");
        Map<?, ?> back = (Map<?, ?>) Json.parse(json);
        assertEquals(nasty, back.get("v"));
    }

    @Test
    void parsesUnicodeEscapes() {
        assertEquals("A\u00e9", Json.parse("\"A\\u00e9\""));
    }

    @Test
    void parsesIntegersAsLongAndOthersAsDouble() {
        assertEquals(42L, Json.parse("42"));
        assertEquals(-7L, Json.parse("-7"));
        assertEquals(2.5, Json.parse("2.5"));
        assertEquals(1000.0, Json.parse("1e3"));
    }

    @Test
    void parsesEmptyContainers() {
        assertEquals(Map.of(), Json.parse("{}"));
        assertEquals(List.of(), Json.parse(" [ ] "));
    }

    @Test
    void rejectsMalformedInput() {
        for (String bad : new String[] {
                "", "{", "{\"a\":}", "[1,]", "{\"a\" 1}", "tru", "\"unterminated",
                "{\"a\":1} extra", "\"bad\\q\"", "12abc", "\"raw\ncontrol\"" }) {
            assertThrows(IllegalArgumentException.class, () -> Json.parse(bad), "should reject: " + bad);
        }
    }

    @Test
    void rejectsExcessiveNesting() {
        String deep = "[".repeat(200) + "]".repeat(200);
        assertThrows(IllegalArgumentException.class, () -> Json.parse(deep));
    }

    @Test
    void refusesToWriteNonFiniteNumbers() {
        assertThrows(IllegalArgumentException.class, () -> Json.write(Double.NaN));
    }
}
