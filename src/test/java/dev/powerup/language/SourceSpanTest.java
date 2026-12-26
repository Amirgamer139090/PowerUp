package dev.powerup.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SourceSpanTest {
    @Test
    void locationConversionProducesZeroWidthSpan() {
        SourceSpan span = SourceSpan.fromLocation("main", 2, new SourceLocation(7, 3, 4));
        assertEquals("main", span.sourceId());
        assertEquals(2, span.functionId());
        assertEquals(7, span.startOffset());
        assertEquals(7, span.endOffset());
        assertEquals(3, span.startLine());
        assertEquals(4, span.startColumn());
        assertTrue(span.isEmpty());
        assertFalse(span.synthetic());
    }

    @Test
    void syntheticProvenanceIsRetained() {
        SourceSpan span = SourceSpan.synthetic("generated", SourceSpan.MODULE_FUNCTION,
                new SourceLocation(0, 1, 1));
        assertTrue(span.synthetic());
        assertEquals(SourceSpan.MODULE_FUNCTION, span.functionId());
    }

    @Test
    void invalidSpansAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new SourceSpan(" ", 0, 0, 1, 1, 1, 1, 2, false));
        assertThrows(IllegalArgumentException.class,
                () -> new SourceSpan("main", -2, 0, 1, 1, 1, 1, 2, false));
        assertThrows(IllegalArgumentException.class,
                () -> new SourceSpan("main", 0, 5, 4, 1, 1, 1, 2, false));
        assertThrows(IllegalArgumentException.class,
                () -> new SourceSpan("main", 0, 0, 1, 2, 1, 1, 2, false));
        assertThrows(IllegalArgumentException.class,
                () -> new SourceSpan("main", 0, 0, 1, 1, 3, 1, 2, false));
        assertThrows(IllegalArgumentException.class,
                () -> new SourceSpan("main", 0, 0, 1, 0, 1, 1, 2, false));
    }

    @Test
    void utf16OffsetsAndCodePointColumnsHandleSupplementaryCharacters() {
        String text = "a😀b\nc";
        assertEquals(6, SourceText.utf16Length(text));
        assertEquals(5, SourceText.codePointCount(text));
        // 'b' is at UTF-16 offset 3 but code-point column 3.
        SourceText.LineColumn position = SourceText.lineColumnAt(text, 3);
        assertEquals(1, position.line());
        assertEquals(3, position.column());
        assertEquals(3, SourceText.utf16OffsetAt(text, 1, 3));
        // 'c' is on line 2 at code-point column 1, UTF-16 offset 5.
        assertEquals(2, SourceText.lineColumnAt(text, 5).line());
        assertEquals(1, SourceText.lineColumnAt(text, 5).column());
        assertEquals(5, SourceText.utf16OffsetAt(text, 2, 1));
    }

    @Test
    void multilinePositionsAndBoundariesAreConsistent() {
        String text = "ab\ncd\nef";
        assertEquals(new SourceText.LineColumn(1, 1), SourceText.lineColumnAt(text, 0));
        assertEquals(new SourceText.LineColumn(1, 3), SourceText.lineColumnAt(text, 2));
        assertEquals(new SourceText.LineColumn(2, 1), SourceText.lineColumnAt(text, 3));
        assertEquals(new SourceText.LineColumn(3, 3), SourceText.lineColumnAt(text, text.length()));
        assertEquals(8, SourceText.utf16OffsetAt(text, 3, 3));
        assertEquals(-1, SourceText.utf16OffsetAt(text, 9, 1));
        assertEquals(-1, SourceText.utf16OffsetAt(text, 1, 99));
    }

    @Test
    void offsetsSplittingSurrogatePairsAreRejected() {
        String text = "a😀b";
        assertThrows(IllegalArgumentException.class, () -> SourceText.lineColumnAt(text, 2));
        assertThrows(IllegalArgumentException.class, () -> SourceText.lineColumnAt(text, -1));
        assertThrows(IllegalArgumentException.class, () -> SourceText.lineColumnAt(text, 99));
    }

    @Test
    void spanRoundTripThroughTextPositions() {
        String text = "x = 1\ny = 😀\n";
        int offset = text.indexOf('😀');
        SourceText.LineColumn start = SourceText.lineColumnAt(text, offset);
        SourceText.LineColumn end = SourceText.lineColumnAt(text, offset + 2);
        SourceSpan span = new SourceSpan("main", 0, offset, offset + 2, start.line(), start.column(),
                end.line(), end.column(), false);
        assertEquals(2, span.length());
        assertEquals(2, span.startLine());
        assertEquals(5, span.startColumn());
        assertEquals(2, span.endLine());
        assertEquals(6, span.endColumn());
    }
}
