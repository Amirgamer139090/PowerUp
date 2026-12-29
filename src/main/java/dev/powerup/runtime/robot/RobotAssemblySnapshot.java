package dev.powerup.runtime.robot;

import dev.powerup.runtime.device.DeviceId;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record RobotAssemblySnapshot(String chassisId, List<String> moduleIds, List<String> toolIds,
                                    long energyStored, RobotAssemblyState state, int progress, String robotId,
                                    int durationTicks, long energyPerTick, String diagnostic) {
    public RobotAssemblySnapshot {
        Objects.requireNonNull(chassisId, "chassisId");
        Objects.requireNonNull(moduleIds, "moduleIds");
        Objects.requireNonNull(toolIds, "toolIds");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(robotId, "robotId");
        Objects.requireNonNull(diagnostic, "diagnostic");
        if (moduleIds.size() > 16 || toolIds.size() > 2 || energyStored < 0 || energyStored > 1_000_000
                || progress < 0 || progress > 100_000 || durationTicks < 1 || durationTicks > 100_000
                || energyPerTick < 0 || energyPerTick > 10_000 || diagnostic.length() > 256) {
            throw new IllegalArgumentException("Invalid robot assembly snapshot");
        }
        moduleIds = List.copyOf(moduleIds);
        toolIds = List.copyOf(toolIds);
        Set<String> unique = new HashSet<>();
        unique.addAll(moduleIds);
        unique.addAll(toolIds);
        if (unique.size() != moduleIds.size() + toolIds.size()) {
            throw new IllegalArgumentException("Duplicate robot assembly component");
        }
        if ((state == RobotAssemblyState.ASSEMBLING || state == RobotAssemblyState.PAUSED
                || state == RobotAssemblyState.COMPLETE) && !robotId.isEmpty()) {
            DeviceId.of(robotId);
        }
    }
}
