package dev.powerup.blueprint;

import java.util.List;
import java.util.Objects;

public record BlueprintValidationResult(List<BlueprintDiagnostic> diagnostics) {
    public BlueprintValidationResult {
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }

    public boolean hasErrors() {
        return !diagnostics.isEmpty();
    }

    public boolean isValid() {
        return diagnostics.isEmpty();
    }
}
