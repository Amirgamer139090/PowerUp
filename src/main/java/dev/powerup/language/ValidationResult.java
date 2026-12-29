package dev.powerup.language;

import java.util.List;
import java.util.Objects;

public record ValidationResult(List<ValidationDiagnostic> diagnostics) {
    public ValidationResult {
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }

    public boolean hasErrors() {
        return !diagnostics.isEmpty();
    }

    public boolean isValid() {
        return diagnostics.isEmpty();
    }
}
