package dev.powerup.hardware;

import java.util.List;
import java.util.Objects;

public record HardwareValidationResult(List<HardwareDiagnostic> diagnostics) {
    public HardwareValidationResult {
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }

    public static HardwareValidationResult empty() {
        return new HardwareValidationResult(List.of());
    }

    public boolean valid() {
        return diagnostics.isEmpty();
    }
}
