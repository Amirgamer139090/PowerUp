package dev.powerup.hardware.engineering;

public enum EngineeringValidationStatus {
    COMPATIBLE,
    COMPATIBLE_WITH_LIMITATIONS,
    INCOMPATIBLE,
    REQUIRES_FIRMWARE_OR_CONFIGURATION,
    INSUFFICIENT_INFORMATION;

    public int rank() {
        return switch (this) {
            case COMPATIBLE -> 0;
            case COMPATIBLE_WITH_LIMITATIONS -> 1;
            case INSUFFICIENT_INFORMATION -> 2;
            case REQUIRES_FIRMWARE_OR_CONFIGURATION -> 3;
            case INCOMPATIBLE -> 4;
        };
    }
}
