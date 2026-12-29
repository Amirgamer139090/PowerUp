package dev.powerup.tooling.lang;

import java.util.Objects;

public record ToolDiagnostic(String code, String message, int severity, int startOffset, int endOffset) {
    public ToolDiagnostic {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
        if (code.isBlank() || message.isBlank()) {
            throw new IllegalArgumentException("Diagnostic code and message must not be blank");
        }
        if (severity < 1 || severity > 4 || startOffset < 0 || endOffset < startOffset) {
            throw new IllegalArgumentException("Invalid diagnostic range or severity");
        }
    }
}
