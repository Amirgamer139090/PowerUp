package dev.powerup.hardware;

import java.util.Objects;
import java.util.regex.Pattern;

public record HardwareFirmwareCapability(String identifier, int version) {
    public static final String PLATFORM_FIRMWARE = "PLATFORM_FIRMWARE";
    public static final String SECURE_BOOT = "SECURE_BOOT";
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");

    public HardwareFirmwareCapability {
        Objects.requireNonNull(identifier, "identifier");
        if (!IDENTIFIER.matcher(identifier).matches() || version < 1 || version > 1_000_000) {
            throw new IllegalArgumentException("Invalid firmware capability identifier or version");
        }
    }
}
