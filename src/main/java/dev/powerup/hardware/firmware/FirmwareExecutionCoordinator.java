package dev.powerup.hardware.firmware;

import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.SchedulerCycleResult;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmExecutionResult;
import dev.powerup.runtime.vm.VmExecutionStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Host-side firmware execution coordinator.
 *
 * <p>Manages the firmware lifecycle through the canonical Scheduler and VM:
 * <ul>
 *   <li>Resolves computer, motherboard, and active firmware installation</li>
 *   <li>Verifies binding, integrity, format, version, compatibility</li>
 *   <li>Constructs a restricted {@link FirmwareExecutionProfile}</li>
 *   <li>Registers firmware session with the canonical {@link Scheduler}</li>
 *   <li>Advances sessions through bounded tick cycles (non-blocking)</li>
 *   <li>Handles completion, failure, termination, resource exhaustion</li>
 *   <li>Prevents duplicate concurrent sessions per computer (atomic putIfAbsent)</li>
 * </ul>
 *
 * <p><b>Non-blocking lifecycle:</b>
 * <ul>
 *   <li>{@link #startFirmware} registers a session and returns immediately</li>
 *   <li>{@link #tickFirmware} advances active sessions by bounded cycles per tick</li>
 *   <li>{@link #terminateFirmware} cancels an active session at any time</li>
 *   <li>{@link #shutdown} cleans up all sessions on server shutdown</li>
 * </ul>
 *
 * <p>Each session owns a canonical {@link Scheduler} instance. Terminal sessions are
 * removed from the active registry and their final state is retained in a bounded
 * last-state registry so the host can inspect the final result after cleanup.
 * Scheduler task records are never force-removed while non-terminal: cancellation is
 * requested through {@link Scheduler#cancel(long)} and the per-session scheduler is
 * discarded with the session.
 *
 * <p>The host remains the root of trust. Guest assertions are never authoritative.
 */
public final class FirmwareExecutionCoordinator {
    /** Guest PIOS status code: firmware initialized successfully. */
    private static final int GUEST_STATUS_READY = 0;
    /** Guest PIOS status code: firmware incompatible with the hardware. */
    private static final int GUEST_STATUS_INCOMPATIBLE = 1;

    private final FirmwareStorageManager storageManager;
    private final ConcurrentHashMap<UUID, FirmwareSession> activeSessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, FirmwareSessionState> finalStates = new ConcurrentHashMap<>();

    public FirmwareExecutionCoordinator(FirmwareStorageManager storageManager) {
        this.storageManager = Objects.requireNonNull(storageManager, "storageManager");
    }

    /**
     * Starts firmware execution for a computer.
     *
     * <p>Validates firmware, constructs the restricted profile, registers the
     * canonical Scheduler task, and atomically registers the session.
     * Returns immediately without executing the firmware to completion.
     *
     * @param computer The desktop computer to boot
     * @param requesterId The requesting user's UUID (must be the owner)
     * @return The startup result (REGISTERED on success, or failure status)
     */
    public FirmwareStartupResult startFirmware(DesktopComputer computer, UUID requesterId) {
        Objects.requireNonNull(computer, "computer");
        Objects.requireNonNull(requesterId, "requesterId");

        UUID computerId = computer.id();

        // Atomic duplicate check — reserve the session slot
        FirmwareSession placeholder = new FirmwareSession(computerId, null, -1, null);
        if (activeSessions.putIfAbsent(computerId, placeholder) != null) {
            return FirmwareStartupResult.failure(
                    FirmwareStartupStatus.FAILED,
                    "DUPLICATE_SESSION",
                    "A firmware session is already active for this computer",
                    List.of(FirmwareDiagnostic.of("DUPLICATE_SESSION", "Session already active"))
            );
        }

        try {
            // Step 1: Resolve firmware storage and verify binding
            FirmwareStorage storage = storageManager.open(computer, requesterId);
            FirmwareStorageInspection inspection = storage.inspect(requesterId);

            // Step 2: Resolve the active primary firmware image
            Optional<FirmwareImageId> activePrimary = inspection.activePrimary();
            if (activePrimary.isEmpty()) {
                activeSessions.remove(computerId, placeholder);
                return FirmwareStartupResult.failure(
                        FirmwareStartupStatus.NO_FIRMWARE,
                        "NO_ACTIVE_FIRMWARE",
                        "No active primary firmware image is installed",
                        inspection.diagnostics()
                );
            }

            FirmwareImageId imageId = activePrimary.orElseThrow();
            Optional<FirmwareImageInspection> imageInspection = inspection.images().stream()
                    .filter(img -> img.installation().imageId().equals(imageId))
                    .findFirst();
            if (imageInspection.isEmpty()
                    || imageInspection.get().integrityStatus() != FirmwareIntegrityStatus.VERIFIED) {
                activeSessions.remove(computerId, placeholder);
                return FirmwareStartupResult.failure(
                        FirmwareStartupStatus.FAILED,
                        "FIRMWARE_CORRUPT",
                        "The active firmware image is missing or corrupt",
                        imageInspection.map(FirmwareImageInspection::diagnostics).orElse(List.of())
                );
            }

            // Step 3: Get image metadata and verify format/version
            FirmwareImageMetadata metadata = imageInspection.get().metadata().orElseThrow();
            if (metadata.formatVersion() != FirmwareLimits.FORMAT_VERSION) {
                activeSessions.remove(computerId, placeholder);
                return FirmwareStartupResult.failure(
                        FirmwareStartupStatus.FAILED,
                        "UNSUPPORTED_FORMAT",
                        "Unsupported firmware format version: " + metadata.formatVersion(),
                        List.of(FirmwareDiagnostic.of("UNSUPPORTED_FORMAT",
                                "Format version " + metadata.formatVersion() + " is not supported"))
                );
            }

            // Step 4: Verify compatibility with actual hardware
            byte[] imageContent = storage.readImage(imageId, requesterId);
            FirmwareImage image = FirmwareImage.create(
                    metadata.id(), metadata.family(), metadata.version(), metadata.formatVersion(),
                    metadata.role(), metadata.compatibility(), imageContent);
            FirmwareCompatibilityResult compatibility = FirmwareCompatibility.evaluate(image, computer);
            if (compatibility.status() != FirmwareCompatibilityStatus.COMPATIBLE) {
                activeSessions.remove(computerId, placeholder);
                FirmwareStartupStatus status = compatibility.status() == FirmwareCompatibilityStatus.INCOMPATIBLE
                        ? FirmwareStartupStatus.INCOMPATIBLE
                        : FirmwareStartupStatus.FAILED;
                String code = compatibility.status() == FirmwareCompatibilityStatus.INCOMPATIBLE
                        ? "INCOMPATIBLE_FIRMWARE" : "INSUFFICIENT_INFORMATION";
                return FirmwareStartupResult.failure(
                        status,
                        code,
                        "Firmware compatibility check failed: " + compatibility.status(),
                        compatibility.diagnostics()
                );
            }

            // Step 5: Decode and verify the PBC module
            PbcModule module = decodeAndVerifyPbc(imageContent);

            // Step 6: Construct the restricted execution profile
            String fingerprint = computeFingerprint(computer);
            FirmwareExecutionProfile profile = FirmwareExecutionProfile.createForComputer(
                    computerId,
                    fingerprint
            );

            // Step 7: Build hardware context and scalar arguments for the guest
            FirmwareHardwareContext hwContext = FirmwareHardwareContext.fromDesktop(computer);
            if (!hwContext.supported()) {
                activeSessions.remove(computerId, placeholder);
                return FirmwareStartupResult.failure(
                        FirmwareStartupStatus.FAILED,
                        "UNSUPPORTED_PLATFORM",
                        "The platform does not have an authoritative firmware hardware adapter",
                        List.of(FirmwareDiagnostic.of("UNSUPPORTED_PLATFORM",
                                "Platform family is not supported for firmware execution"))
                );
            }

            ValueRuntime runtime = new ValueRuntime(new ResourceAccounting(1_000_000));
            List<Value> args = createFirmwareArgs(runtime, hwContext);

            // Step 8: Create canonical Scheduler and register the firmware session
            VmExecutionProfile vmProfile = profile.toVmExecutionProfile();
            Scheduler scheduler = new Scheduler(profile.toSchedulerProfile());
            TaskSnapshot registered = scheduler.register(
                    module, vmProfile, "firmware_main", args);

            if (registered.status() == TaskStatus.FAILED) {
                activeSessions.remove(computerId, placeholder);
                return FirmwareStartupResult.failure(
                        FirmwareStartupStatus.FAILED,
                        "SESSION_CREATION_FAILED",
                        "Could not create firmware VM session",
                        registered.diagnostics().stream()
                                .map(d -> FirmwareDiagnostic.of(d.code(), d.message()))
                                .toList()
                );
            }

            long taskId = registered.taskId();
            FirmwareSession session = new FirmwareSession(computerId, scheduler, taskId, profile);

            // Atomically replace placeholder with the real session
            if (!activeSessions.replace(computerId, placeholder, session)) {
                // A concurrent termination removed the placeholder — cancel the
                // freshly registered task; the per-session scheduler is discarded.
                scheduler.cancel(taskId);
                return FirmwareStartupResult.failure(
                        FirmwareStartupStatus.TERMINATED,
                        "SESSION_SUPERSEDED",
                        "The session was terminated during startup",
                        List.of()
                );
            }

            finalStates.remove(computerId);
            return FirmwareStartupResult.registered(0, 0);
        } catch (FirmwareException e) {
            activeSessions.remove(computerId, placeholder);
            return FirmwareStartupResult.failure(
                    FirmwareStartupStatus.FAILED,
                    e.code(),
                    e.getMessage(),
                    e.diagnostics()
            );
        } catch (RuntimeException e) {
            activeSessions.remove(computerId, placeholder);
            return FirmwareStartupResult.failure(
                    FirmwareStartupStatus.FAILED,
                    "RUNTIME_ERROR",
                    "Firmware execution failed: " + e.getMessage(),
                    List.of(FirmwareDiagnostic.of("RUNTIME_ERROR", e.getMessage()))
            );
        }
    }

    /**
     * Advances all active firmware sessions by one bounded tick.
     *
     * <p>Each session executes at most one scheduler cycle with a bounded
     * instruction budget. Terminal sessions are cleaned up and their final
     * states are recorded for host inspection.
     *
     * <p>Called from the NeoForge server tick event.
     */
    public void tickFirmware() {
        for (FirmwareSession session : activeSessions.values()) {
            if (session.scheduler == null) continue; // Placeholder
            tickSession(session);
        }
    }

    /**
     * Advances a single firmware session by one bounded scheduler cycle.
     * Synchronized on the session so termination and tick advancement cannot
     * interleave scheduler operations on the same session.
     */
    private void tickSession(FirmwareSession session) {
        synchronized (session) {
            Scheduler scheduler = session.scheduler;
            try {
                TaskSnapshot snapshot = scheduler.task(session.taskId);
                if (isTerminal(snapshot.status())) {
                    completeSession(session, snapshot);
                    return;
                }

                VmExecutionProfile vmProfile = session.profile.toVmExecutionProfile();
                scheduler.advanceCycle(Math.min(vmProfile.maxInstructionsPerTask(), 100_000));

                TaskSnapshot afterSnapshot = scheduler.task(session.taskId);
                if (isTerminal(afterSnapshot.status())) {
                    completeSession(session, afterSnapshot);
                }
            } catch (RuntimeException e) {
                activeSessions.remove(session.computerId, session);
                finalStates.put(session.computerId, new FirmwareSessionState(
                        session.computerId, FirmwareStartupStatus.FAILED, Optional.empty(), 0));
            }
        }
    }

    /**
     * Removes a terminal session from the active registry and records its
     * final state. The value-specific remove guarantees cleanup cannot remove
     * a newer session registered for the same computer.
     */
    private void completeSession(FirmwareSession session, TaskSnapshot snapshot) {
        activeSessions.remove(session.computerId, session);
        finalStates.put(session.computerId, new FirmwareSessionState(
                session.computerId, mapTerminalStatus(snapshot),
                snapshot.result(), snapshot.instructionsExecuted()));
    }

    /**
     * Terminates an active firmware session for a computer.
     *
     * <p>Works after {@link #startFirmware} has returned. Repeated termination
     * is safe and deterministic. Cancellation is requested through the canonical
     * scheduler; the per-session scheduler is discarded with the session.
     *
     * @return true if a session was terminated, false if none was active
     */
    public boolean terminateFirmware(UUID computerId) {
        FirmwareSession session = activeSessions.remove(computerId);
        if (session == null) {
            return false;
        }
        long instructions = 0;
        Optional<VmExecutionResult> result = Optional.empty();
        if (session.scheduler != null) {
            synchronized (session) {
                TaskSnapshot snapshot = session.scheduler.task(session.taskId);
                instructions = snapshot.instructionsExecuted();
                result = snapshot.result();
                if (!isTerminal(snapshot.status())) {
                    session.scheduler.cancel(session.taskId);
                }
            }
        }
        finalStates.put(computerId, new FirmwareSessionState(
                computerId, FirmwareStartupStatus.TERMINATED, result, instructions));
        return true;
    }

    /**
     * Checks if a firmware session is currently active for a computer.
     */
    public boolean hasActiveSession(UUID computerId) {
        return activeSessions.containsKey(computerId);
    }

    /**
     * Gets the current state of a firmware session, or the final state recorded
     * after the session completed, failed, or was terminated.
     *
     * @return The session state, or empty if no session was ever active
     */
    public Optional<FirmwareSessionState> getSessionState(UUID computerId) {
        FirmwareSession session = activeSessions.get(computerId);
        if (session == null) {
            return Optional.ofNullable(finalStates.get(computerId));
        }
        if (session.scheduler == null) {
            return Optional.of(new FirmwareSessionState(computerId,
                    FirmwareStartupStatus.VALIDATING, Optional.empty(), 0));
        }
        final TaskSnapshot snapshot;
        synchronized (session) {
            snapshot = session.scheduler.task(session.taskId);
        }
        final FirmwareStartupStatus status;
        if (isTerminal(snapshot.status())) {
            status = mapTerminalStatus(snapshot);
        } else if (snapshot.instructionsExecuted() == 0) {
            status = FirmwareStartupStatus.REGISTERED;
        } else {
            status = FirmwareStartupStatus.EXECUTING;
        }
        return Optional.of(new FirmwareSessionState(computerId, status,
                snapshot.result(), snapshot.instructionsExecuted()));
    }

    /**
     * Shuts down all active firmware sessions.
     *
     * <p>Called on server stopping/stopped events. Cancellation is requested
     * for every active task and the session registry is cleared.
     */
    public void shutdown() {
        for (FirmwareSession session : activeSessions.values()) {
            if (session.scheduler == null) continue;
            synchronized (session) {
                TaskSnapshot snapshot = session.scheduler.task(session.taskId);
                if (!isTerminal(snapshot.status())) {
                    session.scheduler.cancel(session.taskId);
                }
            }
        }
        activeSessions.clear();
    }

    private boolean isTerminal(TaskStatus status) {
        return status == TaskStatus.COMPLETED || status == TaskStatus.FAILED
                || status == TaskStatus.CANCELLED;
    }

    /**
     * Converts a terminal task snapshot into the host-side startup status.
     * The guest PIOS result code is interpreted only after the canonical
     * runtime reports task completion; it never overrides host validation.
     */
    private FirmwareStartupStatus mapTerminalStatus(TaskSnapshot snapshot) {
        return switch (snapshot.status()) {
            case CANCELLED -> FirmwareStartupStatus.TERMINATED;
            case FAILED -> mapFailedStatus(snapshot);
            case COMPLETED -> mapCompletedStatus(snapshot);
            default -> FirmwareStartupStatus.FAILED;
        };
    }

    private FirmwareStartupStatus mapFailedStatus(TaskSnapshot snapshot) {
        if (snapshot.result().isPresent()) {
            VmExecutionStatus vmStatus = snapshot.result().get().status();
            if (vmStatus == VmExecutionStatus.INSTRUCTION_LIMIT_EXCEEDED
                    || vmStatus == VmExecutionStatus.MEMORY_LIMIT_EXCEEDED) {
                return FirmwareStartupStatus.TIMEOUT;
            }
        }
        return FirmwareStartupStatus.FAILED;
    }

    private FirmwareStartupStatus mapCompletedStatus(TaskSnapshot snapshot) {
        if (snapshot.result().isPresent()) {
            Optional<Value> value = snapshot.result().get().value();
            if (value.isPresent() && value.get() instanceof IntValue code) {
                if (code.value() == GUEST_STATUS_READY) {
                    return FirmwareStartupStatus.READY;
                }
                if (code.value() == GUEST_STATUS_INCOMPATIBLE) {
                    return FirmwareStartupStatus.INCOMPATIBLE;
                }
                return FirmwareStartupStatus.FAILED;
            }
        }
        return FirmwareStartupStatus.READY;
    }

    private PbcModule decodeAndVerifyPbc(byte[] content) {
        PbcVerificationProfile profile = PbcVerificationProfile.defaults();
        PbcDecodingResult decoded = PbcCodec.decode(content, profile);
        if (!decoded.isSuccess()) {
            throw new FirmwareException("INVALID_PBC",
                    "Firmware content is not valid PBC: " + decoded.diagnostics());
        }
        return decoded.moduleOrThrow();
    }

    /**
     * Builds scalar arguments from the hardware context.
     *
     * Argument order matches PIOS firmware_main signature:
     * (platform_family, architecture, firmware_version, memory_bytes,
     *  cpu_cores, has_storage, has_power)
     */
    private List<Value> createFirmwareArgs(ValueRuntime runtime, FirmwareHardwareContext ctx) {
        List<Value> args = new ArrayList<>();
        args.add(runtime.string(ctx.platformFamily()));
        args.add(runtime.string(ctx.architecture()));
        args.add(runtime.integer(ctx.firmwareVersion()));
        args.add(runtime.integer(ctx.memoryBytes()));
        args.add(runtime.integer(ctx.cpuCores()));
        args.add(runtime.bool(ctx.hasStorage()));
        args.add(runtime.bool(ctx.hasPower()));
        return args;
    }

    private String computeFingerprint(DesktopComputer computer) {
        StringBuilder sb = new StringBuilder();
        sb.append(computer.id()).append('|').append(computer.platformKey());
        for (var a : computer.components()) {
            sb.append('|').append(a.instance().id());
        }
        return sb.toString();
    }

    /**
     * Internal session handle. The scheduler is null for the VALIDATING
     * placeholder. Scheduler operations on a session are synchronized on
     * the session instance.
     */
    private static final class FirmwareSession {
        private final UUID computerId;
        private final Scheduler scheduler;
        private final long taskId;
        private final FirmwareExecutionProfile profile;

        private FirmwareSession(UUID computerId, Scheduler scheduler, long taskId,
                                FirmwareExecutionProfile profile) {
            this.computerId = computerId;
            this.scheduler = scheduler;
            this.taskId = taskId;
            this.profile = profile;
        }
    }

    /**
     * Public snapshot of a firmware session's current state.
     */
    public record FirmwareSessionState(UUID computerId, FirmwareStartupStatus status,
                                        Optional<VmExecutionResult> result,
                                        long instructionsExecuted) {
        public FirmwareSessionState {
            Objects.requireNonNull(computerId, "computerId");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(result, "result");
            if (instructionsExecuted < 0) {
                throw new IllegalArgumentException("instructionsExecuted must be non-negative");
            }
        }
    }
}
