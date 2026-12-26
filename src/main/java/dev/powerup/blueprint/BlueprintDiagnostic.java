package dev.powerup.blueprint;

import java.util.Objects;

public record BlueprintDiagnostic(String code, String message, String context) {
    public BlueprintDiagnostic {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
        if (code.isBlank() || message.isBlank()) {
            throw new IllegalArgumentException("Diagnostic code and message must not be blank");
        }
        context = Objects.requireNonNullElse(context, "");
    }
}
