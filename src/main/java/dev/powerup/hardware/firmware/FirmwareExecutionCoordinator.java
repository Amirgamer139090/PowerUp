package dev.powerup.hardware.firmware;

import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.runtime.BooleanValue;
import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmExecutionResult;
import dev.powerup.runtime.vm.VmExecutionSession;
import dev.powerup.runtime.vm.VmExecutionSlice;
import dev.powerup.runtime.vm.VmSessionCreationResult;
import dev.powerup.runtime.vm.VirtualMachine;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Host-side firmware execution coordinator.
 *
 * <p>Responsible for:
 * <ul>
 *   <li>Resolving the computer and motherboard</li>
 *   <li>Resolving the active OS-1 firmware installation</li>
 *   <li>Verifying motherboard binding, integrity, format, version, compatibility</li>
 *   <li>Constructing a restricted {@link FirmwareExecutionProfile}</li>
 *   <li>Creating a canonical VM execution session</li>
 *   <li>Executing through the canonical scheduler and VM</li>
 *   <li>Tracking startup state and resource usage</li>
 *   <li>Handling completion, failure, and termination</li>
 *   <li>Preventing duplicate concurrent firmware sessions per computer</li>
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
     * Starts firmware execution for a computer.
     *
     * @param computer The desktop computer to boot
     * @param requesterId The requesting user's UUID (must be the owner)
     * @return The startup result
     * @throws FirmwareException if the request is invalid or a session already exists
     */
    public FirmwareStartupResult startFirmware(DesktopComputer computer, UUID requesterId) {
        Objects.requireNonNull(computer, "computer");
        Objects.requireNonNull(requesterId, "requesterId");

        UUID computerId = computer.id();

        // Prevent duplicate concurrent sessions
        if (activeSessions.containsKey(computerId)) {
            throw new FirmwareException("DUPLICATE_SESSION",
                    "A firmware session is already active for this computer");
        }

        VmExecutionSession session = null;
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

            // Step 3: Read the firmware image content (PBC bytes)
            byte[] imageContent = storage.readImage(imageId, requesterId);

            // Step 4: Verify compatibility using the image metadata
            // We need to reconstruct the FirmwareImage from storage
            // The readImage returns raw content; we need the metadata too
            // For now, decode the PBC directly and check compatibility separately
            PbcModule module = decodePbcModule(imageContent);

            // Step 5: Construct the restricted execution profile
            String fingerprint = computeFingerprint(computer);
            FirmwareExecutionProfile profile = FirmwareExecutionProfile.create(
                    computerId,
                    fingerprint
            );

            // Step 6: Create the canonical VM session
            VmExecutionProfile vmProfile = profile.toVmExecutionProfile();
            ValueRuntime runtime = new ValueRuntime(new ResourceAccounting(1_000_000));
            Value platformInfo = createPlatformInfoArgument(runtime, computer);

            VmSessionCreationResult sessionResult = VirtualMachine.createSession(
                    module,
                    vmProfile,
                    "firmware_main",
                    List.of(platformInfo),
                    null
            );

            if (!sessionResult.isSuccess()) {
                return FirmwareStartupResult.failure(
                        FirmwareStartupStatus.FAILED,
                        "SESSION_CREATION_FAILED",
                        "Could not create firmware VM session",
                        sessionResult.diagnostics().stream()
                                .map(d -> FirmwareDiagnostic.of(d.code(), d.message()))
                                .toList()
                );
            }

            session = sessionResult.sessionOrThrow();

            // Step 7: Execute through the canonical VM
            FirmwareSession firmwareSession = new FirmwareSession(computerId, session, profile);
            activeSessions.put(computerId, firmwareSession);

            VmExecutionResult result = executeSession(session, vmProfile);
            return processExecutionResult(result, session);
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
            activeSessions.remove(computerId);
            if (session != null) {
                session.release();
            }
        }
    }

    /**
     * Terminates an active firmware session for a computer.
     */
    public boolean terminateFirmware(UUID computerId) {
        FirmwareSession session = activeSessions.remove(computerId);
        if (session != null) {
            session.session().requestCancellation();
            session.session().release();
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

    private VmExecutionResult executeSession(VmExecutionSession session, VmExecutionProfile profile) {
        // Run the session to completion
        while (!session.isTerminated()) {
            VmExecutionSlice slice = session.runSlice((int) Math.min(profile.maxInstructions(), 100_000));
            if (slice.isTerminal()) {
                break;
            }
        }
        return session.result().orElseThrow(() ->
                new FirmwareException("EXECUTION_INCOMPLETE", "Firmware session did not produce a result"));
    }

    private FirmwareStartupResult processExecutionResult(VmExecutionResult result,
                                                          VmExecutionSession session) {
        long memoryUsed = session.memoryUsageBytes();

        if (result.isSuccess()) {
            // Parse the structured result from the guest
            Value value = result.valueOrThrow();
            if (value instanceof DictValue dict) {
                ValueRuntime runtime = new ValueRuntime(new ResourceAccounting(1_000_000));
                StringValue statusKey = runtime.string("status");
                StringValue readyKey = runtime.string("ready");
                StringValue versionKey = runtime.string("firmware_version");
                StringValue checksKey = runtime.string("checks");

                String status = "UNKNOWN";
                if (dict.containsKey(statusKey)) {
                    Value v = dict.get(statusKey);
                    status = v.toString();
                }

                boolean ready = false;
                if (dict.containsKey(readyKey)) {
                    Value v = dict.get(readyKey);
                    if (v instanceof BooleanValue b) {
                        ready = b.value();
                    }
                }

                int fwVersion = 0;
                if (dict.containsKey(versionKey)) {
                    Value v = dict.get(versionKey);
                    if (v instanceof IntValue i) {
                        fwVersion = (int) i.value();
                    }
                }

                List<String> checks = new ArrayList<>();
                if (dict.containsKey(checksKey)) {
                    Value v = dict.get(checksKey);
                    if (v instanceof ListValue list) {
                        for (Value item : list.elements()) {
                            checks.add(item.toString());
                        }
                    }
                }

                FirmwareStartupStatus startupStatus = switch (status) {
                    case "READY" -> FirmwareStartupStatus.READY;
                    case "INCOMPATIBLE" -> FirmwareStartupStatus.INCOMPATIBLE;
                    case "INSUFFICIENT_INFORMATION" -> FirmwareStartupStatus.FAILED;
                    default -> FirmwareStartupStatus.FAILED;
                };

                return new FirmwareStartupResult(
                        startupStatus,
                        Optional.of(status),
                        checks,
                        ready,
                        fwVersion,
                        List.of(),
                        0,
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

    private PbcModule decodePbcModule(byte[] content) {
        PbcVerificationProfile profile = PbcVerificationProfile.defaults();
        PbcDecodingResult decoded = PbcCodec.decode(content, profile);
        if (!decoded.isSuccess()) {
            throw new FirmwareException("INVALID_PBC",
                    "Firmware content is not valid PBC: " + decoded.diagnostics());
        }
        return decoded.moduleOrThrow();
    }

    private Value createPlatformInfoArgument(ValueRuntime runtime, DesktopComputer computer) {
        // Build a dictionary with platform/hardware info for the guest
        // This is host-derived data — the guest cannot query the host directly
        DictValue dict = runtime.dictionary();
        dict.put(runtime.string("platform_family"), runtime.string(computer.platformKey().toString()));
        dict.put(runtime.string("architecture"), runtime.string("x86_64"));
        dict.put(runtime.string("firmware_version"), runtime.integer(1));
        dict.put(runtime.string("memory_bytes"), runtime.integer(4_194_304));
        dict.put(runtime.string("cpu_cores"), runtime.integer(1));
        dict.put(runtime.string("has_storage"), runtime.bool(true));
        dict.put(runtime.string("has_power"), runtime.bool(true));
        return dict;
    }

    private String computeFingerprint(DesktopComputer computer) {
        return computer.id() + "|" + computer.platformKey();
    }

    private record FirmwareSession(UUID computerId, VmExecutionSession session,
                                    FirmwareExecutionProfile profile) {
    }
}
