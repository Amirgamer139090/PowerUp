package dev.powerup.hardware.manufacturing;

import java.util.Objects;

public final class ManufacturingServiceException extends RuntimeException {
    private final String code;

    public ManufacturingServiceException(String code, String message) {
        super(Objects.requireNonNull(message, "message"));
        this.code = Objects.requireNonNull(code, "code");
    }

    public String code() {
        return code;
    }
}
