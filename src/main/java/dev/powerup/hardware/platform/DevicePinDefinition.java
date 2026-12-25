package dev.powerup.hardware.platform;

import dev.powerup.hardware.HardwareInterfaceSpec;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.Set;

public record DevicePinDefinition(DevicePinKey key, PinType type, HardwareInterfaceSpec.Direction direction,
                                  OptionalDouble voltageVolts, Set<HardwareInterfaceSpec.Protocol> protocols,
                                  Set<PinCapability> capabilities, boolean exclusive) {
    public DevicePinDefinition {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(voltageVolts, "voltageVolts");
        DevicePlatformSupport.optionalPositive("voltageVolts", voltageVolts);
        protocols = DevicePlatformSupport.enumSet(protocols);
        capabilities = DevicePlatformSupport.enumSet(capabilities);
        if (protocols.size() > 16 || capabilities.size() > 16) {
            throw new IllegalArgumentException("Device pin metadata exceeds its bound");
        }
    }

    public boolean supports(HardwareInterfaceSpec.Protocol protocol) {
        return protocols.contains(protocol);
    }

    public boolean matchesHost(HardwareInterfaceSpec.Direction hostDirection) {
        return direction == HardwareInterfaceSpec.Direction.BIDIRECTIONAL
                || hostDirection == HardwareInterfaceSpec.Direction.BIDIRECTIONAL
                || direction == hostDirection;
    }

    public boolean accepts(HardwareInterfaceSpec.Direction deviceDirection) {
        return direction == HardwareInterfaceSpec.Direction.BIDIRECTIONAL
                || deviceDirection == HardwareInterfaceSpec.Direction.BIDIRECTIONAL
                || direction != deviceDirection;
    }
}
