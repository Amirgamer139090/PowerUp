package dev.powerup.runtime.pbc;

/**
 * Resource limits for source-map metadata. Limits bound both the encoded metadata size and the
 * number of entries so decoding complexity stays linear and bounded.
 */
public record SourceMapLimits(int maxEntries, int maxBytes) {
    public static final int DEFAULT_MAX_ENTRIES = 100_000;
    public static final int DEFAULT_MAX_BYTES = 1_000_000;

    public SourceMapLimits {
        if (maxEntries < 1) {
            throw new IllegalArgumentException("maxEntries must be positive");
        }
        if (maxBytes < 64) {
            throw new IllegalArgumentException("maxBytes must be at least 64");
        }
    }

    public static SourceMapLimits defaults() {
        return new SourceMapLimits(DEFAULT_MAX_ENTRIES, DEFAULT_MAX_BYTES);
    }
}
