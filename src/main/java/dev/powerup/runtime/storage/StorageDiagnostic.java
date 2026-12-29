package dev.powerup.runtime.storage;

import java.util.Objects;

public record StorageDiagnostic(String code, String message, long offset) {
    public StorageDiagnostic {
        code = Objects.requireNonNull(code, "code");
        message = Objects.requireNonNull(message, "message");
        if (code.isBlank() || message.isBlank() || offset < -1) {
            throw new IllegalArgumentException("Invalid storage diagnostic");
        }
    }
}
