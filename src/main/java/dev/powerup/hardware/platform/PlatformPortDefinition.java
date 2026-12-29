package dev.powerup.hardware.platform;

import dev.powerup.hardware.HardwarePortProfile;
import dev.powerup.hardware.desktop.DesktopLimits;
import dev.powerup.hardware.desktop.DesktopSlotKey;
import java.util.Objects;
import java.util.Optional;

public record PlatformPortDefinition(DesktopSlotKey slot, int position, HardwarePortProfile profile, PortScope scope,
                                     int capacity, boolean exclusive, Optional<DevicePinKey> pin) {
    public PlatformPortDefinition {
        Objects.requireNonNull(slot, "slot");
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(pin, "pin");
        if (position < 0 || position > DesktopLimits.MAX_POSITION) {
            throw new IllegalArgumentException("Platform port position is outside its bounds");
        }
        if (capacity < 1 || capacity > 256) {
            throw new IllegalArgumentException("Platform port capacity is outside its bounds");
        }
        if (exclusive && capacity != 1) {
            throw new IllegalArgumentException("An exclusive platform port must have capacity one");
        }
    }

    public enum PortScope {
        INTERNAL,
        EXTERNAL,
        INTEGRATED_PERIPHERAL
    }

    public static PlatformPortDefinition external(DesktopSlotKey slot, int position, HardwarePortProfile profile) {
        return new PlatformPortDefinition(slot, position, profile, PortScope.EXTERNAL, 1, true, Optional.empty());
    }

    public static PlatformPortDefinition internal(DesktopSlotKey slot, int position, HardwarePortProfile profile) {
        return new PlatformPortDefinition(slot, position, profile, PortScope.INTERNAL, 1, true, Optional.empty());
    }

    public static PlatformPortDefinition external(DesktopSlotKey slot, HardwarePortProfile profile) {
        return external(slot, 0, profile);
    }

    public static PlatformPortDefinition internal(DesktopSlotKey slot, HardwarePortProfile profile) {
        return internal(slot, 0, profile);
    }
}
