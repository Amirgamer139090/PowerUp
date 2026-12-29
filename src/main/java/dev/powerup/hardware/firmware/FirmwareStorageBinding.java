package dev.powerup.hardware.firmware;

import java.util.Objects;
import java.util.UUID;

public record FirmwareStorageBinding(UUID computerId, UUID motherboardId) {
    public FirmwareStorageBinding {
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(motherboardId, "motherboardId");
    }
}
