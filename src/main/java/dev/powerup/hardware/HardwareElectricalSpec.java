package dev.powerup.hardware;

import java.util.Objects;
import java.util.OptionalDouble;
import java.util.Set;

public record HardwareElectricalSpec(OptionalDouble voltageVolts, double powerConsumptionWatts,
                                     OptionalDouble currentAmps, Set<PowerConnectorType> powerConnectors,
                                     OptionalDouble maximumVoltageVolts, OptionalDouble maximumCurrentAmps,
                                     OptionalDouble maximumPowerWatts) {
    public HardwareElectricalSpec {
        Objects.requireNonNull(voltageVolts, "voltageVolts");
        Objects.requireNonNull(currentAmps, "currentAmps");
        Objects.requireNonNull(maximumVoltageVolts, "maximumVoltageVolts");
        Objects.requireNonNull(maximumCurrentAmps, "maximumCurrentAmps");
        Objects.requireNonNull(maximumPowerWatts, "maximumPowerWatts");
        HardwareSpecSupport.optionalPositive("voltageVolts", voltageVolts);
        HardwareSpecSupport.nonNegative("powerConsumptionWatts", powerConsumptionWatts);
        HardwareSpecSupport.optionalPositive("currentAmps", currentAmps);
        HardwareSpecSupport.optionalPositive("maximumVoltageVolts", maximumVoltageVolts);
        HardwareSpecSupport.optionalPositive("maximumCurrentAmps", maximumCurrentAmps);
        HardwareSpecSupport.optionalNonNegative("maximumPowerWatts", maximumPowerWatts);
        if (powerConsumptionWatts > 1_000_000 || maximumPowerWatts.isPresent()
                && maximumPowerWatts.getAsDouble() > 1_000_000) {
            throw new IllegalArgumentException("Electrical power exceeds the supported limit");
        }
        if (voltageVolts.isPresent() && maximumVoltageVolts.isPresent()
                && maximumVoltageVolts.getAsDouble() < voltageVolts.getAsDouble()
                || currentAmps.isPresent() && maximumCurrentAmps.isPresent()
                && maximumCurrentAmps.getAsDouble() < currentAmps.getAsDouble()
                || maximumPowerWatts.isPresent() && maximumPowerWatts.getAsDouble() < powerConsumptionWatts) {
            throw new IllegalArgumentException("Electrical limits must contain the requested values");
        }
        powerConnectors = HardwareSpecSupport.enumSet(powerConnectors);
    }

    public enum PowerConnectorType {
        MOTHERBOARD_POWER,
        EPS_8_PIN,
        PCIE_8_PIN,
        USB_C_PD,
        BARREL,
        INTERNAL_BUS,
        NONE
    }
}
