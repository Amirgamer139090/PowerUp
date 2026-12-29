package dev.powerup.hardware;

import java.util.Objects;
import java.util.OptionalDouble;

public record HardwareMemoryPerformance(long capacityBytes, double frequencyMegaTransfersPerSecond,
                                        OptionalDouble latencyNanoseconds, HardwareMemoryTechnology memoryTechnology)
        implements HardwarePerformanceSpec {
    public HardwareMemoryPerformance {
        Objects.requireNonNull(latencyNanoseconds, "latencyNanoseconds");
        Objects.requireNonNull(memoryTechnology, "memoryTechnology");
        if (capacityBytes < 1 || capacityBytes > 1_000_000_000_000L) {
            throw new IllegalArgumentException("Invalid memory capacity");
        }
        HardwareSpecSupport.positive("frequencyMegaTransfersPerSecond", frequencyMegaTransfersPerSecond);
        HardwareSpecSupport.optionalPositive("latencyNanoseconds", latencyNanoseconds);
    }

    @Override
    public HardwarePerformanceKind kind() {
        return HardwarePerformanceKind.MEMORY;
    }
}
