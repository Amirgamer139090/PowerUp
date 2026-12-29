package dev.powerup.hardware.platform;

import java.util.Objects;
import java.util.OptionalDouble;

public record PlatformPowerSpec(OptionalDouble inputVoltageVolts, OptionalDouble maximumInputWatts,
                                OptionalDouble batteryCapacityWattHours, OptionalDouble maximumChargeWatts,
                                int minimumPsuCount, int maximumPsuCount) {
    public PlatformPowerSpec {
        Objects.requireNonNull(inputVoltageVolts, "inputVoltageVolts");
        Objects.requireNonNull(maximumInputWatts, "maximumInputWatts");
        Objects.requireNonNull(batteryCapacityWattHours, "batteryCapacityWattHours");
        Objects.requireNonNull(maximumChargeWatts, "maximumChargeWatts");
        DevicePlatformSupport.optionalPositive("inputVoltageVolts", inputVoltageVolts);
        DevicePlatformSupport.optionalNonNegative("maximumInputWatts", maximumInputWatts);
        DevicePlatformSupport.optionalNonNegative("batteryCapacityWattHours", batteryCapacityWattHours);
        DevicePlatformSupport.optionalNonNegative("maximumChargeWatts", maximumChargeWatts);
        if (minimumPsuCount < 0 || maximumPsuCount < 0 || minimumPsuCount > maximumPsuCount
                || maximumPsuCount > 64) {
            throw new IllegalArgumentException("Platform PSU counts are invalid");
        }
        if (maximumInputWatts.isPresent() && maximumChargeWatts.isPresent()
                && maximumChargeWatts.getAsDouble() > maximumInputWatts.getAsDouble()) {
            throw new IllegalArgumentException("Battery charging limit exceeds the platform input limit");
        }
    }

    public static PlatformPowerSpec unknown() {
        return new PlatformPowerSpec(OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.empty(),
                OptionalDouble.empty(), 0, 0);
    }
}
