package dev.powerup.hardware.manufacturing;

import java.util.Objects;

public final class ManufacturingResourceException extends RuntimeException {
    private final String code;

    public ManufacturingResourceException(String code, String message) {
        super(Objects.requireNonNull(message, "message"));
        this.code = Objects.requireNonNull(code, "code");
    }

    public String code() {
        return code;
    }
}
