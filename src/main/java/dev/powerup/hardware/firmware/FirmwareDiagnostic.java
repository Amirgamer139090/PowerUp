package dev.powerup.hardware.firmware;

import java.util.Objects;
import java.util.regex.Pattern;

public record FirmwareDiagnostic(String code, String message, long offset) {
    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    public FirmwareDiagnostic {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
        if (!CODE.matcher(code).matches() || message.isBlank() || message.length() > 512 || offset < -1) {
            throw new IllegalArgumentException("Invalid firmware diagnostic");
        }
    }

    public static FirmwareDiagnostic of(String code, String message) {
        return new FirmwareDiagnostic(code, message, -1);
    }
}
