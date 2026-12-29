package dev.powerup.hardware.peripheral;

import java.util.Objects;

public final class PeripheralException extends RuntimeException {
    private final String code;

    public PeripheralException(String code, String message) {
        super(Objects.requireNonNull(message, "message"));
        this.code = Objects.requireNonNull(code, "code");
    }

    public String code() {
        return code;
    }
}
