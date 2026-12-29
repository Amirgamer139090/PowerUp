package dev.powerup.language;

import java.util.Objects;

/**
 * Immutable source span with explicit offset and column conventions.
 *
 * <p>Offsets ({@code startOffset}/{@code endOffset}) are zero-based indices in <b>UTF-16 code
 * units</b> into the source text, matching {@link String} indexing and the lexer convention.
 * The end offset is exclusive. Lines and columns are one-based; <b>columns count Unicode code
 * points</b>, not UTF-16 code units, so a supplementary character occupies one column while
 * consuming two offset units.</p>
 *
 * <p>{@code sourceId} identifies the source or module the span belongs to.
 * {@code functionId} identifies the owning function, or {@code -1} for module scope. Spans
 * produced for generated or synthetic nodes set {@code synthetic} so consumers can distinguish
 * real source text from compiler-generated provenance.</p>
 */
public record SourceSpan(String sourceId, int functionId, int startOffset, int endOffset,
                         int startLine, int startColumn, int endLine, int endColumn,
                         boolean synthetic) {
    public static final int MODULE_FUNCTION = -1;

    public SourceSpan {
        Objects.requireNonNull(sourceId, "sourceId");
        if (sourceId.isBlank()) {
            throw new IllegalArgumentException("sourceId must not be blank");
        }
        if (functionId < MODULE_FUNCTION) {
            throw new IllegalArgumentException("functionId must be -1 or non-negative");
        }
        if (startOffset < 0 || endOffset < startOffset) {
            throw new IllegalArgumentException("invalid offset range");
        }
        if (startLine < 1 || startColumn < 1 || endLine < 1 || endColumn < 1) {
            throw new IllegalArgumentException("lines and columns are one-based");
        }
        if (endLine < startLine || (endLine == startLine && endColumn < startColumn)) {
            throw new IllegalArgumentException("end position must not precede start position");
        }
    }

    /** Creates a zero-width span at an existing lexer location. */
    public static SourceSpan fromLocation(String sourceId, int functionId, SourceLocation location) {
        Objects.requireNonNull(location, "location");
        return new SourceSpan(sourceId, functionId, location.offset(), location.offset(),
                location.line(), location.column(), location.line(), location.column(), false);
    }

    /** Creates a span for a generated or synthetic node at an existing lexer location. */
    public static SourceSpan synthetic(String sourceId, int functionId, SourceLocation location) {
        Objects.requireNonNull(location, "location");
        return new SourceSpan(sourceId, functionId, location.offset(), location.offset(),
                location.line(), location.column(), location.line(), location.column(), true);
    }

    /** Zero-width span at an explicit position, used when no lexer location is available. */
    public static SourceSpan point(String sourceId, int functionId, int offset, int line, int column,
                                   boolean synthetic) {
        return new SourceSpan(sourceId, functionId, offset, offset, line, column, line, column,
                synthetic);
    }

    /** UTF-16 code-unit length of this span. */
    public int length() {
        return endOffset - startOffset;
    }

    /** Whether this span covers a non-zero amount of source text. */
    public boolean isEmpty() {
        return startOffset == endOffset;
    }
}
