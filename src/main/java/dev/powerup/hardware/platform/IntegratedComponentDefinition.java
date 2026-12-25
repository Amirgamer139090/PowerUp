package dev.powerup.hardware.platform;

import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.HardwareModelKey;
import dev.powerup.hardware.desktop.DesktopLimits;
import dev.powerup.hardware.desktop.DesktopSlotKey;
import java.util.Objects;

public record IntegratedComponentDefinition(DesktopSlotKey slot, int position, HardwareModelKey modelKey,
                                            HardwareComponentRole role, boolean required) {
    public IntegratedComponentDefinition {
        Objects.requireNonNull(slot, "slot");
        Objects.requireNonNull(modelKey, "modelKey");
        Objects.requireNonNull(role, "role");
        if (position < 0 || position > DesktopLimits.MAX_POSITION) {
            throw new IllegalArgumentException("Integrated component position is outside its bounds");
        }
    }
}
