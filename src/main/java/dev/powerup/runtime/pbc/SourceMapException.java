package dev.powerup.runtime.pbc;

import java.util.Objects;

/** Raised when source-map metadata is malformed, inconsistent, or exceeds a configured limit. */
public final class SourceMapException extends IllegalArgumentException {
    private final String code;
    private final long offset;

    public SourceMapException(String code, String message, long offset) {
        super(message);
        this.code = Objects.requireNonNull(code, "code");
        this.offset = offset;
    }

    public String code() {
        return code;
    }

    /** Byte offset in the encoded metadata where the problem was detected, or -1. */
    public long offset() {
        return offset;
    }
}
