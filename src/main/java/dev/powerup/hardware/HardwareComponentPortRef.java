package dev.powerup.hardware;

import java.util.Objects;
import java.util.UUID;

public record HardwareComponentPortRef(UUID componentId, String portId) {
    public HardwareComponentPortRef {
        Objects.requireNonNull(componentId, "componentId");
        portId = HardwareSpecSupport.text("portId", portId, 128);
    }
}
