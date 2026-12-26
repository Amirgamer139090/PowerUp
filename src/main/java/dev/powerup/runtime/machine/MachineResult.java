package dev.powerup.runtime.machine;

import java.util.Objects;

public record MachineResult(boolean success, String code, String message) {
    public MachineResult {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
        if (!success && code.isBlank()) {
            throw new IllegalArgumentException("Failure code is required");
        }
    }

    public static MachineResult ok() {
        return new MachineResult(true, "OK", "OK");
    }

    public static MachineResult failure(String code, String message) {
        return new MachineResult(false, code, message);
    }
}
