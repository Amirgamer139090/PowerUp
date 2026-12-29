package dev.powerup.runtime.computer.volume;

import dev.powerup.runtime.computer.boot.BootFailureDiagnostic;
import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Generation-checked volume catalog persistence over the existing {@link StorageBackend}
 * infrastructure. The catalog is one bounded record at {@code data/volumes/catalog.bin} inside the
 * host-provided dedicated backend for one computer.
 *
 * <p>Updates use {@link StorageBackend#atomicReplace} with the expected record generation, followed by
 * read-back decode validation. A failed or conflicting update preserves the previous committed catalog;
 * an interrupted update never publishes a partially written record because the backend replacement is
 * atomic. A missing or corrupt record is explicit and is never interpreted as a valid empty catalog.
 */
public final class VolumeCatalogStorage {
    public static final StorageIdentifier CATALOG_RECORD = StorageIdentifier.of("data", "volumes/catalog.bin");

    private final StorageBackend backend;

    public VolumeCatalogStorage(StorageBackend backend) {
        this.backend = Objects.requireNonNull(backend, "backend");
    }

    /** Loads and validates the committed catalog. Missing and corrupt are explicit. */
    public CatalogLoadResult load() {
        if (!backend.exists(CATALOG_RECORD)) {
            return CatalogLoadResult.missing();
        }
        final byte[] record;
        try {
            record = backend.read(CATALOG_RECORD);
        } catch (RuntimeException error) {
            return CatalogLoadResult.corrupt(List.of(
                    BootFailureDiagnostic.of("STORAGE_UNAVAILABLE", "Volume catalog could not be read")));
        }
        try {
            return CatalogLoadResult.found(VolumeCatalogCodec.decode(record));
        } catch (IllegalArgumentException error) {
            return CatalogLoadResult.corrupt(List.of(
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
     * Atomically stores a catalog whose domain generation must equal {@code expectedGeneration + 1}.
     * The first catalog (no existing record) must have generation 1. Read-back validation confirms
     * the committed bytes.
     */
    public CatalogStoreResult store(VolumeCatalog catalog, long expectedGeneration) {
        Objects.requireNonNull(catalog, "catalog");
        if (catalog.generation() != expectedGeneration + 1) {
            return CatalogStoreResult.failure(List.of(BootFailureDiagnostic.of(
                    "GENERATION_MISMATCH", "Catalog generation must be expected generation + 1")));
        }
        final byte[] encoded;
        try {
            encoded = VolumeCatalogCodec.encode(catalog);
        } catch (IllegalArgumentException error) {
            return CatalogStoreResult.failure(List.of(BootFailureDiagnostic.of(
                    "CATALOG_INVALID", error.getMessage())));
        }
        try {
            if (backend.exists(CATALOG_RECORD)) {
                if (currentGeneration() != expectedGeneration) {
                    return CatalogStoreResult.failure(List.of(BootFailureDiagnostic.of(
                            "GENERATION_CONFLICT", "Volume catalog generation conflict")));
                }
                backend.atomicReplace(CATALOG_RECORD, encoded, expectedGeneration);
            } else {
                if (expectedGeneration != 0) {
                    return CatalogStoreResult.failure(List.of(BootFailureDiagnostic.of(
                            "GENERATION_CONFLICT", "Volume catalog was created concurrently")));
                }
                backend.write(CATALOG_RECORD, encoded);
            }
        } catch (StorageException error) {
            return CatalogStoreResult.failure(List.of(BootFailureDiagnostic.of(
                    "STORAGE_WRITE_FAILED", error.code())));
        } catch (RuntimeException error) {
            return CatalogStoreResult.failure(List.of(BootFailureDiagnostic.of(
                    "STORAGE_WRITE_FAILED", "Volume catalog write failed")));
        }
        CatalogLoadResult reload = load();
        if (reload.status() != CatalogLoadResult.Status.FOUND
                || !reload.catalog().orElseThrow().equals(catalog)) {
            return CatalogStoreResult.failure(List.of(BootFailureDiagnostic.of(
                    "READBACK_MISMATCH", "Committed volume catalog failed read-back validation")));
        }
        return CatalogStoreResult.stored(catalog);
    }

    /** Result of loading the volume catalog. */
    public record CatalogLoadResult(Status status, Optional<VolumeCatalog> catalog,
                                    List<BootFailureDiagnostic> diagnostics) {
        public enum Status {
            FOUND,
            MISSING,
            CORRUPT
        }

        public CatalogLoadResult {
            Objects.requireNonNull(catalog, "catalog");
            Objects.requireNonNull(diagnostics, "diagnostics");
            diagnostics = List.copyOf(diagnostics);
        }

        static CatalogLoadResult found(VolumeCatalog catalog) {
            return new CatalogLoadResult(Status.FOUND, Optional.of(catalog), List.of());
        }

        static CatalogLoadResult missing() {
            return new CatalogLoadResult(Status.MISSING, Optional.empty(), List.of());
        }

        static CatalogLoadResult corrupt(List<BootFailureDiagnostic> diagnostics) {
            return new CatalogLoadResult(Status.CORRUPT, Optional.empty(), diagnostics);
        }
    }

    /** Result of an atomic catalog store. */
    public record CatalogStoreResult(boolean stored, Optional<VolumeCatalog> catalog,
                                     List<BootFailureDiagnostic> diagnostics) {
        public CatalogStoreResult {
            Objects.requireNonNull(catalog, "catalog");
            Objects.requireNonNull(diagnostics, "diagnostics");
            diagnostics = List.copyOf(diagnostics);
        }

        static CatalogStoreResult stored(VolumeCatalog catalog) {
            return new CatalogStoreResult(true, Optional.of(catalog), List.of());
        }

        static CatalogStoreResult failure(List<BootFailureDiagnostic> diagnostics) {
            return new CatalogStoreResult(false, Optional.empty(), diagnostics);
        }
    }
}
