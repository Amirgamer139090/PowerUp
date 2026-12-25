package dev.powerup.runtime.pbc;

import dev.powerup.language.SourceSpan;
import java.util.Objects;

/**
 * Connects one bytecode instruction range to one source span.
 *
 * <p>{@code startOffset} is inclusive and {@code endOffset} is exclusive; both are byte offsets
 * into the PBC instruction stream. {@code functionId} is the PBC function identifier that owns
 * the range. The span carries source/module identity, UTF-16 offsets, one-based lines and
 * code-point columns, and synthetic provenance.</p>
 */
public record SourceMapEntry(int functionId, long startOffset, long endOffset, SourceSpan span) {
    public SourceMapEntry {
        if (functionId < 0) {
            throw new IllegalArgumentException("functionId must be non-negative");
        }
        if (startOffset < 0 || endOffset <= startOffset) {
            throw new IllegalArgumentException("invalid bytecode range");
        }
        Objects.requireNonNull(span, "span");
    }

    /** Bytecode length covered by this entry. */
    public long length() {
        return endOffset - startOffset;
    }

    /** Whether the mapped source construct is compiler-generated. */
    public boolean synthetic() {
        return span.synthetic();
    }
}
