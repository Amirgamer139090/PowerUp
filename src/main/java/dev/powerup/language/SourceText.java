package dev.powerup.language;

import java.util.Objects;

/**
 * Conversions between UTF-16 offsets and one-based line / code-point column positions.
 *
 * <p>Lines are terminated by {@code '\n'}; a {@code '\r'} that is not followed by {@code '\n'}
 * counts as an ordinary column character. Columns count Unicode code points, so supplementary
 * characters consume two UTF-16 offset units but only one column. Offsets that point into the
 * middle of a surrogate pair are rejected.</p>
 */
public final class SourceText {
    private SourceText() {
    }

    /** Result of a line/column lookup: {@code [line, column]} with one-based values. */
    public record LineColumn(int line, int column) {
    }

    /**
     * Converts a UTF-16 offset into a one-based line and code-point column.
     *
     * @throws IllegalArgumentException if the offset is negative, past the end of the text, or
     *         splits a surrogate pair
     */
    public static LineColumn lineColumnAt(String text, int utf16Offset) {
        Objects.requireNonNull(text, "text");
        if (utf16Offset < 0 || utf16Offset > text.length()) {
            throw new IllegalArgumentException("offset outside source text");
        }
        int line = 1;
        int column = 1;
        int index = 0;
        while (index < utf16Offset) {
            int codePoint = text.codePointAt(index);
            if (codePoint == '\n') {
                line++;
                column = 1;
            } else {
                column++;
            }
            index += Character.charCount(codePoint);
        }
        if (index != utf16Offset) {
            throw new IllegalArgumentException("offset splits a surrogate pair");
        }
        return new LineColumn(line, column);
    }

    /**
     * Converts a one-based line and code-point column into a UTF-16 offset.
     *
     * @return the offset, or {@code -1} when the position does not exist in the text
     */
    public static int utf16OffsetAt(String text, int line, int codePointColumn) {
        Objects.requireNonNull(text, "text");
        if (line < 1 || codePointColumn < 1) {
            throw new IllegalArgumentException("lines and columns are one-based");
        }
        int currentLine = 1;
        int currentColumn = 1;
        int index = 0;
        while (index < text.length()) {
            if (currentLine == line && currentColumn == codePointColumn) {
                return index;
            }
            int codePoint = text.codePointAt(index);
            if (codePoint == '\n') {
                currentLine++;
                currentColumn = 1;
            } else {
                currentColumn++;
            }
            index += Character.charCount(codePoint);
        }
        if (currentLine == line && currentColumn == codePointColumn) {
            return index;
        }
        return -1;
    }

    /** Number of Unicode code points in the text. */
    public static int codePointCount(String text) {
        Objects.requireNonNull(text, "text");
        return text.codePointCount(0, text.length());
    }

    /** Number of UTF-16 code units in the text. */
    public static int utf16Length(String text) {
        Objects.requireNonNull(text, "text");
        return text.length();
    }
}
