package dev.powerup.hardware;

import java.util.Objects;
import java.util.OptionalDouble;

public record HardwareConnectivityPerformance(OptionalDouble networkMegabitsPerSecond, int audioChannels,
                                              OptionalDouble wirelessRangeMeters, int maxConcurrentConnections)
        implements HardwarePerformanceSpec {
    public HardwareConnectivityPerformance {
        Objects.requireNonNull(networkMegabitsPerSecond, "networkMegabitsPerSecond");
        Objects.requireNonNull(wirelessRangeMeters, "wirelessRangeMeters");
        HardwareSpecSupport.optionalNonNegative("networkMegabitsPerSecond", networkMegabitsPerSecond);
        HardwareSpecSupport.optionalNonNegative("wirelessRangeMeters", wirelessRangeMeters);
        if (audioChannels < 0 || audioChannels > 1_000_000 || maxConcurrentConnections < 0
                || maxConcurrentConnections > 1_000_000) {
            throw new IllegalArgumentException("Invalid connectivity limits");
        }
    }

    @Override
    public HardwarePerformanceKind kind() {
        return HardwarePerformanceKind.CONNECTIVITY;
    }
}
