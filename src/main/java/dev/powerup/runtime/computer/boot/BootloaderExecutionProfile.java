package dev.powerup.runtime.computer.boot;

import dev.powerup.runtime.computer.RuntimeHardwareProfile;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceQuota;
import dev.powerup.runtime.scheduler.SchedulerProfile;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Restricted execution profile for the guest bootloader. Hardened like the OS-2
 * firmware profile: the canonical constructor enforces the capability allowlist
 * ({@code SYSTEM}, {@code TIME} only), hard resource bounds, defensive copies,
 * and immutability. The host is the only authority that creates this profile.
 */
public record BootloaderExecutionProfile(UUID computerId, Set<Capability> allowedCapabilities,
                                         long maxMemoryBytes, long maxInstructionsPerTick,
                                         int maxTasks, long maxInstructions, String fingerprint) 
        implements RuntimeHardwareProfile {

    public static final long MAX_MEMORY_BYTES = 4_194_304L; // 4 MiB
    public static final long MAX_INSTRUCTIONS_PER_TICK = 100_000L;
    public static final int MAX_TASKS = 1;
    public static final long MAX_INSTRUCTIONS = 1_000_000L;

    private static final Set<Capability> BOOTLOADER_ALLOWLIST = Set.of(Capability.SYSTEM, Capability.TIME);

    public BootloaderExecutionProfile {
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(allowedCapabilities, "allowedCapabilities");
        Objects.requireNonNull(fingerprint, "fingerprint");
        for (Capability cap : allowedCapabilities) {
            Objects.requireNonNull(cap, "allowedCapabilities must not contain null");
            if (!BOOTLOADER_ALLOWLIST.contains(cap)) {
                throw new IllegalArgumentException("Bootloader profile cannot grant capability: " + cap);
            }
        }
        if (maxMemoryBytes <= 0 || maxMemoryBytes > MAX_MEMORY_BYTES) {
            throw new IllegalArgumentException("Bootloader memory must be positive and <= 4 MiB");
        }
        if (maxInstructionsPerTick <= 0 || maxInstructionsPerTick > MAX_INSTRUCTIONS_PER_TICK) {
            throw new IllegalArgumentException("Bootloader instructions/tick must be positive and <= 100,000");
        }
        if (maxTasks != MAX_TASKS) {
            throw new IllegalArgumentException("Bootloader must run as exactly one task");
        }
        if (maxInstructions <= 0 || maxInstructions > MAX_INSTRUCTIONS) {
            throw new IllegalArgumentException("Bootloader max instructions must be positive and <= 1,000,000");
        }
        allowedCapabilities = Set.copyOf(allowedCapabilities);
    }

    /** Creates the default restricted bootloader profile. Host-only factory. */
    public static BootloaderExecutionProfile createForComputer(UUID computerId, String fingerprint) {
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(fingerprint, "fingerprint");
        return new BootloaderExecutionProfile(computerId, BOOTLOADER_ALLOWLIST,
                MAX_MEMORY_BYTES, MAX_INSTRUCTIONS_PER_TICK, MAX_TASKS, MAX_INSTRUCTIONS, fingerprint);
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
                0,
                maxInstructionsPerTick,
                100
        );
    }

    @Override
    public SchedulerProfile toSchedulerProfile() {
        return new SchedulerProfile(
                maxTasks,
                maxTasks,
                1,
                16,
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
                64,
                maxInstructionsPerTick,
                4_096,
                0,
                0
        );
    }
}
