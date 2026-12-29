package dev.powerup.hardware;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record HardwareManufacturingMetadata(String manufacturer, String batchId, Optional<UUID> manufacturedBy) {
    public HardwareManufacturingMetadata {
        manufacturer = HardwareSpecSupport.text("manufacturer", manufacturer, 128);
        batchId = HardwareSpecSupport.text("batchId", batchId, 128);
        Objects.requireNonNull(manufacturedBy, "manufacturedBy");
    }
}
