package dev.powerup.hardware;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

public record HardwarePowerPortProfile(String id, OptionalDouble voltageVolts, OptionalDouble currentAmps,
                                        OptionalDouble powerWatts, OptionalDouble voltageTolerancePercent,
                                        Set<HardwareElectricalSpec.PowerConnectorType> connectors,
                                        Set<HardwareInterfaceSpec.Capability> capabilities, Optional<String> railId) {
    public HardwarePowerPortProfile {
        id = HardwareSpecSupport.text("id", id, 128);
        Objects.requireNonNull(voltageVolts, "voltageVolts");
        Objects.requireNonNull(currentAmps, "currentAmps");
        Objects.requireNonNull(powerWatts, "powerWatts");
        Objects.requireNonNull(voltageTolerancePercent, "voltageTolerancePercent");
        HardwareSpecSupport.optionalPositive("voltageVolts", voltageVolts);
        HardwareSpecSupport.optionalNonNegative("currentAmps", currentAmps);
        HardwareSpecSupport.optionalNonNegative("powerWatts", powerWatts);
        HardwareSpecSupport.optionalNonNegative("voltageTolerancePercent", voltageTolerancePercent);
        if (voltageTolerancePercent.isPresent() && voltageTolerancePercent.getAsDouble() > 1_000) {
            throw new IllegalArgumentException("Voltage tolerance exceeds the supported limit");
        }
        connectors = HardwareSpecSupport.enumSet(connectors);
        capabilities = HardwareSpecSupport.enumSet(capabilities);
        railId = railId.map(value -> HardwareSpecSupport.text("railId", value, 128));
        Objects.requireNonNull(railId, "railId");
    }

    public static HardwarePowerPortProfile of(String id) {
        return new HardwarePowerPortProfile(id, OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.empty(),
                OptionalDouble.empty(), Set.of(), Set.of(), Optional.empty());
    }
}
