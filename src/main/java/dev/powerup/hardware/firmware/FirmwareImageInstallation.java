package dev.powerup.hardware.firmware;

import dev.powerup.hardware.HardwareComponentInstance;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record FirmwareImageInstallation(FirmwareImageId imageId, FirmwareImageRole role, long sequence,
                                        UUID installedBy, Optional<String> displayName) {
    public FirmwareImageInstallation {
        Objects.requireNonNull(imageId, "imageId");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(installedBy, "installedBy");
        Objects.requireNonNull(displayName, "displayName");
        if (sequence <= 0) {
            throw new IllegalArgumentException("Firmware installation sequence must be positive");
        }
        displayName = displayName.map(HardwareComponentInstance::requireCustomName);
    }
}
