package dev.powerup.hardware.desktop;

import java.util.Objects;

public final class DesktopException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final String code;

    public DesktopException(String code, String message) {
        super(Objects.requireNonNull(message, "message"));
        this.code = Objects.requireNonNull(code, "code");
    }

    public String code() {
        return code;
    }
}
