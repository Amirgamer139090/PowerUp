package dev.powerup.hardware.runtime;

import java.util.List;
import java.util.Objects;

public final class HardwareRuntimeException extends RuntimeException {
    private final String code;
    private final List<HardwareProfileIssue> issues;

    public HardwareRuntimeException(String code, String message) {
        this(code, message, List.of());
    }

    public HardwareRuntimeException(String code, String message, List<HardwareProfileIssue> issues) {
        super(code + ": " + message);
        this.code = Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
        this.issues = List.copyOf(Objects.requireNonNull(issues, "issues"));
    }

    public String code() {
        return code;
    }

    public List<HardwareProfileIssue> issues() {
        return issues;
    }
}
