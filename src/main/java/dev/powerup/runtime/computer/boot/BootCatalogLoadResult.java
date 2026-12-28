package dev.powerup.runtime.computer.boot;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Result of loading a boot catalog from storage. Corruption is explicit and never
 * silently becomes an empty valid catalog. */
public record BootCatalogLoadResult(Status status, Optional<BootCatalog> catalog,
                                    List<BootFailureDiagnostic> diagnostics) {
    public enum Status {
        FOUND,
        MISSING,
        CORRUPT
    }

    public BootCatalogLoadResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(catalog, "catalog");
        Objects.requireNonNull(diagnostics, "diagnostics");
        diagnostics = List.copyOf(diagnostics);
        if (status == Status.FOUND && catalog.isEmpty()) {
            throw new IllegalArgumentException("FOUND requires a catalog");
        }
        if (status != Status.FOUND && catalog.isPresent()) {
            throw new IllegalArgumentException("Only FOUND may carry a catalog");
        }
    }

    public static BootCatalogLoadResult found(BootCatalog catalog) {
        return new BootCatalogLoadResult(Status.FOUND, Optional.of(catalog), List.of());
    }

    public static BootCatalogLoadResult missing() {
        return new BootCatalogLoadResult(Status.MISSING, Optional.empty(), List.of());
    }

    public static BootCatalogLoadResult corrupt(List<BootFailureDiagnostic> diagnostics) {
        return new BootCatalogLoadResult(Status.CORRUPT, Optional.empty(), diagnostics);
    }
}
