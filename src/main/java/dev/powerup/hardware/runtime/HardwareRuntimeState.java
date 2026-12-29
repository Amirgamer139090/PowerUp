package dev.powerup.hardware.runtime;

import java.util.List;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.UUID;

public record HardwareRuntimeState(UUID computerId, String profileFingerprint, HardwareExecutionState state,
                                   OptionalDouble batteryChargeWattHours, long tickCount, List<String> programIds) {
    public HardwareRuntimeState {
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(profileFingerprint, "profileFingerprint");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(batteryChargeWattHours, "batteryChargeWattHours");
        Objects.requireNonNull(programIds, "programIds");
        if (tickCount < 0 || programIds.size() > 64) {
            throw new IllegalArgumentException("Invalid hardware runtime state bounds");
        }
        programIds = List.copyOf(programIds);
    }
}
