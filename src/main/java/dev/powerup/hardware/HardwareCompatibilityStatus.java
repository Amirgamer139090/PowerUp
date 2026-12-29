package dev.powerup.hardware;

public enum HardwareCompatibilityStatus {
    COMPATIBLE(0),
    COMPATIBLE_WITH_LIMITATIONS(1),
    INSUFFICIENT_INFORMATION(2),
    REQUIRES_FIRMWARE_OR_CONFIGURATION(3),
    INCOMPATIBLE(4);

    private final int severity;

    HardwareCompatibilityStatus(int severity) {
        this.severity = severity;
    }

    public int severity() {
        return severity;
    }

    public static HardwareCompatibilityStatus stronger(HardwareCompatibilityStatus first,
                                                       HardwareCompatibilityStatus second) {
        return first.severity() >= second.severity() ? first : second;
    }
}
