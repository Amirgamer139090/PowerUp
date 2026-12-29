package dev.powerup.runtime.device;

import java.util.Objects;

public record DeviceError(String code, String message, boolean catchable) {
    public DeviceError {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
        if (code.isBlank() || message.isBlank()) {
            throw new IllegalArgumentException("Device error code and message must not be blank");
        }
    }
}
