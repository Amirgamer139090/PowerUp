package dev.powerup.runtime.pkg;

import java.util.Objects;

public record PackageDiagnostic(String code, String message) implements java.io.Serializable {
    private static final long serialVersionUID = 1L;

    public PackageDiagnostic {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
        if (code.isBlank() || code.length() > 80 || message.length() > 1_024) {
            throw new IllegalArgumentException("Invalid package diagnostic");
        }
    }
}
