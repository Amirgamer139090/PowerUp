package dev.powerup.runtime.computer.kernel;

import dev.powerup.runtime.computer.RuntimeHardwareProfile;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceQuota;
import dev.powerup.runtime.scheduler.SchedulerProfile;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Minimum host-authorized kernel execution profile. Immutable and default-deny:
 * the canonical constructor enforces the capability allowlist, hard upper bounds
 * on memory, tasks, and instructions, and immutability. The kernel's authority is
 * narrower than the host; no capability is inherited from firmware or bootloader
 * stages and none can be self-granted.
 */
public record KernelExecutionProfile(UUID computerId, Set<Capability> allowedCapabilities,
                                     long maxMemoryBytes, long maxInstructionsPerTick,
                                     int maxTasks, long maxInstructions, String fingerprint) 
        implements RuntimeHardwareProfile {

    /** Maximum logical computer RAM frozen by ADR-G / HardwareExecutionProfile. */
    public static final long MAX_COMPUTER_RAM_BYTES = 268_435_456L;
    public static final long MAX_MEMORY_BYTES = 67_108_864L; // 64 MiB kernel profile cap
    public static final long MAX_INSTRUCTIONS_PER_TICK = 100_000L;
    public static final int MAX_TASKS = 64; // kernel + bounded process tasks
    public static final long MAX_INSTRUCTIONS = 10_000_000L;

    private static final Set<Capability> KERNEL_ALLOWLIST = Set.of(Capability.SYSTEM, Capability.TIME);

    public KernelExecutionProfile {
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(allowedCapabilities, "allowedCapabilities");
        Objects.requireNonNull(fingerprint, "fingerprint");
        for (Capability cap : allowedCapabilities) {
            Objects.requireNonNull(cap, "allowedCapabilities must not contain null");
            if (!KERNEL_ALLOWLIST.contains(cap)) {
                throw new IllegalArgumentException("Kernel profile cannot grant capability: " + cap);
            }
        }
        if (maxMemoryBytes <= 0 || maxMemoryBytes > MAX_MEMORY_BYTES || maxMemoryBytes > MAX_COMPUTER_RAM_BYTES) {
            throw new IllegalArgumentException("Kernel memory out of bounds");
        }
        if (maxInstructionsPerTick <= 0 || maxInstructionsPerTick > MAX_INSTRUCTIONS_PER_TICK) {
            throw new IllegalArgumentException("Kernel instructions/tick out of bounds");
        }
        if (maxTasks <= 0 || maxTasks > MAX_TASKS) {
            throw new IllegalArgumentException("Kernel task count out of bounds");
        }
        if (maxInstructions <= 0 || maxInstructions > MAX_INSTRUCTIONS) {
            throw new IllegalArgumentException("Kernel max instructions out of bounds");
        }
        allowedCapabilities = Set.copyOf(allowedCapabilities);
    }

    /** Creates the default restricted kernel profile. Host-only factory. */
    public static KernelExecutionProfile createForComputer(UUID computerId, String fingerprint) {
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(fingerprint, "fingerprint");
        return new KernelExecutionProfile(computerId, KERNEL_ALLOWLIST, MAX_MEMORY_BYTES,
                MAX_INSTRUCTIONS_PER_TICK, MAX_TASKS, MAX_INSTRUCTIONS, fingerprint);
    }

    @Override
    public Set<Capability> supportedCapabilities() {
        return allowedCapabilities;
    }

    @Override
    public VmExecutionProfile toVmExecutionProfile() {
        VmExecutionProfile base = VmExecutionProfile.defaults();
        return new VmExecutionProfile(
                base.verificationProfile(),
                maxInstructions,
                base.maxCallDepth(),
                base.maxOperandStack(),
                maxMemoryBytes,
                base.maxCollectionElements(),
                base.maxCallArguments(),
                maxTasks,
                maxTasks,
                maxTasks,
                8,
                maxInstructionsPerTick,
                100
        );
    }

    /**
     * Builds a default-deny per-process VM profile derived from this kernel profile
     * with explicit per-process memory and instruction budgets. Process tasks
     * receive no capabilities.
     */
    public VmExecutionProfile toProcessVmProfile(long maxMemoryBytes, long maxInstructions) {
        VmExecutionProfile base = toVmExecutionProfile();
        return new VmExecutionProfile(
                base.verificationProfile(),
                maxInstructions,
                base.maxCallDepth(),
                base.maxOperandStack(),
                maxMemoryBytes,
                base.maxCollectionElements(),
                base.maxCallArguments(),
                1,
                1,
                1,
                0,
                maxInstructions,
                100
        );
    }

    @Override
    public SchedulerProfile toSchedulerProfile() {
        return new SchedulerProfile(
                maxTasks,
                maxTasks,
                8,
                256,
                100,
                maxInstructionsPerTick,
                maxInstructionsPerTick * 10,
                maxMemoryBytes,
                Long.MAX_VALUE - 1
        );
    }

    @Override
    public DeviceQuota toDeviceQuota() {
        return new DeviceQuota(
                256,
                maxInstructionsPerTick,
                16_384,
                0,
                0
        );
    }
}
