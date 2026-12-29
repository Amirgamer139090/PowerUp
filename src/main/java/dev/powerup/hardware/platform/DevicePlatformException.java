package dev.powerup.hardware.platform;

import java.util.Objects;

public final class DevicePlatformException extends RuntimeException {
    private final String code;

    public DevicePlatformException(String code, String message) {
        super(Objects.requireNonNull(message, "message"));
        this.code = Objects.requireNonNull(code, "code");
    }

    public String code() {
        return code;
    }
}
