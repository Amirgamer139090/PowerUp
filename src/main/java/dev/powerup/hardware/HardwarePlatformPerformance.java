package dev.powerup.hardware;

public record HardwarePlatformPerformance(int expansionSlots, int driveBays, int memorySlots,
                                          long maximumMemoryBytes, double maximumPowerWatts)
        implements HardwarePerformanceSpec {
    public HardwarePlatformPerformance {
        if (expansionSlots < 0 || expansionSlots > 1_000_000 || driveBays < 0 || driveBays > 1_000_000
                || memorySlots < 0 || memorySlots > 1_000_000 || maximumMemoryBytes < 0
                || maximumMemoryBytes > 1_000_000_000_000L) {
            throw new IllegalArgumentException("Invalid platform capacity or slot count");
        }
        HardwareSpecSupport.nonNegative("maximumPowerWatts", maximumPowerWatts);
        if (maximumPowerWatts > 1_000_000) {
            throw new IllegalArgumentException("Platform power rating exceeds the supported limit");
        }
    }

    @Override
    public HardwarePerformanceKind kind() {
        return HardwarePerformanceKind.PLATFORM;
    }
}
