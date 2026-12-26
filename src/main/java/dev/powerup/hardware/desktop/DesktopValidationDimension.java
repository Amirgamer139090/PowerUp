package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareCompatibilityDimension;

public enum DesktopValidationDimension {
    PHYSICAL,
    ELECTRICAL,
    INTERFACE_PROTOCOL,
    FIRMWARE_PLATFORM,
    CONFIGURATION,
    STRUCTURE,
    POST,
    THERMAL,
    BATTERY,
    GPIO;

    public static DesktopValidationDimension from(HardwareCompatibilityDimension dimension) {
        return switch (dimension) {
            case PHYSICAL -> PHYSICAL;
            case ELECTRICAL -> ELECTRICAL;
            case INTERFACE_PROTOCOL -> INTERFACE_PROTOCOL;
            case FIRMWARE_PLATFORM -> FIRMWARE_PLATFORM;
            case CONFIGURATION -> CONFIGURATION;
        };
    }
}
