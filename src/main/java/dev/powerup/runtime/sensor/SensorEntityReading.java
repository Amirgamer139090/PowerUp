package dev.powerup.runtime.sensor;

import java.util.Objects;

public record SensorEntityReading(String category, int x, int y, int z) {
    public SensorEntityReading {
        Objects.requireNonNull(category, "category");
        if (category.isBlank() || category.length() > 32) {
            throw new IllegalArgumentException("Invalid sensor entity category");
        }
    }
}
