package dev.powerup.runtime.computer.boot;

import java.util.List;
import java.util.Objects;

/** Result of validating a boot catalog, with bounded deterministic diagnostics. */
public record BootCatalogValidationResult(boolean valid, List<BootFailureDiagnostic> diagnostics) {
    public BootCatalogValidationResult {
        Objects.requireNonNull(diagnostics, "diagnostics");
        if (diagnostics.size() > BootCatalog.MAX_DIAGNOSTICS) {
            throw new IllegalArgumentException("Too many diagnostics");
        }
        diagnostics = List.copyOf(diagnostics);
    }

    public static BootCatalogValidationResult success() {
        return new BootCatalogValidationResult(true, List.of());
    }

    public static BootCatalogValidationResult invalid(List<BootFailureDiagnostic> diagnostics) {
        return new BootCatalogValidationResult(false, diagnostics);
    }
}
