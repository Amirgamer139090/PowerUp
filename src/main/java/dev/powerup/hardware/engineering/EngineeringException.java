package dev.powerup.hardware.engineering;

import java.util.Objects;

public final class EngineeringException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final String code;

    public EngineeringException(String code, String message) {
        super(Objects.requireNonNull(message, "message"));
        this.code = Objects.requireNonNull(code, "code");
    }

    public String code() {
        return code;
    }
}
