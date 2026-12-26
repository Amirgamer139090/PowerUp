package dev.powerup.hardware.platform;

import java.util.Objects;
import java.util.OptionalDouble;

public record PlatformThermalSpec(OptionalDouble baseHeatWatts, OptionalDouble maximumHeatWatts,
                                  OptionalDouble coolingCapacityWatts,
                                  OptionalDouble maximumComponentTemperatureCelsius) {
    public PlatformThermalSpec {
        Objects.requireNonNull(baseHeatWatts, "baseHeatWatts");
        Objects.requireNonNull(maximumHeatWatts, "maximumHeatWatts");
        Objects.requireNonNull(coolingCapacityWatts, "coolingCapacityWatts");
        Objects.requireNonNull(maximumComponentTemperatureCelsius, "maximumComponentTemperatureCelsius");
        DevicePlatformSupport.optionalNonNegative("baseHeatWatts", baseHeatWatts);
        DevicePlatformSupport.optionalNonNegative("maximumHeatWatts", maximumHeatWatts);
        DevicePlatformSupport.optionalNonNegative("coolingCapacityWatts", coolingCapacityWatts);
        if (maximumComponentTemperatureCelsius.isPresent()
                && (!Double.isFinite(maximumComponentTemperatureCelsius.getAsDouble())
                || maximumComponentTemperatureCelsius.getAsDouble() < -100
                || maximumComponentTemperatureCelsius.getAsDouble() > 200)) {
            throw new IllegalArgumentException("Maximum component temperature is invalid");
        }
        if (baseHeatWatts.isPresent() && maximumHeatWatts.isPresent()
                && maximumHeatWatts.getAsDouble() < baseHeatWatts.getAsDouble()) {
            throw new IllegalArgumentException("Maximum heat cannot be below base heat");
        }
    }

    public static PlatformThermalSpec unknown() {
        return new PlatformThermalSpec(OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.empty(),
                OptionalDouble.empty());
    }
}
