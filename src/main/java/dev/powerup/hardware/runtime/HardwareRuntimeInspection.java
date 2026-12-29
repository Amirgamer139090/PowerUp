package dev.powerup.hardware.runtime;

import java.util.Objects;
import java.util.UUID;

public record HardwareRuntimeInspection(UUID computerId, HardwareExecutionState state, String diagnostic,
                                        HardwareExecutionProfile profile, long memoryUsageBytes, int activeTasks,
                                        boolean powerAvailable, int throttlePercent, long storageIoNanoseconds,
                                        int storageBackpressurePercent) {
    public HardwareRuntimeInspection {
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(diagnostic, "diagnostic");
        Objects.requireNonNull(profile, "profile");
    }
}
