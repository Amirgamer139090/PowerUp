package dev.powerup.hardware;

import java.util.Objects;
import java.util.Optional;

public record HardwarePowerConnection(String id, HardwareComponentPortRef from, HardwareComponentPortRef to,
                                       Optional<String> railId) {
    public HardwarePowerConnection {
        id = HardwareSpecSupport.text("id", id, 128);
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        railId = railId.map(value -> HardwareSpecSupport.text("railId", value, 128));
        Objects.requireNonNull(railId, "railId");
    }
}
