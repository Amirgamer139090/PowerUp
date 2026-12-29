package dev.powerup.hardware.desktop;

import java.util.Collection;

public enum DesktopValidationStatus {
    COMPATIBLE(0),
    COMPATIBLE_WITH_LIMITATIONS(1),
    INSUFFICIENT_INFORMATION(2),
    INCOMPLETE(3),
    REQUIRES_FIRMWARE_OR_CONFIGURATION(4),
    OPERATIONALLY_BLOCKED(5),
    INCOMPATIBLE(6);

    private final int severity;

    DesktopValidationStatus(int severity) {
        this.severity = severity;
    }

    public int severity() {
        return severity;
    }

    public static DesktopValidationStatus stronger(DesktopValidationStatus first, DesktopValidationStatus second) {
        return second.severity() > first.severity() ? second : first;
    }

    public static DesktopValidationStatus overall(Collection<DesktopValidationStatus> statuses) {
        DesktopValidationStatus result = COMPATIBLE;
        boolean seen = false;
        for (DesktopValidationStatus status : statuses) {
            seen = true;
            result = stronger(result, status);
        }
        return seen ? result : INSUFFICIENT_INFORMATION;
    }
}
