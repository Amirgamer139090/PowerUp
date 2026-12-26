package dev.powerup.hardware.manufacturing;

import java.util.Objects;

public final class ManufacturingCatalogException extends RuntimeException {
    private final String code;

    public ManufacturingCatalogException(String code, String message) {
        super(Objects.requireNonNull(message, "message"));
        this.code = Objects.requireNonNull(code, "code");
    }

    public String code() {
        return code;
    }
}
