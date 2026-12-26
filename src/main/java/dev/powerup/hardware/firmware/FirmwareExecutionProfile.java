package dev.powerup.hardware.firmware;

import dev.powerup.runtime.computer.RuntimeHardwareProfile;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceQuota;
import dev.powerup.runtime.scheduler.SchedulerProfile;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Restricted execution profile for firmware (PIOS) guest programs.
 *
 * <p>This profile narrows the Stage 8 {@link dev.powerup.hardware.runtime.HardwareExecutionProfile}
 * resource model to a minimal, default-deny execution environment suitable for firmware.
 * It implements {@link RuntimeHardwareProfile} so firmware executes through the canonical
 * compiler → PBC → verifier → scheduler → VM pipeline without any parallel runtime.
 *
 * <p><b>Security invariants:</b>
 * <ul>
 *   <li>Default-deny: only explicitly allowed capabilities are granted</li>
 *   <li>Bounded memory: capped at 4 MiB (firmware does not need general-purpose RAM)</li>
 *   <li>Bounded instructions: capped at 100,000 per tick (Stage 8 ceiling)</li>
 *   <li>Single task: firmware runs as one boot-stage task</li>
 *   <li>No network, no storage, no energy, no robot, no sensor access by default</li>
 *   <li>Immutable after creation — a guest cannot expand its own profile</li>
 * </ul>
 */
public record FirmwareExecutionProfile(UUID computerId, Set<Capability> allowedCapabilities,
                                       long maxMemoryBytes, long maxInstructionsPerTick,
                                       int maxTasks, long maxInstructions, String fingerprint)
        implements RuntimeHardwareProfile {

    /** Maximum memory for firmware execution: 4 MiB. */
    public static final long DEFAULT_MAX_MEMORY_BYTES = 4_194_304L;

    /** Maximum instructions per tick (Stage 8 ceiling). */
    public static final long DEFAULT_MAX_INSTRUCTIONS_PER_TICK = 100_000L;

    /** Firmware runs as a single boot-stage task. */
    public static final int DEFAULT_MAX_TASKS = 1;

    /** Maximum total instructions for a firmware boot session. */
    public static final long DEFAULT_MAX_INSTRUCTIONS = 1_000_000L;

    /** Default capabilities granted to PIOS: SYSTEM and TIME only. */
    public static final Set<Capability> DEFAULT_CAPABILITIES = Set.of(Capability.SYSTEM, Capability.TIME);

    public FirmwareExecutionProfile {
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(allowedCapabilities, "allowedCapabilities");
        Objects.requireNonNull(fingerprint, "fingerprint");
        if (maxMemoryBytes <= 0 || maxMemoryBytes > DEFAULT_MAX_MEMORY_BYTES) {
            throw new IllegalArgumentException("Firmware memory must be positive and ≤ 4 MiB");
        }
        if (maxInstructionsPerTick <= 0 || maxInstructionsPerTick > DEFAULT_MAX_INSTRUCTIONS_PER_TICK) {
            throw new IllegalArgumentException("Firmware instructions/tick must be positive and ≤ 100,000");
        }
        if (maxTasks != DEFAULT_MAX_TASKS) {
            throw new IllegalArgumentException("Firmware must run as exactly one task");
        }
        if (maxInstructions <= 0) {
            throw new IllegalArgumentException("Firmware max instructions must be positive");
        }
        // Defensive copy: immutable after creation
        allowedCapabilities = EnumSet.copyOf(allowedCapabilities);
    }

    /**
     * Creates a default firmware execution profile for a computer.
     * The host is the root of trust — only the host derives the fingerprint.
     */
    public static FirmwareExecutionProfile create(UUID computerId, String fingerprint) {
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(fingerprint, "fingerprint");
        return new FirmwareExecutionProfile(
                computerId,
                DEFAULT_CAPABILITIES,
                DEFAULT_MAX_MEMORY_BYTES,
                DEFAULT_MAX_INSTRUCTIONS_PER_TICK,
                DEFAULT_MAX_TASKS,
                DEFAULT_MAX_INSTRUCTIONS,
                fingerprint
        );
    }

    /**
     * Creates a firmware execution profile with explicit capabilities.
     * The host is the root of trust — only the host can grant capabilities.
     */
    public static FirmwareExecutionProfile create(UUID computerId, Set<Capability> capabilities,
                                                   String fingerprint) {
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(capabilities, "capabilities");
        Objects.requireNonNull(fingerprint, "fingerprint");
        return new FirmwareExecutionProfile(
                computerId,
                capabilities,
                DEFAULT_MAX_MEMORY_BYTES,
                DEFAULT_MAX_INSTRUCTIONS_PER_TICK,
                DEFAULT_MAX_TASKS,
                DEFAULT_MAX_INSTRUCTIONS,
                fingerprint
        );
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
                0,         // maxWaitingTasks — firmware has no waits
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
        // Firmware gets minimal device quota — no storage, no network
        return new DeviceQuota(
                64,            // maxOperations
                maxInstructionsPerTick, // maxWork
                4_096,         // maxPayloadBytes — small payloads only
                0,             // maxMessages — no IPC
                0              // maxStorageBytes — no storage access
        );
    }
}
