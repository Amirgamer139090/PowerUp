package dev.powerup.hardware.firmware;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Structured result of a firmware startup attempt.
 *
 * <p>Produced by the host-side {@link FirmwareExecutionCoordinator} after
 * executing PIOS (or custom firmware) through the canonical runtime.
 * Contains the guest's structured startup result plus host-side diagnostics.
 */
public record FirmwareStartupResult(FirmwareStartupStatus status,
                                    Optional<String> guestStatus,
                                    List<String> guestChecks,
                                    boolean guestReady,
                                    int firmwareVersion,
                                    List<FirmwareDiagnostic> hostDiagnostics,
                                    long instructionsUsed,
                                    long memoryUsedBytes,
                                    String failureCode,
                                    String failureMessage) {

    public FirmwareStartupResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(guestStatus, "guestStatus");
        guestChecks = List.copyOf(Objects.requireNonNull(guestChecks, "guestChecks"));
        hostDiagnostics = List.copyOf(Objects.requireNonNull(hostDiagnostics, "hostDiagnostics"));
        Objects.requireNonNull(failureCode, "failureCode");
        Objects.requireNonNull(failureMessage, "failureMessage");
        if (instructionsUsed < 0 || memoryUsedBytes < 0) {
            throw new IllegalArgumentException("Resource usage must be non-negative");
        }
    }

    public static FirmwareStartupResult success(String guestStatus, List<String> guestChecks,
                                                 boolean guestReady, int firmwareVersion,
                                                 long instructionsUsed, long memoryUsedBytes) {
        return new FirmwareStartupResult(
                FirmwareStartupStatus.READY,
                Optional.of(guestStatus),
                guestChecks,
                guestReady,
                firmwareVersion,
                List.of(),
                instructionsUsed,
                memoryUsedBytes,
                "",
                ""
        );
    }

    /**
     * Creates a result indicating the firmware session was registered
     * but has not yet executed to completion.
     */
    public static FirmwareStartupResult registered(long instructionsUsed, long memoryUsedBytes) {
        return new FirmwareStartupResult(
                FirmwareStartupStatus.REGISTERED,
                Optional.empty(),
                List.of(),
                false,
                0,
                List.of(),
                instructionsUsed,
                memoryUsedBytes,
                "",
                ""
        );
    }

    public static FirmwareStartupResult failure(FirmwareStartupStatus status, String failureCode,
                                                 String failureMessage,
                                                 List<FirmwareDiagnostic> diagnostics) {
        return new FirmwareStartupResult(
                status,
                Optional.empty(),
                List.of(),
                false,
                0,
                diagnostics,
                0,
                0,
                failureCode,
                failureMessage
        );
    }

    public boolean isReady() {
        return status == FirmwareStartupStatus.READY && guestReady;
    }

    public boolean isFailure() {
        return status == FirmwareStartupStatus.FAILED
                || status == FirmwareStartupStatus.INCOMPATIBLE
                || status == FirmwareStartupStatus.TERMINATED
                || status == FirmwareStartupStatus.TIMEOUT;
    }
}
