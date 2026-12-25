package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareElectricalSpec;
import dev.powerup.hardware.engineering.EngineeringQuantity;
import dev.powerup.hardware.engineering.EngineeringUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public record DesktopElectricalRequirements(Optional<EngineeringQuantity> voltage,
                                            Set<HardwareElectricalSpec.PowerConnectorType> connectors,
                                            Optional<EngineeringQuantity> minimumCapacity,
                                            Optional<EngineeringQuantity> maximumCapacity) {
    public DesktopElectricalRequirements {
        Objects.requireNonNull(voltage, "voltage");
        Objects.requireNonNull(connectors, "connectors");
        Objects.requireNonNull(minimumCapacity, "minimumCapacity");
        Objects.requireNonNull(maximumCapacity, "maximumCapacity");
        voltage.ifPresent(value -> requireUnit(value, EngineeringUnit.VOLTS));
        minimumCapacity.ifPresent(value -> requireUnit(value, EngineeringUnit.WATTS));
        maximumCapacity.ifPresent(value -> requireUnit(value, EngineeringUnit.WATTS));
        connectors = DesktopSupport.enumSet(connectors);
        if (minimumCapacity.isPresent() && maximumCapacity.isPresent()
                && minimumCapacity.orElseThrow().value().compareTo(maximumCapacity.orElseThrow().value()) > 0) {
            throw new IllegalArgumentException("Minimum PSU capacity exceeds maximum capacity");
        }
    }

    public static DesktopElectricalRequirements none() {
        return new DesktopElectricalRequirements(Optional.empty(), Set.of(), Optional.empty(), Optional.empty());
    }

    private static void requireUnit(EngineeringQuantity value, EngineeringUnit unit) {
        if (value.unit() != unit) {
            throw new IllegalArgumentException("Desktop electrical requirement has an incompatible unit");
        }
    }
}
