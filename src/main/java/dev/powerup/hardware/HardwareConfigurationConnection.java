package dev.powerup.hardware;

import java.util.Objects;

public record HardwareConfigurationConnection(String id, HardwareComponentPortRef from, HardwareComponentPortRef to,
                                               HardwareConnectionKind kind) {
    public HardwareConfigurationConnection {
        id = HardwareSpecSupport.text("id", id, 128);
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(kind, "kind");
    }
}
