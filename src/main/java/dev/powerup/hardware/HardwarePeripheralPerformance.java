package dev.powerup.hardware;

import java.util.Objects;
import java.util.OptionalDouble;

public record HardwarePeripheralPerformance(int horizontalPixels, int verticalPixels,
                                            OptionalDouble refreshRateHertz, OptionalDouble responseTimeMilliseconds,
                                            OptionalDouble sensorMegapixels, OptionalDouble pagesPerMinute,
                                            int channels) implements HardwarePerformanceSpec {
    public HardwarePeripheralPerformance {
        Objects.requireNonNull(refreshRateHertz, "refreshRateHertz");
        Objects.requireNonNull(responseTimeMilliseconds, "responseTimeMilliseconds");
        Objects.requireNonNull(sensorMegapixels, "sensorMegapixels");
        Objects.requireNonNull(pagesPerMinute, "pagesPerMinute");
        if (horizontalPixels < 0 || horizontalPixels > 1_000_000 || verticalPixels < 0
                || verticalPixels > 1_000_000 || channels < 0 || channels > 1_000_000) {
            throw new IllegalArgumentException("Invalid peripheral dimensions or channels");
        }
        HardwareSpecSupport.optionalNonNegative("refreshRateHertz", refreshRateHertz);
        HardwareSpecSupport.optionalNonNegative("responseTimeMilliseconds", responseTimeMilliseconds);
        HardwareSpecSupport.optionalNonNegative("sensorMegapixels", sensorMegapixels);
        HardwareSpecSupport.optionalNonNegative("pagesPerMinute", pagesPerMinute);
    }

    @Override
    public HardwarePerformanceKind kind() {
        return HardwarePerformanceKind.PERIPHERAL;
    }
}
