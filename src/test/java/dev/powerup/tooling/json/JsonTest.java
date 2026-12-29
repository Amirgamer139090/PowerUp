package dev.powerup.tooling.json;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonTest {
    @Test
    void roundTripsUnicodeNumbersAndObjects() {
        String input = "{\"text\":\"😀\\n\",\"integer\":-12,\"decimal\":1.5,\"array\":[true,null]}";
        Object value = Json.parse(input);
        String encoded = Json.stringify(value);
        assertEquals(value, Json.parse(encoded));
        assertTrue(encoded.contains("\\u"));
    }

    @Test
    void rejectsMalformedDuplicateAndTrailingInput() {
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{\"a\":1,\"a\":2}"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{} trailing"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("[1,]"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("\"\\uD800\""));
    }

    @Test
    void enforcesInputAndNestingLimits() {
        assertThrows(IllegalArgumentException.class, () -> Json.parse(" ".repeat(Json.MAX_INPUT_CHARS + 1)));
        String nested = "[".repeat(Json.MAX_DEPTH + 2) + "0" + "]".repeat(Json.MAX_DEPTH + 2);
        assertThrows(IllegalArgumentException.class, () -> Json.parse(nested));
    }

    @Test
    void objectHelpersRejectWrongShapes() {
        assertThrows(IllegalArgumentException.class, () -> Json.object(List.of()));
        assertThrows(IllegalArgumentException.class, () -> Json.array(Map.of()));
        assertThrows(IllegalArgumentException.class, () -> Json.integer("1"));
    }
}
