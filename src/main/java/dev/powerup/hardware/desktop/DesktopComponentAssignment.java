package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareComponentInstance;
import java.util.Objects;

public record DesktopComponentAssignment(DesktopSlotKey slot, int position, DesktopInstalledComponent component) {
    public DesktopComponentAssignment {
        Objects.requireNonNull(slot, "slot");
        Objects.requireNonNull(component, "component");
        if (position < 0 || position > DesktopLimits.MAX_POSITION) {
            throw new IllegalArgumentException("Desktop component position is outside its bounds");
        }
    }

    public HardwareComponentInstance instance() {
        return component.instance();
    }
}
