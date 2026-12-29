package dev.powerup.runtime.pbc;

import java.util.Objects;

public record PbcDiagnostic(String code, String message, int functionId, long offset) {
    public PbcDiagnostic {
        code = Objects.requireNonNull(code, "code");
        message = Objects.requireNonNull(message, "message");
        if (code.isBlank()) {
            throw new IllegalArgumentException("code must not be blank");
        }
        if (message.isBlank()) {
            throw new IllegalArgumentException("message must not be blank");
        }
        if (functionId < -1) {
            throw new IllegalArgumentException("functionId must be -1 or non-negative");
        }
        if (offset < -1) {
            throw new IllegalArgumentException("offset must be -1 or non-negative");
        }
    }
}
