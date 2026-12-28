package dev.powerup.runtime.computer.boot;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Host-side boot-catalog manager. Owns the generation policy: a catalog's domain
 * generation always equals its storage record generation, updates are optimistic
 * (expected current generation + 1), and every committed update is read back and
 * validated. Reload reconstruction goes through the same strict decoder, so a
 * corrupt record is never replaced with an empty valid catalog.
 */
public final class BootCatalogManager {
    private final BootCatalogStorage storage;

    public BootCatalogManager(BootCatalogStorage storage) {
        this.storage = Objects.requireNonNull(storage, "storage");
    }

    public static BootCatalogManager open(Function<BootVolumeBinding, dev.powerup.runtime.storage.StorageBackend> backendFactory,
                                          BootVolumeBinding binding) {
        Objects.requireNonNull(backendFactory, "backendFactory");
        Objects.requireNonNull(binding, "binding");
        return new BootCatalogManager(new BootCatalogStorage(
                Objects.requireNonNull(backendFactory.apply(binding), "backend"), binding));
    }

    public BootVolumeBinding binding() {
        return storage.binding();
    }

    /** Loads the committed catalog, or an explicit missing/corrupt result. */
    public BootCatalogLoadResult load() {
        return storage.load();
    }

    /** Current committed generation, or 0 when no catalog exists. */
    public long currentGeneration() {
        return storage.currentGeneration();
    }

    /**
     * Atomically replaces the catalog with {@code entries} at generation
     * {@code current + 1}. Fails without changing the committed catalog on
     * generation conflict, invalid content, or storage failure.
     */
    public BootCatalogStorage.BootCatalogStoreResult replace(List<BootEntry> entries,
                                                             Optional<BootEntryId> defaultEntryId) {
        long current = currentGeneration();
        BootCatalog catalog;
        try {
            catalog = new BootCatalog(current + 1, entries, defaultEntryId);
        } catch (IllegalArgumentException error) {
            return new BootCatalogStorage.BootCatalogStoreResult(false, Optional.empty(), List.of(
                    BootFailureDiagnostic.of("CATALOG_INVALID", error.getMessage())));
        }
        BootCatalogValidationResult validation = catalog.validate();
        if (!validation.valid()) {
            return new BootCatalogStorage.BootCatalogStoreResult(false, Optional.empty(), validation.diagnostics());
        }
        return storage.store(catalog, current);
    }
}
