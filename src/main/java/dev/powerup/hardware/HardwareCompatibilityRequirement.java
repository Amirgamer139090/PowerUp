package dev.powerup.hardware;

import java.util.Objects;

public record HardwareCompatibilityRequirement(Type type, String target, int minimumVersion, int maximumVersion) {
    public HardwareCompatibilityRequirement {
        Objects.requireNonNull(type, "type");
        target = HardwareSpecSupport.text("target", target, 128);
        if (minimumVersion < 0 || minimumVersion > 1_000_000 || maximumVersion < 0 || maximumVersion > 1_000_000
                || maximumVersion > 0 && maximumVersion < minimumVersion) {
            throw new IllegalArgumentException("Invalid compatibility version range");
        }
    }

    public enum Type {
        SOCKET,
        SLOT,
        FORM_FACTOR,
        VOLTAGE,
        POWER_CONNECTOR,
        PROTOCOL,
        FIRMWARE,
        PLATFORM
    }
}
