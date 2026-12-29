package dev.powerup.compiler;

import dev.powerup.language.SourceLocation;
import java.util.Objects;

public record CompilationDiagnostic(SourceLocation location, String code, String message) {
    public CompilationDiagnostic {
        location = Objects.requireNonNull(location, "location");
        code = Objects.requireNonNull(code, "code");
        message = Objects.requireNonNull(message, "message");
        if (code.isBlank()) {
            throw new IllegalArgumentException("code must not be blank");
        }
        if (message.isBlank()) {
            throw new IllegalArgumentException("message must not be blank");
        }
    }
}
