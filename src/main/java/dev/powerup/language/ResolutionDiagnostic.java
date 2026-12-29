package dev.powerup.language;

import java.util.Objects;

public record ResolutionDiagnostic(SourceLocation location, String code, String message) {
    public ResolutionDiagnostic {
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
        if (code.isBlank()) {
            throw new IllegalArgumentException("code must not be blank");
        }
        if (message.isBlank()) {
            throw new IllegalArgumentException("message must not be blank");
        }
    }
}
