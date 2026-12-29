package dev.powerup.hardware.runtime;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

public record HardwareProfileIssue(Severity severity, String code, String message,
                                   Optional<UUID> componentId) {
    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    public enum Severity {
        INFO,
        WARNING,
        ERROR
    }

    public HardwareProfileIssue {
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(code, "code");
        if (!CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("Invalid hardware profile diagnostic code");
        }
        message = Objects.requireNonNull(message, "message");
        if (message.isBlank() || message.length() > 512) {
            throw new IllegalArgumentException("Invalid hardware profile diagnostic message");
        }
        Objects.requireNonNull(componentId, "componentId");
    }

    public static HardwareProfileIssue of(Severity severity, String code, String message) {
        return new HardwareProfileIssue(severity, code, message, Optional.empty());
    }

    public static HardwareProfileIssue of(Severity severity, String code, String message, UUID componentId) {
        return new HardwareProfileIssue(severity, code, message, Optional.of(componentId));
    }
}
