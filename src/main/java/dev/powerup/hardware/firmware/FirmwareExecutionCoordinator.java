package dev.powerup.hardware.firmware;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.HardwareMemoryPerformance;
import dev.powerup.hardware.HardwareProcessingPerformance;
import dev.powerup.hardware.HardwareStoragePerformance;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopComponentAssignment;
import dev.powerup.hardware.desktop.DesktopPlatformDefinition;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.ResourceAccounting;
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
 *   <li>Executes bounded slices through the scheduler</li>
 *   <li>Handles completion, failure, termination, resource exhaustion</li>
 *   <li>Prevents duplicate concurrent sessions per computer</li>
 * </ul>
 *
 * <p>The host remains the root of trust. Guest assertions are never authoritative.
 */
public final class FirmwareExecutionCoordinator {
    private final FirmwareStorageManager storageManager;
    private final java.util.Map<UUID, FirmwareSession> activeSessions = new ConcurrentHashMap<>();

    public FirmwareExecutionCoordinator(FirmwareStorageManager storageManager) {
        this.storageManager = Objects.requireNonNull(storageManager, "storageManager");
    }

    /**
     * Starts firmware execution for a computer through the canonical Scheduler.
     *
     * @param computer The desktop computer to boot
     * @param requesterId The requesting user's UUID (must be the owner)
     * @return The startup result
     */
    public FirmwareStartupResult startFirmware(DesktopComputer computer, UUID requesterId) {
        Objects.requireNonNull(computer, "computer");
        Objects.requireNonNull(requesterId, "requesterId");

        UUID computerId = computer.id();

        // Prevent duplicate concurrent sessions
        if (activeSessions.containsKey(computerId)) {
            return FirmwareStartupResult.failure(
                    FirmwareStartupStatus.FAILED,
                    "DUPLICATE_SESSION",
                    "A firmware session is already active for this computer",
                    List.of(FirmwareDiagnostic.of("DUPLICATE_SESSION", "Session already active"))
            );
        }

        FirmwareSession firmwareSession = null;
        try {
            // Step 1: Resolve firmware storage and verify binding
            FirmwareStorage storage = storageManager.open(computer, requesterId);
            FirmwareStorageInspection inspection = storage.inspect(requesterId);

            // Step 2: Resolve the active primary firmware image
            Optional<FirmwareImageId> activePrimary = inspection.activePrimary();
            if (activePrimary.isEmpty()) {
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

            // Step 7: Build real hardware info as scalar arguments for the guest
            ValueRuntime runtime = new ValueRuntime(new ResourceAccounting(1_000_000));
            List<Value> args = createFirmwareArgs(runtime, computer);

            // Step 8: Create canonical Scheduler and register the firmware session
            VmExecutionProfile vmProfile = profile.toVmExecutionProfile();
            Scheduler scheduler = new Scheduler(profile.toSchedulerProfile());
            TaskSnapshot registered = scheduler.register(
                    module, vmProfile, "firmware_main", args);

            if (registered.status() == TaskStatus.FAILED) {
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
            firmwareSession = new FirmwareSession(computerId, scheduler, taskId, profile);
            activeSessions.put(computerId, firmwareSession);

            // Step 9: Execute through the canonical Scheduler with bounded cycles
            VmExecutionResult result = executeThroughScheduler(scheduler, taskId, vmProfile);
            return processExecutionResult(result, scheduler, taskId);
        } catch (FirmwareException e) {
            return FirmwareStartupResult.failure(
                    FirmwareStartupStatus.FAILED,
                    e.code(),
                    e.getMessage(),
                    e.diagnostics()
            );
        } catch (RuntimeException e) {
            return FirmwareStartupResult.failure(
                    FirmwareStartupStatus.FAILED,
                    "RUNTIME_ERROR",
                    "Firmware execution failed: " + e.getMessage(),
                    List.of(FirmwareDiagnostic.of("RUNTIME_ERROR", e.getMessage()))
            );
        } finally {
            if (firmwareSession != null) {
                activeSessions.remove(computerId);
                firmwareSession.scheduler.removeTask(firmwareSession.taskId());
            }
        }
    }

    /**
     * Terminates an active firmware session for a computer.
     */
    public boolean terminateFirmware(UUID computerId) {
        FirmwareSession session = activeSessions.remove(computerId);
        if (session != null) {
            session.scheduler.cancel(session.taskId());
            session.scheduler.removeTask(session.taskId());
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
     * Executes the firmware session through the canonical Scheduler.
     * Uses bounded cycles to avoid blocking the server thread.
     */
    private VmExecutionResult executeThroughScheduler(Scheduler scheduler, long taskId,
                                                       VmExecutionProfile vmProfile) {
        int maxCycles = 100;
        for (int cycle = 0; cycle < maxCycles; cycle++) {
            TaskSnapshot snapshot = scheduler.task(taskId);
            if (snapshot == null || isTerminal(snapshot.status())) {
                break;
            }
            scheduler.advanceCycle(Math.min(vmProfile.maxInstructionsPerTask(), 100_000));
        }
        TaskSnapshot finalSnapshot = scheduler.task(taskId);
        return finalSnapshot.result().orElseThrow(() ->
                new FirmwareException("EXECUTION_INCOMPLETE", "Firmware session did not produce a result"));
    }

    private boolean isTerminal(TaskStatus status) {
        return status == TaskStatus.COMPLETED || status == TaskStatus.FAILED
                || status == TaskStatus.CANCELLED;
    }

    private FirmwareStartupResult processExecutionResult(VmExecutionResult result,
                                                          Scheduler scheduler, long taskId) {
        TaskSnapshot snapshot = scheduler.task(taskId);
        long memoryUsed = 0;

        if (result.isSuccess()) {
            Value value = result.valueOrThrow();
            if (value instanceof dev.powerup.runtime.IntValue intValue) {
                int statusCode = (int) intValue.value();
                FirmwareStartupStatus startupStatus = switch (statusCode) {
                    case 0 -> FirmwareStartupStatus.READY;
                    case 1 -> FirmwareStartupStatus.INCOMPATIBLE;
                    case 2 -> FirmwareStartupStatus.FAILED;
                    default -> FirmwareStartupStatus.FAILED;
                };
                String guestStatus = switch (statusCode) {
                    case 0 -> "READY";
                    case 1 -> "INCOMPATIBLE";
                    case 2 -> "INSUFFICIENT_INFORMATION";
                    default -> "ERROR";
                };
                boolean ready = statusCode == 0;
                return new FirmwareStartupResult(
                        startupStatus,
                        Optional.of(guestStatus),
                        List.of(),
                        ready,
                        1,
                        List.of(),
                        snapshot.instructionsExecuted(),
                        memoryUsed,
                        "",
                        ""
                );
            }
            return FirmwareStartupResult.failure(
                    FirmwareStartupStatus.FAILED,
                    "INVALID_GUEST_RESULT",
                    "Firmware returned an unexpected result type: " + value.kind(),
                    List.of()
            );
        }

        // Execution failed
        FirmwareStartupStatus status = switch (result.status()) {
            case INSTRUCTION_LIMIT_EXCEEDED, MEMORY_LIMIT_EXCEEDED -> FirmwareStartupStatus.TIMEOUT;
            case CANCELLED -> FirmwareStartupStatus.TERMINATED;
            default -> FirmwareStartupStatus.FAILED;
        };

        String code = result.diagnostics().isEmpty() ? "UNKNOWN"
                : result.diagnostics().get(0).code();
        String message = result.diagnostics().isEmpty() ? "Firmware execution failed"
                : result.diagnostics().get(0).message();

        List<FirmwareDiagnostic> diagnostics = new ArrayList<>();
        for (var d : result.diagnostics()) {
            diagnostics.add(FirmwareDiagnostic.of(d.code(), d.message()));
        }

        return FirmwareStartupResult.failure(status, code, message, diagnostics);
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
     * Builds scalar arguments from actual hardware state.
     * All values are derived from the DesktopComputer's installed components
     * and platform definition — no hardcoded values.
     *
     * Argument order matches PIOS firmware_main signature:
     * (platform_family, architecture, firmware_version, memory_bytes,
     *  cpu_cores, has_storage, has_power)
     */
    private List<Value> createFirmwareArgs(ValueRuntime runtime, DesktopComputer computer) {
        List<Value> args = new ArrayList<>();

        // Platform family
        String family = "UNKNOWN";
        String architecture = "UNKNOWN";
        int firmwareVersion = 0;
        if (computer.platform().isPresent()) {
            DesktopPlatformDefinition platform = computer.platform().orElseThrow();
            family = platform.family().name();
            architecture = platform.context().architecture().orElse("UNKNOWN");
            firmwareVersion = platform.context().firmwareVersion().orElse(0);
        }
        args.add(runtime.string(family));
        args.add(runtime.string(architecture));
        args.add(runtime.integer(firmwareVersion));

        // Hardware info from installed components
        long memoryBytes = 0;
        int cpuCores = 0;
        boolean hasStorage = false;
        boolean hasPower = false;

        for (DesktopComponentAssignment assignment : computer.components()) {
            HardwareComponentInstance instance = assignment.instance();
            Optional<dev.powerup.hardware.HardwareModel> modelOpt = instance.model();
            if (modelOpt.isEmpty()) continue;
            var model = modelOpt.get();
            HardwareComponentRole role = assignment.component().role();

            if (role == HardwareComponentRole.MEMORY
                    && model.performance() instanceof HardwareMemoryPerformance mem) {
                memoryBytes += mem.capacityBytes();
            }
            if (role == HardwareComponentRole.CPU
                    && model.performance() instanceof HardwareProcessingPerformance proc) {
                cpuCores += proc.cores();
            }
            if (role == HardwareComponentRole.STORAGE
                    && model.performance() instanceof HardwareStoragePerformance) {
                hasStorage = true;
            }
            if (role == HardwareComponentRole.PSU || role == HardwareComponentRole.BATTERY) {
                hasPower = true;
            }
        }

        args.add(runtime.integer(memoryBytes));
        args.add(runtime.integer(cpuCores));
        args.add(runtime.bool(hasStorage));
        args.add(runtime.bool(hasPower));

        return args;
    }

    private String computeFingerprint(DesktopComputer computer) {
        StringBuilder sb = new StringBuilder();
        sb.append(computer.id()).append('|').append(computer.platformKey());
        for (DesktopComponentAssignment a : computer.components()) {
            sb.append('|').append(a.instance().id());
        }
        return sb.toString();
    }

    private record FirmwareSession(UUID computerId, Scheduler scheduler, long taskId,
                                    FirmwareExecutionProfile profile) {
    }
}
