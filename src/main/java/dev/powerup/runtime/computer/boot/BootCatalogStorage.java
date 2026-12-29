package dev.powerup.runtime.computer.boot;

import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Generation-checked catalog persistence over the existing {@link StorageBackend}
 * infrastructure. The catalog is one bounded record at {@code data/boot/catalog.bin}
 * inside the host-provided dedicated boot backend.
 *
 * <p>Updates use {@link StorageBackend#atomicReplace} with the expected record
 * generation, followed by read-back decode validation. A failed or conflicting
 * update preserves the previous committed catalog; an interrupted update never
 * publishes a partially written record because the backend replacement is atomic.
 * No live Java, VM, scheduler, world, or player objects are persisted.
 */
public final class BootCatalogStorage {
    public static final StorageIdentifier CATALOG_RECORD = StorageIdentifier.of("data", "boot/catalog.bin");

    private final StorageBackend backend;
    private final BootVolumeBinding binding;

    public BootCatalogStorage(StorageBackend backend, BootVolumeBinding binding) {
        this.backend = Objects.requireNonNull(backend, "backend");
        this.binding = Objects.requireNonNull(binding, "binding");
    }

    public BootVolumeBinding binding() {
        return binding;
    }

    /** Loads and validates the committed catalog. Missing and corrupt are explicit. */
    public BootCatalogLoadResult load() {
        if (!backend.exists(CATALOG_RECORD)) {
            return BootCatalogLoadResult.missing();
        }
        final byte[] record;
        try {
            record = backend.read(CATALOG_RECORD);
        } catch (RuntimeException error) {
            return BootCatalogLoadResult.corrupt(List.of(
                    BootFailureDiagnostic.of("STORAGE_UNAVAILABLE", "Boot catalog could not be read")));
        }
        try {
            BootCatalog catalog = BootCatalogCodec.decode(record);
            BootCatalogValidationResult validation = catalog.validate();
            if (!validation.valid()) {
                return BootCatalogLoadResult.corrupt(validation.diagnostics());
            }
            return BootCatalogLoadResult.found(catalog);
        } catch (IllegalArgumentException error) {
            return BootCatalogLoadResult.corrupt(List.of(
                    BootFailureDiagnostic.of("CATALOG_CORRUPT", error.getMessage())));
        }
    }

    /** Current committed record generation, or 0 when no catalog exists. */
    public long currentGeneration() {
        if (!backend.exists(CATALOG_RECORD)) {
            return 0;
        }
        return backend.metadata(CATALOG_RECORD).generation();
    }

    /**
     * Atomically stores a catalog whose domain generation must equal
     * {@code expectedGeneration + 1}. The first catalog (no existing record) must
     * have generation 1. Read-back validation confirms the committed bytes.
     *
     * @return the committed catalog on success, or a diagnostic on conflict/failure
     */
    public BootCatalogStoreResult store(BootCatalog catalog, long expectedGeneration) {
        Objects.requireNonNull(catalog, "catalog");
        if (catalog.generation() != expectedGeneration + 1) {
            return BootCatalogStoreResult.failure(List.of(BootFailureDiagnostic.of(
                    "GENERATION_MISMATCH", "Catalog generation must be expected generation + 1")));
        }
        final byte[] encoded;
        try {
            encoded = BootCatalogCodec.encode(catalog);
        } catch (IllegalArgumentException error) {
            return BootCatalogStoreResult.failure(List.of(
                    BootFailureDiagnostic.of("CATALOG_INVALID", error.getMessage())));
        }
        try {
            if (backend.exists(CATALOG_RECORD)) {
                if (currentGeneration() != expectedGeneration) {
                    return BootCatalogStoreResult.failure(List.of(BootFailureDiagnostic.of(
                            "GENERATION_CONFLICT", "Boot catalog generation conflict")));
                }
                backend.atomicReplace(CATALOG_RECORD, encoded, expectedGeneration);
            } else {
                if (expectedGeneration != 0) {
                    return BootCatalogStoreResult.failure(List.of(BootFailureDiagnostic.of(
                            "GENERATION_CONFLICT", "Boot catalog was created concurrently")));
                }
                backend.write(CATALOG_RECORD, encoded);
            }
        } catch (StorageException error) {
            return BootCatalogStoreResult.failure(List.of(
                    BootFailureDiagnostic.of("STORAGE_WRITE_FAILED", error.code())));
        } catch (RuntimeException error) {
            return BootCatalogStoreResult.failure(List.of(
                    BootFailureDiagnostic.of("STORAGE_WRITE_FAILED", "Boot catalog write failed")));
        }
        // Read-back validation: the committed record must decode to the same catalog.
        BootCatalogLoadResult reload = load();
        if (reload.status() != BootCatalogLoadResult.Status.FOUND
                || !reload.catalog().orElseThrow().equals(catalog)) {
            return BootCatalogStoreResult.failure(List.of(BootFailureDiagnostic.of(
                    "READBACK_MISMATCH", "Committed boot catalog failed read-back validation")));
        }
        return BootCatalogStoreResult.stored(catalog);
    }

    /** Result of an atomic catalog store. */
    public record BootCatalogStoreResult(boolean stored, Optional<BootCatalog> catalog,
                                         List<BootFailureDiagnostic> diagnostics) {
        public BootCatalogStoreResult {
            Objects.requireNonNull(catalog, "catalog");
            Objects.requireNonNull(diagnostics, "diagnostics");
            diagnostics = List.copyOf(diagnostics);
        }

        private static BootCatalogStoreResult stored(BootCatalog catalog) {
            return new BootCatalogStoreResult(true, Optional.of(catalog), List.of());
        }

        private static BootCatalogStoreResult failure(List<BootFailureDiagnostic> diagnostics) {
            return new BootCatalogStoreResult(false, Optional.empty(), diagnostics);
        }
    }
}
