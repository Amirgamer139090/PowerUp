package dev.powerup.runtime.sensor;

import java.util.Objects;

public record SensorBlockState(String id, boolean solid, boolean replaceable, boolean occupied) {
    public SensorBlockState {
        Objects.requireNonNull(id, "id");
        if (id.isBlank() || id.length() > 128) {
            throw new IllegalArgumentException("Invalid sensor block identifier");
        }
    }
}
