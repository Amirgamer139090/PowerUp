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
 * <p>The host remains the root of trust. Guest assertions are never authoritative.
 */
public final class FirmwareExecutionCoordinator {
    private final FirmwareStorageManager storageManager;
    private final ConcurrentHashMap<UUID, FirmwareSession> activeSessions = new ConcurrentHashMap<>();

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
        FirmwareSession placeholder = new FirmwareSession(computerId, null, -1, null,
                FirmwareStartupStatus.VALIDATING);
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
            FirmwareSession session = new FirmwareSession(computerId, scheduler, taskId, profile,
                    FirmwareStartupStatus.REGISTERED);

            // Atomically replace placeholder with the real session
            if (!activeSessions.replace(computerId, placeholder, session)) {
                // A concurrent termination removed the placeholder — clean up
                scheduler.removeTask(taskId);
                return FirmwareStartupResult.failure(
                        FirmwareStartupStatus.TERMINATED,
                        "SESSION_SUPERSEDED",
                        "The session was terminated during startup",
                        List.of()
                );
            }

            return FirmwareStartupResult.registered(
                    session.instructionsUsed(), 0);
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
     * instruction budget. Terminal sessions are cleaned up and their results
     * are recorded.
     *
     * <p>Called from the NeoForge server tick event.
     */
    public void tickFirmware() {
        for (FirmwareSession session : activeSessions.values()) {
            if (session.scheduler() == null) continue; // Placeholder
            tickSession(session);
        }
    }

    /**
     * Advances a single firmware session by one bounded scheduler cycle.
     */
    private void tickSession(FirmwareSession session) {
        TaskSnapshot snapshot = session.scheduler().task(session.taskId());
        if (snapshot == null || isTerminal(snapshot.status())) {
            // Session is terminal — clean up
            activeSessions.remove(session.computerId(), session);
            session.scheduler().removeTask(session.taskId());
            return;
        }

        VmExecutionProfile vmProfile = session.profile().toVmExecutionProfile();
        SchedulerCycleResult cycleResult = session.scheduler().advanceCycle(
                Math.min(vmProfile.maxInstructionsPerTask(), 100_000));

        // Re-check after the cycle
        TaskSnapshot afterSnapshot = session.scheduler().task(session.taskId());
        if (afterSnapshot == null || isTerminal(afterSnapshot.status())) {
            activeSessions.remove(session.computerId(), session);
            session.scheduler().removeTask(session.taskId());
        }
    }

    /**
     * Terminates an active firmware session for a computer.
     *
     * <p>Works after {@link #startFirmware} has returned. Repeated termination
     * is safe and deterministic.
     *
     * @return true if a session was terminated, false if none was active
     */
    public boolean terminateFirmware(UUID computerId) {
        FirmwareSession session = activeSessions.remove(computerId);
        if (session != null && session.scheduler() != null) {
            session.scheduler().cancel(session.taskId());
            session.scheduler().removeTask(session.taskId());
            return true;
        }
        return false;
    }

    /**
     * Checks if a firmware session is currently active for a computer.
     */
    public boolean hasActiveSession(UUID computerId) {
        return activeSessions.containsKey(computerId);
    }

    /**
     * Gets the current state of a firmware session.
     *
     * @return The session state, or empty if no session is active
     */
    public Optional<FirmwareSessionState> getSessionState(UUID computerId) {
        FirmwareSession session = activeSessions.get(computerId);
        if (session == null) return Optional.empty();
        if (session.scheduler() == null) {
            return Optional.of(new FirmwareSessionState(computerId,
                    FirmwareStartupStatus.VALIDATING, Optional.empty(), 0));
        }
        TaskSnapshot snapshot = session.scheduler().task(session.taskId());
        if (snapshot == null) {
            return Optional.of(new FirmwareSessionState(computerId,
                    FirmwareStartupStatus.FAILED, Optional.empty(), 0));
        }
        FirmwareStartupStatus status = mapTaskStatus(snapshot.status());
        return Optional.of(new FirmwareSessionState(computerId, status,
                snapshot.result(), snapshot.instructionsExecuted()));
    }

    /**
     * Shuts down all active firmware sessions.
     *
     * <p>Called on server stopping/stopped events.
     */
    public void shutdown() {
        for (FirmwareSession session : activeSessions.values()) {
            if (session.scheduler() != null) {
                session.scheduler().cancel(session.taskId());
                session.scheduler().removeTask(session.taskId());
            }
        }
        activeSessions.clear();
    }

    private boolean isTerminal(TaskStatus status) {
        return status == TaskStatus.COMPLETED || status == TaskStatus.FAILED
                || status == TaskStatus.CANCELLED;
    }

    private FirmwareStartupStatus mapTaskStatus(TaskStatus status) {
        return switch (status) {
            case READY, RUNNING, WAITING -> FirmwareStartupStatus.EXECUTING;
            case COMPLETED -> FirmwareStartupStatus.READY;
            case FAILED -> FirmwareStartupStatus.FAILED;
            case CANCELLED -> FirmwareStartupStatus.TERMINATED;
        };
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
     * Internal session record. The scheduler is null for the VALIDATING placeholder.
     */
    private record FirmwareSession(UUID computerId, Scheduler scheduler, long taskId,
                                    FirmwareExecutionProfile profile,
                                    FirmwareStartupStatus status) {
        long instructionsUsed() {
            return 0;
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
