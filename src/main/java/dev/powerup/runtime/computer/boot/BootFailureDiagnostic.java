package dev.powerup.runtime.computer.boot;

import java.util.Objects;

/**
 * Bounded, deterministic boot failure diagnostic. Codes use a strict charset so
 * they are safe to persist and compare; messages are bounded and never include
 * another player's private information.
 */
public record BootFailureDiagnostic(String code, String message) {
    private static final int MAX_MESSAGE_LENGTH = 256;

    public BootFailureDiagnostic {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
        if (code.isEmpty() || code.length() > 64 || !code.chars().allMatch(BootFailureDiagnostic::safeCodeChar)) {
            throw new IllegalArgumentException("Invalid diagnostic code");
        }
        if (message.length() > MAX_MESSAGE_LENGTH) {
            throw new IllegalArgumentException("Diagnostic message too long");
        }
    }

    public static BootFailureDiagnostic of(String code, String message) {
        return new BootFailureDiagnostic(code, message);
    }

    private static boolean safeCodeChar(int c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.';
    }
}
