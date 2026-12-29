package dev.powerup.hardware;

import java.util.Objects;
import java.util.OptionalDouble;

public record HardwareProcessingPerformance(int cores, int threads, double baseClockMegahertz,
                                            OptionalDouble boostClockMegahertz, long cacheBytes,
                                            OptionalDouble latencyNanoseconds,
                                            OptionalDouble throughputMegainstructionsPerSecond)
        implements HardwarePerformanceSpec {
    public HardwareProcessingPerformance {
        Objects.requireNonNull(boostClockMegahertz, "boostClockMegahertz");
        Objects.requireNonNull(latencyNanoseconds, "latencyNanoseconds");
        Objects.requireNonNull(throughputMegainstructionsPerSecond, "throughputMegainstructionsPerSecond");
        if (cores < 1 || cores > 1_000_000 || threads < cores || threads > 1_000_000) {
            throw new IllegalArgumentException("Invalid processor core or thread count");
        }
        HardwareSpecSupport.positive("baseClockMegahertz", baseClockMegahertz);
        HardwareSpecSupport.optionalPositive("boostClockMegahertz", boostClockMegahertz);
        HardwareSpecSupport.optionalPositive("latencyNanoseconds", latencyNanoseconds);
        HardwareSpecSupport.optionalPositive("throughputMegainstructionsPerSecond", throughputMegainstructionsPerSecond);
        if (cacheBytes < 0 || cacheBytes > 1_000_000_000L || boostClockMegahertz.isPresent()
                && boostClockMegahertz.getAsDouble() < baseClockMegahertz) {
            throw new IllegalArgumentException("Invalid processor cache or clock relationship");
        }
    }

    @Override
    public HardwarePerformanceKind kind() {
        return HardwarePerformanceKind.PROCESSING;
    }
}
