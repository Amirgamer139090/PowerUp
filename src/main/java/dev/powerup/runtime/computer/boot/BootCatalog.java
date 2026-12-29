package dev.powerup.runtime.computer.boot;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable, versioned boot catalog. Entries keep their deterministic catalog
 * order; selection applies its own deterministic priority and tie-breaking.
 *
 * <p>Invariants enforced at the canonical constructor:
 * <ul>
 *   <li>at most {@value #MAX_ENTRIES} entries with unique identities;</li>
 *   <li>at most one default entry; an explicit no-default catalog is representable
 *       (empty default reference and no entry flagged as default);</li>
 *   <li>the default reference, when present, must identify a default-flagged entry;</li>
 *   <li>non-negative generation and revisions.</li>
 * </ul>
 */
public record BootCatalog(long generation, List<BootEntry> entries, Optional<BootEntryId> defaultEntryId) {
    public static final int MAX_ENTRIES = 32;
    public static final int MAX_CATALOG_BYTES = 65_536;
    public static final int MAX_DIAGNOSTICS = 256;

    public BootCatalog {
        if (generation < 0) {
            throw new IllegalArgumentException("Generation must be non-negative");
        }
        Objects.requireNonNull(entries, "entries");
        Objects.requireNonNull(defaultEntryId, "defaultEntryId");
        if (entries.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("Too many boot entries");
        }
        entries = List.copyOf(entries);
        Set<BootEntryId> ids = new HashSet<>();
        BootEntryId flaggedDefault = null;
        for (BootEntry entry : entries) {
            Objects.requireNonNull(entry, "entry");
            if (!ids.add(entry.id())) {
                throw new IllegalArgumentException("Duplicate boot entry id: " + entry.id());
            }
            if (entry.defaultEntry()) {
                if (flaggedDefault != null) {
                    throw new IllegalArgumentException("Duplicate default boot entries");
                }
                flaggedDefault = entry.id();
            }
        }
        if (defaultEntryId.isPresent()) {
            BootEntryId expected = defaultEntryId.orElseThrow();
            if (flaggedDefault == null || !flaggedDefault.equals(expected) || !ids.contains(expected)) {
                throw new IllegalArgumentException("Default entry reference does not match a default entry");
            }
        } else if (flaggedDefault != null) {
            throw new IllegalArgumentException("Default entry flagged without a default reference");
        }
    }

    public BootCatalog(long generation, List<BootEntry> entries) {
        this(generation, entries, inferDefault(entries));
    }

    private static Optional<BootEntryId> inferDefault(List<BootEntry> entries) {
        Objects.requireNonNull(entries, "entries");
        BootEntryId found = null;
        for (BootEntry entry : entries) {
            if (entry.defaultEntry()) {
                if (found != null) {
                    throw new IllegalArgumentException("Duplicate default boot entries");
                }
                found = entry.id();
            }
        }
        return Optional.ofNullable(found);
    }

    public Optional<BootEntry> entry(BootEntryId id) {
        for (BootEntry entry : entries) {
            if (entry.id().equals(id)) {
                return Optional.of(entry);
            }
        }
        return Optional.empty();
    }

    public Optional<BootEntry> defaultEntry() {
        return defaultEntryId.flatMap(this::entry);
    }

    public List<BootEntry> recoveryEntries() {
        List<BootEntry> result = new ArrayList<>();
        for (BootEntry entry : entries) {
            if (entry.recoveryEntry()) {
                result.add(entry);
            }
        }
        return List.copyOf(result);
    }

    /** Validates catalog-wide invariants and returns bounded diagnostics. */
    public BootCatalogValidationResult validate() {
        List<BootFailureDiagnostic> diagnostics = new ArrayList<>();
        Set<BootEntryId> ids = new HashSet<>();
        int defaultCount = 0;
        for (BootEntry entry : entries) {
            if (!ids.add(entry.id())) {
                diagnostics.add(BootFailureDiagnostic.of("DUPLICATE_ENTRY_ID",
                        "Duplicate boot entry id: " + entry.id()));
            }
            if (entry.defaultEntry()) {
                defaultCount++;
            }
        }
        if (defaultCount > 1) {
            diagnostics.add(BootFailureDiagnostic.of("DUPLICATE_DEFAULT",
                    "More than one default boot entry"));
        }
        if (defaultEntryId.isPresent() && defaultEntryId.flatMap(this::entry).isEmpty()) {
            diagnostics.add(BootFailureDiagnostic.of("UNKNOWN_DEFAULT",
                    "Default entry reference is not present in the catalog"));
        }
        if (diagnostics.size() > MAX_DIAGNOSTICS) {
            diagnostics = new ArrayList<>(diagnostics.subList(0, MAX_DIAGNOSTICS));
        }
        return new BootCatalogValidationResult(diagnostics.isEmpty(), diagnostics);
    }
}
