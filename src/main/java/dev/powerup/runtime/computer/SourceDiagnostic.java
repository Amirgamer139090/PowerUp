package dev.powerup.runtime.computer;

import java.util.Objects;

public record SourceDiagnostic(Stage stage, String code, String message, int line, int column, int offset) {
    public enum Stage {
        LEXER,
        PARSER,
        VALIDATOR,
        RESOLVER,
        COMPILER,
        VERIFIER,
        ENCODER
    }

    public SourceDiagnostic {
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
        if (code.isBlank() || message.isBlank() || line < 1 || column < 1 || offset < 0) {
            throw new IllegalArgumentException("Invalid source diagnostic");
        }
    }
}
