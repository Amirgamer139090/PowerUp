package dev.powerup.runtime.computer.boot;

import dev.powerup.runtime.pkg.SemanticVersion;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Typed, validated handoff from the guest bootloader to a later OS loader stage.
 * OS-3 creates and validates this contract but does not implement the OS loader
 * or kernel. The host revalidates every field before any later stage executes.
 */
public record BootHandoff(BootEntryId entryId, String osId, SemanticVersion osVersion,
                          BootVolumeBinding volumeBinding, String loaderEntry, String kernelEntry,
                          long catalogGeneration, String hardwareFingerprint, String contentHash) {

    public BootHandoff {
        Objects.requireNonNull(entryId, "entryId");
        Objects.requireNonNull(osId, "osId");
        Objects.requireNonNull(osVersion, "osVersion");
        Objects.requireNonNull(volumeBinding, "volumeBinding");
        Objects.requireNonNull(loaderEntry, "loaderEntry");
        Objects.requireNonNull(kernelEntry, "kernelEntry");
        Objects.requireNonNull(hardwareFingerprint, "hardwareFingerprint");
        Objects.requireNonNull(contentHash, "contentHash");
        if (catalogGeneration < 0) {
            throw new IllegalArgumentException("Catalog generation must be non-negative");
        }
    }

    /** Creates a handoff from a selected catalog entry after host revalidation. */
    public static Optional<BootHandoff> fromEntry(BootEntry entry, BootVolumeBinding binding,
                                                  long catalogGeneration, BootHardwareView hardware) {
        if (entry == null) {
            return Optional.empty();
        }
        return Optional.of(new BootHandoff(entry.id(), entry.osId(), entry.osVersion(), binding,
                entry.loaderEntry(), entry.kernelEntry(), catalogGeneration,
                hardware.fingerprint(), entry.contentHash()));
    }

    /**
     * Revalidates a handoff against the current catalog and hardware profile.
     * Returns bounded diagnostics; an empty list means the handoff is valid.
     */
    public List<BootFailureDiagnostic> revalidate(BootCatalog catalog, BootHardwareView hardware) {
        List<BootFailureDiagnostic> diagnostics = new ArrayList<>();
        if (catalog.generation() != catalogGeneration) {
            diagnostics.add(BootFailureDiagnostic.of("STALE_CATALOG",
                    "Handoff catalog generation does not match the current catalog"));
        }
        Optional<BootEntry> entry = catalog.entry(entryId);
        if (entry.isEmpty()) {
            diagnostics.add(BootFailureDiagnostic.of("UNKNOWN_ENTRY",
                    "Handoff entry is not present in the current catalog"));
            return List.copyOf(diagnostics);
        }
        BootEntry current = entry.orElseThrow();
        if (!current.osId().equals(osId) || !current.osVersion().equals(osVersion)
                || !current.loaderEntry().equals(loaderEntry) || !current.kernelEntry().equals(kernelEntry)
                || !current.contentHash().equals(contentHash)) {
            diagnostics.add(BootFailureDiagnostic.of("HANDOFF_MISMATCH",
                    "Handoff fields do not match the current catalog entry"));
        }
        if (!hardware.fingerprint().equals(hardwareFingerprint)) {
            diagnostics.add(BootFailureDiagnostic.of("STALE_PROFILE",
                    "Hardware profile fingerprint changed since selection"));
        }
        return List.copyOf(diagnostics);
    }
}
