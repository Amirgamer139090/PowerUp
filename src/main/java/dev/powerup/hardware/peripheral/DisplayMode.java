package dev.powerup.hardware.peripheral;

import java.util.Objects;
import java.util.OptionalDouble;

public record DisplayMode(int widthPixels, int heightPixels, OptionalDouble refreshRateHertz) {
    public DisplayMode {
        if (widthPixels < 1 || widthPixels > 100_000 || heightPixels < 1 || heightPixels > 100_000) {
            throw new IllegalArgumentException("Invalid display dimensions");
        }
        Objects.requireNonNull(refreshRateHertz, "refreshRateHertz");
        if (refreshRateHertz.isPresent()) {
            PeripheralSupport.positive(refreshRateHertz.getAsDouble(), "refreshRateHertz");
        }
    }
}
