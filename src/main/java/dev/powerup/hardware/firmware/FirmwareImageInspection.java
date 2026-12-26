package dev.powerup.hardware.firmware;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record FirmwareImageInspection(FirmwareImageInstallation installation,
                                      Optional<FirmwareImageMetadata> metadata,
                                      FirmwareIntegrityStatus integrityStatus,
                                      List<FirmwareDiagnostic> diagnostics) {
    public FirmwareImageInspection {
        Objects.requireNonNull(installation, "installation");
        Objects.requireNonNull(metadata, "metadata");
        Objects.requireNonNull(integrityStatus, "integrityStatus");
        Objects.requireNonNull(diagnostics, "diagnostics");
        diagnostics = List.copyOf(diagnostics);
        if (diagnostics.size() > FirmwareLimits.MAX_DIAGNOSTICS
                || integrityStatus == FirmwareIntegrityStatus.VERIFIED && metadata.isEmpty()
                || integrityStatus == FirmwareIntegrityStatus.CORRUPT && metadata.isPresent()) {
            throw new IllegalArgumentException("Inconsistent firmware image inspection");
        }
    }
}
