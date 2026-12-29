package dev.powerup.runtime.computer.release;

import dev.powerup.runtime.computer.boot.BootFailureDiagnostic;
import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Generation-checked installation catalog persistence over the existing {@link StorageBackend}
 * infrastructure, at {@code data/volumes/installations.bin} inside the host-provided dedicated
 * backend for one computer. Updates use {@link StorageBackend#atomicReplace} with the expected
 * generation plus read-back validation; a failed or conflicting update preserves the previous
 * committed catalog. Missing and corrupt records are explicit and never decode as an empty catalog.
 */
public final class InstallationCatalogStorage {
    public static final StorageIdentifier CATALOG_RECORD = StorageIdentifier.of("data", "volumes/installations.bin");

    private final StorageBackend backend;

    public InstallationCatalogStorage(StorageBackend backend) {
        this.backend = Objects.requireNonNull(backend, "backend");
    }

    public LoadResult load() {
        if (!backend.exists(CATALOG_RECORD)) {
            return LoadResult.missing();
        }
        final byte[] record;
        try {
            record = backend.read(CATALOG_RECORD);
        } catch (RuntimeException error) {
            return LoadResult.corrupt(List.of(BootFailureDiagnostic.of("STORAGE_UNAVAILABLE",
                    "Installation catalog could not be read")));
        }
        try {
            return LoadResult.found(InstallationCatalogCodec.decode(record));
        } catch (IllegalArgumentException error) {
            return LoadResult.corrupt(List.of(BootFailureDiagnostic.of("CATALOG_CORRUPT", error.getMessage())));
        }
    }

    public long currentGeneration() {
        if (!backend.exists(CATALOG_RECORD)) {
            return 0;
        }
        return backend.metadata(CATALOG_RECORD).generation();
    }

    /** Atomically stores a catalog whose generation must equal expectedGeneration + 1. */
    public StoreResult store(InstallationCatalog catalog, long expectedGeneration) {
        Objects.requireNonNull(catalog, "catalog");
        if (catalog.generation() != expectedGeneration + 1) {
            return StoreResult.failure(List.of(BootFailureDiagnostic.of("GENERATION_MISMATCH",
                    "Catalog generation must be expected generation + 1")));
        }
        final byte[] encoded;
        try {
            encoded = InstallationCatalogCodec.encode(catalog);
        } catch (IllegalArgumentException error) {
            return StoreResult.failure(List.of(BootFailureDiagnostic.of("CATALOG_INVALID", error.getMessage())));
        }
        try {
            if (backend.exists(CATALOG_RECORD)) {
                if (currentGeneration() != expectedGeneration) {
                    return StoreResult.failure(List.of(BootFailureDiagnostic.of("GENERATION_CONFLICT",
                            "Installation catalog generation conflict")));
                }
                backend.atomicReplace(CATALOG_RECORD, encoded, expectedGeneration);
            } else {
                if (expectedGeneration != 0) {
                    return StoreResult.failure(List.of(BootFailureDiagnostic.of("GENERATION_CONFLICT",
                            "Installation catalog was created concurrently")));
                }
                backend.write(CATALOG_RECORD, encoded);
            }
        } catch (StorageException error) {
            return StoreResult.failure(List.of(BootFailureDiagnostic.of("STORAGE_WRITE_FAILED", error.code())));
        } catch (RuntimeException error) {
            return StoreResult.failure(List.of(BootFailureDiagnostic.of("STORAGE_WRITE_FAILED",
                    "Installation catalog write failed")));
        }
        LoadResult reload = load();
        if (reload.status() != LoadResult.Status.FOUND
                || !reload.catalog().orElseThrow().equals(catalog)) {
            return StoreResult.failure(List.of(BootFailureDiagnostic.of("READBACK_MISMATCH",
                    "Committed installation catalog failed read-back validation")));
        }
        return StoreResult.stored(catalog);
    }

    public record LoadResult(Status status, Optional<InstallationCatalog> catalog,
                             List<BootFailureDiagnostic> diagnostics) {
        public enum Status {
            FOUND,
            MISSING,
            CORRUPT
        }

        public LoadResult {
            Objects.requireNonNull(catalog, "catalog");
            Objects.requireNonNull(diagnostics, "diagnostics");
            diagnostics = List.copyOf(diagnostics);
        }

        static LoadResult found(InstallationCatalog catalog) {
            return new LoadResult(Status.FOUND, Optional.of(catalog), List.of());
        }

        static LoadResult missing() {
            return new LoadResult(Status.MISSING, Optional.empty(), List.of());
        }

        static LoadResult corrupt(List<BootFailureDiagnostic> diagnostics) {
            return new LoadResult(Status.CORRUPT, Optional.empty(), diagnostics);
        }
    }

    public record StoreResult(boolean stored, Optional<InstallationCatalog> catalog,
                              List<BootFailureDiagnostic> diagnostics) {
        public StoreResult {
            Objects.requireNonNull(catalog, "catalog");
            Objects.requireNonNull(diagnostics, "diagnostics");
            diagnostics = List.copyOf(diagnostics);
        }

        static StoreResult stored(InstallationCatalog catalog) {
            return new StoreResult(true, Optional.of(catalog), List.of());
        }

        static StoreResult failure(List<BootFailureDiagnostic> diagnostics) {
            return new StoreResult(false, Optional.empty(), diagnostics);
        }
    }
}
