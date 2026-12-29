package dev.powerup.hardware.peripheral;

import java.util.Objects;
import java.util.OptionalDouble;

public record MouseSpecification(MouseSensorClass sensorClass, OptionalDouble minimumDpi, OptionalDouble maximumDpi,
                                 int buttons, OptionalDouble pollingRateHertz) implements PeripheralSpecification {
    public MouseSpecification {
        Objects.requireNonNull(sensorClass, "sensorClass");
        Objects.requireNonNull(minimumDpi, "minimumDpi");
        Objects.requireNonNull(maximumDpi, "maximumDpi");
        Objects.requireNonNull(pollingRateHertz, "pollingRateHertz");
        if (buttons < 0 || buttons > 10_000) {
            throw new IllegalArgumentException("Invalid mouse button count");
        }
        if (minimumDpi.isPresent()) {
            PeripheralSupport.positive(minimumDpi.getAsDouble(), "minimumDpi");
        }
        if (maximumDpi.isPresent()) {
            PeripheralSupport.positive(maximumDpi.getAsDouble(), "maximumDpi");
        }
        if (minimumDpi.isPresent() && maximumDpi.isPresent()
                && minimumDpi.getAsDouble() > maximumDpi.getAsDouble()) {
            throw new IllegalArgumentException("Mouse DPI range is reversed");
        }
        if (pollingRateHertz.isPresent()) {
            PeripheralSupport.positive(pollingRateHertz.getAsDouble(), "pollingRateHertz");
        }
    }

    @Override
    public PeripheralCategory category() {
        return PeripheralCategory.MOUSE;
    }
}
