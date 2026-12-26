package dev.powerup.runtime.computer;

import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceQuota;
import dev.powerup.runtime.device.DeviceResourceProfile;
import dev.powerup.runtime.scheduler.SchedulerProfile;
import dev.powerup.runtime.storage.PersistentDataProfile;
import dev.powerup.runtime.storage.StorageProfile;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

public record ComputerHardwareProfile(long cpuInstructionBudget, long ramCapacityBytes, long storageCapacityBytes,
                                      int maxActiveTasks, int schedulerQuantumInstructions, long maxInstructionsPerTick,
                                      long energyCapacity, long maxEnergyTransfer, Set<Capability> supportedCapabilities)
        implements RuntimeHardwareProfile {
    private static final Set<Capability> COMPUTER_CAPABILITIES = EnumSet.of(Capability.SYSTEM, Capability.TIME,
            Capability.ENERGY, Capability.MACHINE, Capability.STORAGE, Capability.NETWORK, Capability.SENSOR);

    public ComputerHardwareProfile {
        if (cpuInstructionBudget <= 0 || cpuInstructionBudget > 1_000_000_000L
                || ramCapacityBytes <= 0 || ramCapacityBytes > 268_435_456L
                || storageCapacityBytes <= 0 || storageCapacityBytes > 16_777_216L
                || maxActiveTasks <= 0 || maxActiveTasks > 64
                || schedulerQuantumInstructions <= 0 || schedulerQuantumInstructions > 100_000
                || maxInstructionsPerTick < 2 || maxInstructionsPerTick > 100_000
                || cpuInstructionBudget < maxInstructionsPerTick
                || schedulerQuantumInstructions > maxInstructionsPerTick
                || energyCapacity < 0 || energyCapacity > Integer.MAX_VALUE
                || maxEnergyTransfer < 0 || maxEnergyTransfer > energyCapacity) {
            throw new IllegalArgumentException("Invalid computer hardware limits");
        }
        Objects.requireNonNull(supportedCapabilities, "supportedCapabilities");
        EnumSet<Capability> capabilities = supportedCapabilities.isEmpty() ? EnumSet.noneOf(Capability.class)
                : EnumSet.copyOf(supportedCapabilities);
        if (!COMPUTER_CAPABILITIES.containsAll(capabilities)) {
            throw new IllegalArgumentException("Computer hardware exposes an unsupported capability");
        }
        supportedCapabilities = Collections.unmodifiableSet(capabilities);
    }

    public static ComputerHardwareProfile defaults() {
        return new ComputerHardwareProfile(100_000, 4_194_304, 1_048_576, 4, 100, 10_000,
                10_000, 1_000, Set.of(Capability.SYSTEM, Capability.TIME, Capability.ENERGY, Capability.MACHINE,
                        Capability.STORAGE, Capability.NETWORK, Capability.SENSOR));
    }

    public VmExecutionProfile toVmExecutionProfile() {
        VmExecutionProfile base = VmExecutionProfile.defaults();
        return new VmExecutionProfile(base.verificationProfile(), cpuInstructionBudget, base.maxCallDepth(),
                base.maxOperandStack(), ramCapacityBytes, base.maxCollectionElements(), base.maxCallArguments());
    }

    public SchedulerProfile toSchedulerProfile() {
        return new SchedulerProfile(maxActiveTasks, maxActiveTasks, maxActiveTasks, 1_024,
                schedulerQuantumInstructions, maxInstructionsPerTick, maxInstructionsPerTick + 1,
                ramCapacityBytes, Long.MAX_VALUE - 1);
    }

    public DeviceQuota toDeviceQuota() {
        DeviceQuota base = DeviceQuota.defaults();
        return new DeviceQuota(base.maxOperations(), cpuInstructionBudget,
                Math.min(base.maxPayloadBytes(), ramCapacityBytes), base.maxMessages(), storageCapacityBytes);
    }

    public DeviceResourceProfile toDeviceResourceProfile() {
        DeviceResourceProfile base = DeviceResourceProfile.defaults();
        return new DeviceResourceProfile(Math.min(base.maxPayloadBytes(), ramCapacityBytes), base.maxMessages(),
                storageCapacityBytes);
    }

    public StorageProfile toStorageProfile() {
        StorageProfile base = StorageProfile.defaults();
        return new StorageProfile(Math.min(base.maxRecordBytes(), storageCapacityBytes),
                Math.min(base.maxCheckpointBytes(), storageCapacityBytes), base.maxMetadataBytes(),
                Math.min(base.maxReadBytes(), storageCapacityBytes), Math.min(base.maxWriteBytes(), storageCapacityBytes),
                storageCapacityBytes, base.maxListRecords(), base.maxRecords());
    }

    public PersistentDataProfile toPersistentDataProfile() {
        PersistentDataProfile base = PersistentDataProfile.defaults();
        return new PersistentDataProfile(Math.min(base.maxBytes(), storageCapacityBytes), base.maxObjects(),
                base.maxCollectionItems(), Math.min(base.maxStringBytes(), storageCapacityBytes),
                Math.min(base.maxMemoryBytes(), ramCapacityBytes), base.maxCollectionElements(), base.maxGraphWork());
    }
}
