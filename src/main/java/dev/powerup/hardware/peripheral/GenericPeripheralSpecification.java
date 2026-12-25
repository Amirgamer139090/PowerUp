package dev.powerup.hardware.peripheral;

import dev.powerup.hardware.HardwareInterfaceSpec;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;

public record GenericPeripheralSpecification(PeripheralCategory category, Set<PeripheralCapability> capabilities,
                                             OptionalLong capacityBytes, OptionalInt portCount,
                                             Set<HardwareInterfaceSpec.Protocol> wirelessProtocols)
        implements PeripheralSpecification {
    public GenericPeripheralSpecification {
        Objects.requireNonNull(category, "category");
        if (category != PeripheralCategory.EXTERNAL_STORAGE && category != PeripheralCategory.GAME_CONTROLLER
                && category != PeripheralCategory.USB_HUB && category != PeripheralCategory.NETWORK_ADAPTER
                && category != PeripheralCategory.OTHER) {
            throw new IllegalArgumentException("Generic specification requires an extensible peripheral category");
        }
        capabilities = PeripheralSupport.enumSet(capabilities);
        Objects.requireNonNull(capacityBytes, "capacityBytes");
        Objects.requireNonNull(portCount, "portCount");
        if (capacityBytes.isPresent() && capacityBytes.getAsLong() < 1 || portCount.isPresent()
                && (portCount.getAsInt() < 0 || portCount.getAsInt() > 100_000)) {
            throw new IllegalArgumentException("Invalid generic peripheral capacity or port count");
        }
        wirelessProtocols = PeripheralSupport.enumSet(wirelessProtocols);
        if (wirelessProtocols.size() > 16) {
            throw new IllegalArgumentException("Too many wireless protocols");
        }
    }
}
