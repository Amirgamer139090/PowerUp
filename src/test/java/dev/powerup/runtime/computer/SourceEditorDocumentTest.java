package dev.powerup.runtime.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SourceEditorDocumentTest {
    @Test
    void unicodeEditingSelectionAndUndoAreCodePointAware() {
        SourceEditorDocument document = new SourceEditorDocument("a😀b");
        document.setCursor(1, false);
        document.moveRight(true);
        assertEquals(1, document.selectionStart());
        assertEquals(3, document.selectionEnd());
        document.insert("X");
        assertEquals("aXb", document.text());
        assertTrue(document.dirty());
        assertTrue(document.undo());
        assertEquals("a😀b", document.text());
        assertTrue(document.redo());
        assertEquals("aXb", document.text());
        document.deleteBackward();
        assertEquals("ab", document.text());
        document.reload("a😀b");
        document.setCursor(3, false);
        document.deleteBackward();
        assertEquals("ab", document.text());
    }

    @Test
    void multilineCursorAndHistoryAreBounded() {
        SourceEditorDocument document = new SourceEditorDocument("one\ntwo\nthree");
        document.setCursor(0, false);
        document.moveVertical(1, false);
        assertEquals(2, document.line());
        assertEquals(1, document.column());
        document.moveEnd(false);
        assertEquals(4, document.column());
        document.insert("\nfour");
        assertEquals(4, document.lineCount());
        for (int index = 0; index < SourceEditorLimits.MAX_UNDO + 10; index++) {
            document.insert("x");
        }
        assertEquals(SourceEditorLimits.MAX_UNDO, document.historySize());
        for (int index = 0; index < SourceEditorLimits.MAX_UNDO; index++) {
            assertTrue(document.undo());
        }
        assertFalse(document.undo());
        document.markSaved();
        assertFalse(document.dirty());
        document.insert("!");
        assertTrue(document.dirty());
        document.reload("saved");
        assertFalse(document.dirty());
        assertEquals(0, document.historySize());
        assertThrows(IllegalArgumentException.class, () -> document.insert("\ud800"));
    }
}
