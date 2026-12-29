package dev.powerup.runtime.robot;

import dev.powerup.runtime.device.DeviceId;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record RobotHardwareSnapshot(String id, String chassisId, List<String> moduleIds, long energyStored,
                                    long energyCapacity, long maxEnergyInput, long maxEnergyOutput,
                                    int durability, int maxDurability, int hardwareVersion) {
    public RobotHardwareSnapshot {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(chassisId, "chassisId");
        Objects.requireNonNull(moduleIds, "moduleIds");
        DeviceId.of(id);
        if (chassisId.isBlank() || chassisId.length() > 64 || moduleIds.size() > 16 || hardwareVersion != 1
                || energyStored < 0 || energyCapacity < 0 || energyStored > energyCapacity || energyCapacity > 1_000_000
                || maxEnergyInput < 0 || maxEnergyInput > energyCapacity || maxEnergyOutput < 0
                || maxEnergyOutput > energyCapacity || durability < 0 || maxDurability < 1
                || durability > maxDurability || maxDurability > 1_000_000) {
            throw new IllegalArgumentException("Invalid robot hardware snapshot");
        }
        moduleIds = List.copyOf(moduleIds);
        Set<String> unique = new HashSet<>(moduleIds);
        if (unique.size() != moduleIds.size()) {
            throw new IllegalArgumentException("Duplicate robot module in snapshot");
        }
        for (String moduleId : moduleIds) {
            if (moduleId == null || moduleId.isBlank() || moduleId.length() > 64) {
                throw new IllegalArgumentException("Invalid robot module identifier");
            }
        }
    }
}
