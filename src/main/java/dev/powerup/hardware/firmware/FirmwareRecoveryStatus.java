package dev.powerup.hardware.firmware;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record FirmwareRecoveryStatus(Optional<FirmwareImageInstallation> installation,
                                     Optional<FirmwareImageMetadata> metadata, boolean available,
                                     List<FirmwareDiagnostic> diagnostics) {
    public FirmwareRecoveryStatus {
        Objects.requireNonNull(installation, "installation");
        Objects.requireNonNull(metadata, "metadata");
        Objects.requireNonNull(diagnostics, "diagnostics");
        diagnostics = List.copyOf(diagnostics);
        if (diagnostics.size() > FirmwareLimits.MAX_DIAGNOSTICS || available
                && (installation.isEmpty() || metadata.isEmpty())) {
            throw new IllegalArgumentException("Inconsistent firmware recovery status");
        }
    }
}
