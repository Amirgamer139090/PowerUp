package dev.powerup.hardware;

import java.util.Objects;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;

public record HardwareCompatibilityNegotiation(String connectionId, HardwareInterfaceSpec.Protocol protocol,
                                                int version, OptionalDouble bandwidthMegabitsPerSecond,
                                                OptionalInt lanes, HardwareInterfaceSpec.Direction direction,
                                                Set<HardwareInterfaceSpec.Capability> capabilities,
                                                HardwareCompatibilityStatus status) {
    public HardwareCompatibilityNegotiation {
        connectionId = HardwareSpecSupport.text("connectionId", connectionId, 128);
        Objects.requireNonNull(protocol, "protocol");
        if (version < 1 || version > 1_000_000) {
            throw new IllegalArgumentException("Negotiated interface version is invalid");
        }
        Objects.requireNonNull(bandwidthMegabitsPerSecond, "bandwidthMegabitsPerSecond");
        Objects.requireNonNull(lanes, "lanes");
        HardwareSpecSupport.optionalPositive("bandwidthMegabitsPerSecond", bandwidthMegabitsPerSecond);
        if (lanes.isPresent() && (lanes.getAsInt() < 1 || lanes.getAsInt() > 1_000_000)) {
            throw new IllegalArgumentException("Negotiated lane count is invalid");
        }
        Objects.requireNonNull(direction, "direction");
        capabilities = HardwareSpecSupport.enumSet(capabilities);
        Objects.requireNonNull(status, "status");
    }
}
