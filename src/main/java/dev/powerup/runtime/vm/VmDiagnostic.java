package dev.powerup.runtime.vm;

import java.util.Objects;

public record VmDiagnostic(String code, String message, int functionId, long offset) {
    public VmDiagnostic {
        code = Objects.requireNonNull(code, "code");
        message = Objects.requireNonNull(message, "message");
        if (code.isBlank() || message.isBlank()) {
            throw new IllegalArgumentException("diagnostic code and message must not be blank");
        }
        if (functionId < -1 || offset < -1) {
            throw new IllegalArgumentException("functionId and offset must be -1 or non-negative");
        }
    }
}
