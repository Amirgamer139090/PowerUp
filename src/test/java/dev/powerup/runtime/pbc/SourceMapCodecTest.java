package dev.powerup.runtime.pbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.language.SourceSpan;
import java.util.List;
import org.junit.jupiter.api.Test;

class SourceMapCodecTest {
    private static SourceSpan span(int functionId, int offset, int line, int column, boolean synthetic) {
        return new SourceSpan("main", functionId, offset, offset + 1, line, column, line, column + 1,
                synthetic);
    }

    private static SourceMap sampleMap() {
        return new SourceMap("main", List.of(
                new SourceMapEntry(0, 0, 2, span(0, 0, 1, 1, false)),
                new SourceMapEntry(0, 2, 5, span(0, 2, 2, 5, false)),
                new SourceMapEntry(1, 10, 12, span(1, 10, 4, 9, true))));
    }

    @Test
    void roundTripPreservesAllFields() {
        SourceMap decoded = SourceMapCodec.decode(SourceMapCodec.encode(sampleMap()));
        assertEquals(1, decoded.version());
        assertEquals("main", decoded.sourceId());
        assertEquals(3, decoded.size());
        SourceMapEntry entry = decoded.entries().get(2);
        assertEquals(1, entry.functionId());
        assertEquals(10, entry.startOffset());
        assertEquals(12, entry.endOffset());
        assertEquals(4, entry.span().startLine());
        assertEquals(9, entry.span().startColumn());
        assertTrue(entry.synthetic());
    }

    @Test
    void encodingIsDeterministic() {
        assertArrayEquals(SourceMapCodec.encode(sampleMap()), SourceMapCodec.encode(sampleMap()));
    }

    @Test
    void lookupReturnsEntryOrEmptyForUnmappedInstructions() {
        SourceMap map = sampleMap();
        assertTrue(map.lookup(0, 0).isPresent());
        assertTrue(map.lookup(0, 4).isPresent());
        assertFalse(map.lookup(0, 5).isPresent());
        assertFalse(map.lookup(0, 100).isPresent());
        assertFalse(map.lookup(7, 0).isPresent());
    }

    @Test
    void lineResolutionCoversMultilineSpansAndSkipsNonExecutableLines() {
        SourceSpan multiline = new SourceSpan("main", 0, 0, 4, 2, 5, 3, 2, false);
        SourceMap map = new SourceMap("main", List.of(new SourceMapEntry(0, 0, 4, multiline)));
        assertEquals(List.of(0L), map.offsetsForLine(0, 2));
        assertEquals(List.of(0L), map.offsetsForLine(0, 3));
        assertEquals(List.of(), map.offsetsForLine(0, 4));
        assertEquals(List.of(), map.offsetsForLine(0, 99));
    }

    @Test
    void overlappingEntriesAreRejected() {
        SourceMapEntry first = new SourceMapEntry(0, 0, 4, span(0, 0, 1, 1, false));
        SourceMapEntry overlap = new SourceMapEntry(0, 2, 6, span(0, 2, 2, 1, false));
        assertThrows(SourceMapException.class, () -> new SourceMap("main", List.of(first, overlap)));
    }

    @Test
    void malformedMetadataIsRejected() {
        byte[] valid = SourceMapCodec.encode(sampleMap());
        byte[] badMagic = valid.clone();
        badMagic[0] = 'X';
        assertThrows(SourceMapException.class, () -> SourceMapCodec.decode(badMagic));
        byte[] badVersion = valid.clone();
        badVersion[5] = 9;
        assertThrows(SourceMapException.class, () -> SourceMapCodec.decode(badVersion));
        byte[] truncated = new byte[valid.length - 3];
        System.arraycopy(valid, 0, truncated, 0, truncated.length);
        assertThrows(SourceMapException.class, () -> SourceMapCodec.decode(truncated));
        byte[] trailing = java.util.Arrays.copyOf(valid, valid.length + 2);
        assertThrows(SourceMapException.class, () -> SourceMapCodec.decode(trailing));
        assertThrows(SourceMapException.class, () -> SourceMapCodec.decode(new byte[3]));
    }

    @Test
    void limitsAreEnforced() {
        SourceMapLimits tinyEntries = new SourceMapLimits(1, 1_000_000);
        assertThrows(SourceMapException.class, () -> SourceMapCodec.encode(sampleMap(), tinyEntries));
        SourceMapLimits tinyBytes = new SourceMapLimits(100, 64);
        assertThrows(SourceMapException.class, () -> SourceMapCodec.encode(sampleMap(), tinyBytes));
        assertThrows(SourceMapException.class,
                () -> SourceMapCodec.decode(SourceMapCodec.encode(sampleMap()), tinyEntries));
    }

    @Test
    void maliciousEntryCountIsRejectedBeforeAllocation() {
        byte[] malformed = new byte[14];
        malformed[0] = 'P';
        malformed[1] = 'S';
        malformed[2] = 'M';
        malformed[3] = '1';
        java.nio.ByteBuffer.wrap(malformed).putShort(4, (short) 1).putInt(8, Integer.MAX_VALUE);
        SourceMapLimits limits = new SourceMapLimits(Integer.MAX_VALUE, Integer.MAX_VALUE);
        SourceMapException error = assertThrows(SourceMapException.class,
                () -> SourceMapCodec.decode(malformed, limits));
        assertEquals("SOURCE_MAP_TRUNCATED", error.code());
    }
}
