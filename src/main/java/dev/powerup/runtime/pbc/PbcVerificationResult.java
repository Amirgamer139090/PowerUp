package dev.powerup.runtime.pbc;

import java.util.List;
import java.util.Objects;

public record PbcVerificationResult(List<PbcDiagnostic> diagnostics) {
    public PbcVerificationResult {
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }

    public boolean hasErrors() {
        return !diagnostics.isEmpty();
    }

    public boolean isValid() {
        return diagnostics.isEmpty();
    }
}
