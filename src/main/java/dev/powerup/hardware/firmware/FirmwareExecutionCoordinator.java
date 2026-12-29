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
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.vm.VmDiagnostic;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmExecutionResult;
import dev.powerup.runtime.vm.VmExecutionStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
 * <p><b>Synchronization strategy (lock ordering):</b> every lifecycle operation for
 * a computer — session registration, tick advancement, termination, shutdown, state
 * inspection, and final-state publication — holds exactly one lock: the per-computer
 * monitor from {@link #computerLocks}. No operation ever acquires a second lock, so
 * deadlock is impossible and unrelated computers never block each other. Scheduler
 * and VM instructions run only while holding the session's own per-computer monitor,
 * never a global lock. The placeholder reservation in {@link #startFirmware} is a
 * single atomic {@link ConcurrentHashMap#putIfAbsent} and takes no lock.
 *
 * <p><b>Terminal-state preservation:</b> a task that has already reached a terminal
 * Scheduler state keeps its actual result. Termination and shutdown never overwrite
 * a completed or failed result with a fabricated status: they read the
 * {@link TaskSnapshot} under the computer lock and, when the task is terminal,
 * publish exactly its mapped state. When the task is non-terminal, cancellation is
 * requested through {@link Scheduler#cancel(long)} and the normal scheduler path is
 * driven so the VM observes it and reaches a real terminal state; if cancellation is
 * still not observed within a bounded number of cycles, the session remains active
 * as cancellation-pending and the next tick finalizes it — no terminal result is
 * invented. Each session owns a canonical {@link Scheduler} instance, which is
 * discarded with the session; non-terminal task records are never force-removed.
 *
 * <p>Terminal sessions are removed from the active registry and their final state is
 * retained in a bounded last-state registry (one entry per computer) so the host can
 * inspect the final result after cleanup. Because removal from the active registry
 * and publication of the final state happen inside the same per-computer lock, a
 * stale session operation can never overwrite a newer session's final state.
 *
 * <p>The host remains the root of trust. Guest assertions are never authoritative.
 */
public final class FirmwareExecutionCoordinator {
    /** Guest PIOS status code: firmware initialized successfully. */
    private static final int GUEST_STATUS_READY = 0;
    /** Guest PIOS status code: firmware incompatible with the hardware. */
    private static final int GUEST_STATUS_INCOMPATIBLE = 1;
    /** Bound on cancellation-finalization cycles inside terminate/shutdown. */
    private static final int MAX_CANCELLATION_FINALIZE_CYCLES = 4;
    /** Per-cycle instruction bound, matching the firmware per-tick budget. */
    private static final long TICK_INSTRUCTION_BUDGET = 100_000;

    private final FirmwareStorageManager storageManager;
    private final ConcurrentHashMap<UUID, FirmwareSession> activeSessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, FirmwareSessionState> finalStates = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Object> computerLocks = new ConcurrentHashMap<>();

    public FirmwareExecutionCoordinator(FirmwareStorageManager storageManager) {
        this.storageManager = Objects.requireNonNull(storageManager, "storageManager");
    }

    /**
     * Returns the single monitor guarding every lifecycle operation for a computer.
     * Entries are retained for the coordinator's lifetime; the count is bounded by
     * the number of computers that ever ran firmware.
     */
    private Object lockFor(UUID computerId) {
        return computerLocks.computeIfAbsent(computerId, k -> new Object());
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

        // Atomic duplicate check — reserve the session slot (no lock needed)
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

            // Registration and stale-final-state clearing are atomic with respect to
            // tick/termination/inspection for this computer.
            synchronized (lockFor(computerId)) {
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
            }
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
     * Advances a single firmware session by one bounded scheduler cycle while
     * holding the computer monitor. The session is re-validated after locking so
     * a tick that captured a stale session reference cannot advance or publish
     * for a session that has already been terminated or superseded.
     */
    private void tickSession(FirmwareSession session) {
        synchronized (lockFor(session.computerId)) {
            if (activeSessions.get(session.computerId) != session || session.scheduler == null) {
                return;
            }
            try {
                TaskSnapshot snapshot = session.scheduler.task(session.taskId);
                if (isTerminal(snapshot.status())) {
                    completeSessionLocked(session, snapshot);
                    return;
                }

                VmExecutionProfile vmProfile = session.profile.toVmExecutionProfile();
                session.scheduler.advanceCycle(
                        Math.min(vmProfile.maxInstructionsPerTask(), TICK_INSTRUCTION_BUDGET));

                TaskSnapshot afterSnapshot = session.scheduler.task(session.taskId);
                if (isTerminal(afterSnapshot.status())) {
                    completeSessionLocked(session, afterSnapshot);
                }
            } catch (RuntimeException e) {
                failSessionLocked(session, e);
            }
        }
    }

    /**
     * Removes a terminal session from the active registry and publishes its final
     * state. Must be called while holding the computer monitor, so the removal and
     * the publication are atomic with respect to every other operation for this
     * computer and a stale session cannot overwrite a newer session's final state.
     */
    private void completeSessionLocked(FirmwareSession session, TaskSnapshot snapshot) {
        activeSessions.remove(session.computerId, session);
        finalStates.put(session.computerId, new FirmwareSessionState(
                session.computerId, mapTerminalStatus(snapshot),
                snapshot.result(), snapshot.instructionsExecuted()));
    }

    /**
     * Removes a session whose scheduler operation failed and publishes a FAILED
     * final state carrying the failure diagnostic. Must be called while holding
     * the computer monitor.
     */
    private void failSessionLocked(FirmwareSession session, RuntimeException e) {
        activeSessions.remove(session.computerId, session);
        VmDiagnostic diagnostic = new VmDiagnostic("INTERNAL_ERROR",
                "Firmware session failed: " + e.getClass().getSimpleName() + ": " + e.getMessage(), -1, -1);
        finalStates.put(session.computerId, new FirmwareSessionState(
                session.computerId, FirmwareStartupStatus.FAILED,
                Optional.of(VmExecutionResult.failure(VmExecutionStatus.FAILED, diagnostic, Map.of())),
                0));
    }

    /**
     * Terminates an active firmware session for a computer.
     *
     * <p>Works after {@link #startFirmware} has returned. If the task has already
     * reached a terminal state, its actual result is preserved and published — a
     * termination request never overwrites a completed or failed result. Otherwise
     * cancellation is requested and the normal scheduler path finalizes it into a
     * real terminal state. Repeated termination is safe and deterministic.
     *
     * @return true if a session existed and was resolved, false if none was active
     */
    public boolean terminateFirmware(UUID computerId) {
        synchronized (lockFor(computerId)) {
            FirmwareSession session = activeSessions.get(computerId);
            if (session == null) {
                return false;
            }
            finalizeSessionLocked(session);
            return true;
        }
    }

    /**
     * Resolves one session while holding the computer monitor, applying the
     * terminal-state preservation rules shared by termination and shutdown:
     * <ul>
     *   <li>A VALIDATING placeholder never registered a task; it is removed and
     *       recorded as TERMINATED.</li>
     *   <li>An already-terminal task keeps and publishes its ACTUAL mapped state.</li>
     *   <li>A non-terminal task is cancelled through the canonical scheduler and the
     *       normal cycle path is driven so the VM observes the cancellation and
     *       reaches a real terminal state. If it is still non-terminal after a
     *       bounded number of cycles, the session stays active as
     *       cancellation-pending and the next tick finalizes it — no terminal
     *       result is invented.</li>
     * </ul>
     */
    private void finalizeSessionLocked(FirmwareSession session) {
        if (session.scheduler == null) {
            activeSessions.remove(session.computerId, session);
            finalStates.put(session.computerId, new FirmwareSessionState(
                    session.computerId, FirmwareStartupStatus.TERMINATED, Optional.empty(), 0));
            return;
        }
        try {
            TaskSnapshot snapshot = session.scheduler.task(session.taskId);
            if (!isTerminal(snapshot.status())) {
                session.scheduler.cancel(session.taskId);
                for (int i = 0; i < MAX_CANCELLATION_FINALIZE_CYCLES && !isTerminal(snapshot.status()); i++) {
                    session.scheduler.advanceCycle(TICK_INSTRUCTION_BUDGET);
                    snapshot = session.scheduler.task(session.taskId);
                }
                if (!isTerminal(snapshot.status())) {
                    // Cancellation is still pending; the next tickFirmware() call
                    // finalizes the session through the normal lifecycle path.
                    return;
                }
            }
            completeSessionLocked(session, snapshot);
        } catch (RuntimeException e) {
            failSessionLocked(session, e);
        }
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
        synchronized (lockFor(computerId)) {
            FirmwareSession session = activeSessions.get(computerId);
            if (session == null) {
                return Optional.ofNullable(finalStates.get(computerId));
            }
            if (session.scheduler == null) {
                return Optional.of(new FirmwareSessionState(computerId,
                        FirmwareStartupStatus.VALIDATING, Optional.empty(), 0));
            }
            final TaskSnapshot snapshot = session.scheduler.task(session.taskId);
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
    }

    /**
     * Shuts down all active firmware sessions.
     *
     * <p>Called on server stopping/stopped events. Each session is resolved with
     * the same terminal-state preservation rules as termination: already-terminal
     * results are preserved, active tasks are cancelled and finalized through the
     * normal scheduler path.
     */
    public void shutdown() {
        for (UUID computerId : List.copyOf(activeSessions.keySet())) {
            synchronized (lockFor(computerId)) {
                FirmwareSession session = activeSessions.get(computerId);
                if (session != null) {
                    finalizeSessionLocked(session);
                }
            }
        }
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
     * placeholder. All scheduler operations on a session happen while holding
     * the owning computer's monitor.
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
