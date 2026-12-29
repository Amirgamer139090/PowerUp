package dev.powerup.hardware;

import java.util.Objects;
import java.util.OptionalDouble;

public record HardwarePowerPerformance(OptionalDouble capacityWattHours, double maximumOutputWatts,
                                       HardwarePowerChemistry chemistry) implements HardwarePerformanceSpec {
    public HardwarePowerPerformance {
        Objects.requireNonNull(capacityWattHours, "capacityWattHours");
        Objects.requireNonNull(chemistry, "chemistry");
        HardwareSpecSupport.optionalNonNegative("capacityWattHours", capacityWattHours);
        HardwareSpecSupport.nonNegative("maximumOutputWatts", maximumOutputWatts);
        if (maximumOutputWatts > 1_000_000 || capacityWattHours.isPresent()
                && capacityWattHours.getAsDouble() > 1_000_000_000) {
            throw new IllegalArgumentException("Power rating exceeds the supported limit");
        }
    }

    @Override
    public HardwarePerformanceKind kind() {
        return HardwarePerformanceKind.POWER;
    }
}
