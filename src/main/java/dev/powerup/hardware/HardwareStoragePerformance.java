package dev.powerup.hardware;

import java.util.Objects;
import java.util.OptionalDouble;

public record HardwareStoragePerformance(long capacityBytes, double sequentialReadMegabytesPerSecond,
                                         double sequentialWriteMegabytesPerSecond,
                                         OptionalDouble latencyNanoseconds, int interfaceGeneration)
        implements HardwarePerformanceSpec {
    public HardwareStoragePerformance {
        Objects.requireNonNull(latencyNanoseconds, "latencyNanoseconds");
        if (capacityBytes < 1 || capacityBytes > 1_000_000_000_000L || interfaceGeneration < 1
                || interfaceGeneration > 1_000) {
            throw new IllegalArgumentException("Invalid storage capacity or interface generation");
        }
        HardwareSpecSupport.nonNegative("sequentialReadMegabytesPerSecond", sequentialReadMegabytesPerSecond);
        HardwareSpecSupport.nonNegative("sequentialWriteMegabytesPerSecond", sequentialWriteMegabytesPerSecond);
        HardwareSpecSupport.optionalPositive("latencyNanoseconds", latencyNanoseconds);
    }

    @Override
    public HardwarePerformanceKind kind() {
        return HardwarePerformanceKind.STORAGE;
    }
}
