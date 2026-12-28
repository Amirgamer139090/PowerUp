package dev.powerup.hardware.firmware;

import dev.powerup.runtime.computer.RuntimeHardwareProfile;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceQuota;
import dev.powerup.runtime.scheduler.SchedulerProfile;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Restricted execution profile for firmware (PIOS) guest programs.
 *
 * <p>This profile narrows the Stage 8 hardware execution/resource model to a minimal,
 * default-deny execution environment suitable for firmware. It implements
 * {@link RuntimeHardwareProfile} so firmware executes through the canonical
 * compiler → PBC → verifier → scheduler → VM pipeline.
 *
 * <p><b>Security invariants (enforced in the canonical constructor):</b>
 * <ul>
 *   <li>Only SYSTEM and TIME capabilities are allowed — any other capability is rejected</li>
 *   <li>Bounded memory: 4 MiB maximum</li>
 *   <li>Bounded instructions: 100,000/tick, 1,000,000/session</li>
 *   <li>Single task: firmware runs as one boot-stage task</li>
 *   <li>Zero storage quota, zero message quota</li>
 *   <li>Fully immutable — no mutable references escape</li>
 * </ul>
 *
 * <p>The host is the sole authority that creates this profile. The canonical
 * constructor rejects any capability outside the approved firmware allowlist,
 * so no construction path can create a profile with unauthorized capabilities.
 */
public record FirmwareExecutionProfile(UUID computerId, Set<Capability> allowedCapabilities,
                                       long maxMemoryBytes, long maxInstructionsPerTick,
                                       int maxTasks, long maxInstructions, String fingerprint)
        implements RuntimeHardwareProfile {

    /** Maximum memory for firmware execution: 4 MiB. */
    public static final long MAX_MEMORY_BYTES = 4_194_304L;

    /** Maximum instructions per tick (Stage 8 ceiling). */
    public static final long MAX_INSTRUCTIONS_PER_TICK = 100_000L;

    /** Firmware runs as a single boot-stage task. */
    public static final int MAX_TASKS = 1;

    /** Maximum total instructions for a firmware boot session. */
    public static final long MAX_INSTRUCTIONS = 1_000_000L;

    /** The only capabilities approved for firmware execution. */
    private static final Set<Capability> FIRMWARE_ALLOWLIST =
            Set.of(Capability.SYSTEM, Capability.TIME);

    public FirmwareExecutionProfile {
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(allowedCapabilities, "allowedCapabilities");
        Objects.requireNonNull(fingerprint, "fingerprint");

        // Enforce capability allowlist — reject null or unauthorized capabilities
        for (Capability cap : allowedCapabilities) {
            Objects.requireNonNull(cap, "allowedCapabilities must not contain null");
            if (!FIRMWARE_ALLOWLIST.contains(cap)) {
                throw new IllegalArgumentException(
                        "Firmware profile cannot grant capability: " + cap);
            }
        }

        // Enforce hard resource limits — no caller can increase these
        if (maxMemoryBytes <= 0 || maxMemoryBytes > MAX_MEMORY_BYTES) {
            throw new IllegalArgumentException("Firmware memory must be positive and ≤ 4 MiB");
        }
        if (maxInstructionsPerTick <= 0 || maxInstructionsPerTick > MAX_INSTRUCTIONS_PER_TICK) {
            throw new IllegalArgumentException("Firmware instructions/tick must be positive and ≤ 100,000");
        }
        if (maxTasks != MAX_TASKS) {
            throw new IllegalArgumentException("Firmware must run as exactly one task");
        }
        if (maxInstructions <= 0 || maxInstructions > MAX_INSTRUCTIONS) {
            throw new IllegalArgumentException("Firmware max instructions must be positive and ≤ 1,000,000");
        }

        // Defensive copy with immutable wrapper — no mutable reference escapes
        allowedCapabilities = Set.copyOf(allowedCapabilities);
    }

    /**
     * Creates the default firmware execution profile for a computer.
     * Package-private: only host-side code in this package can create profiles.
     * The host is the root of trust.
     */
    static FirmwareExecutionProfile createForComputer(UUID computerId, String fingerprint) {
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(fingerprint, "fingerprint");
        return new FirmwareExecutionProfile(
                computerId,
                FIRMWARE_ALLOWLIST,
                MAX_MEMORY_BYTES,
                MAX_INSTRUCTIONS_PER_TICK,
                MAX_TASKS,
                MAX_INSTRUCTIONS,
                fingerprint
        );
    }

    @Override
    public Set<Capability> supportedCapabilities() {
        return allowedCapabilities; // Already immutable via Set.copyOf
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
                maxTasks,  // maxSuspendedTasks
                maxTasks,  // maxRunnableTasks
                0,         // maxTaskWaiters — firmware has no async waits
                maxInstructionsPerTick,
                100        // instructionsPerQuantum
        );
    }

    @Override
    public SchedulerProfile toSchedulerProfile() {
        return new SchedulerProfile(
                maxTasks,
                maxTasks,
                1,         // maxWaitingTasks — must be > 0 per SchedulerProfile contract
                16,        // maxTaskRecords
                100,       // instructionsPerQuantum
                maxInstructionsPerTick,
                maxInstructionsPerTick * 10,
                maxMemoryBytes,
                Long.MAX_VALUE - 1
        );
    }

    @Override
    public DeviceQuota toDeviceQuota() {
        // Firmware gets minimal device quota — no storage, no network, no IPC
        return new DeviceQuota(
                64,            // maxOperations
                maxInstructionsPerTick, // maxWork
                4_096,         // maxPayloadBytes — small payloads only
                0,             // maxMessages — no IPC
                0              // maxStorageBytes — no storage access
        );
    }
}
