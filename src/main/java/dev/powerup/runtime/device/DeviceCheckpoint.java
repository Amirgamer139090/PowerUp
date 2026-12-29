package dev.powerup.runtime.device;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

public record DeviceCheckpoint(long taskId, ProgramId programId, DeviceId deviceId, ApiVersion apiVersion,
                               Set<Capability> capabilities, long schedulerTime, DeviceUsage usage,
                               byte[] schedulerCheckpoint, boolean pendingOperation) {
    public DeviceCheckpoint {
        Objects.requireNonNull(programId, "programId");
        Objects.requireNonNull(deviceId, "deviceId");
        Objects.requireNonNull(apiVersion, "apiVersion");
        Objects.requireNonNull(capabilities, "capabilities");
        Objects.requireNonNull(usage, "usage");
        Objects.requireNonNull(schedulerCheckpoint, "schedulerCheckpoint");
        if (taskId <= 0 || schedulerTime < 0) {
            throw new IllegalArgumentException("Invalid device checkpoint metadata");
        }
        EnumSet<Capability> copy = capabilities.isEmpty() ? EnumSet.noneOf(Capability.class)
                : EnumSet.copyOf(capabilities);
        capabilities = Collections.unmodifiableSet(copy);
        schedulerCheckpoint = schedulerCheckpoint.clone();
    }

    @Override
    public byte[] schedulerCheckpoint() {
        return schedulerCheckpoint.clone();
    }
}
