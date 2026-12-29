package dev.powerup.runtime.sensor;

import java.util.Objects;

public record SensorEnvironmentReading(String biome, double biomeTemperature, long dayTime, boolean day,
                                       boolean raining, boolean thundering, boolean skyVisible) {
    public SensorEnvironmentReading {
        Objects.requireNonNull(biome, "biome");
        if (biome.isBlank() || biome.length() > 128 || Double.isNaN(biomeTemperature)
                || biomeTemperature < -5.0 || biomeTemperature > 5.0 || dayTime < 0) {
            throw new IllegalArgumentException("Invalid sensor environment reading");
        }
    }
}
