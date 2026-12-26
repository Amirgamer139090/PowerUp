package dev.powerup.hardware.firmware;

import java.util.List;
import java.util.Objects;

public record FirmwareCompatibilityResult(FirmwareCompatibilityStatus status,
                                          List<FirmwareDiagnostic> diagnostics) {
    public FirmwareCompatibilityResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(diagnostics, "diagnostics");
        diagnostics = List.copyOf(diagnostics);
        if (diagnostics.size() > FirmwareLimits.MAX_DIAGNOSTICS) {
            throw new IllegalArgumentException("Too many firmware compatibility diagnostics");
        }
    }

    public static FirmwareCompatibilityResult compatible() {
        return new FirmwareCompatibilityResult(FirmwareCompatibilityStatus.COMPATIBLE, List.of());
    }
}
