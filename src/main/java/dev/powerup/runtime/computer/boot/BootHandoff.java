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
     * Strong revalidation for OS-4 and later stages: revalidates against the current
     * authoritative catalog, the current authoritative volume binding, the current
     * hardware profile, and re-reads the selected executable content through the
     * host-provided content source — recomputing and verifying the content hash,
     * decoding and verifying the PBC again with the canonical verifier, and verifying
     * the requested entry-point identity. Unknown bindings, changed content, stale
     * generations, missing content, and changed hardware are all rejected.
     */
    public List<BootFailureDiagnostic> revalidate(BootCatalog catalog, BootHardwareView hardware,
                                                  BootVolumeBinding currentBinding,
                                                  BootContentSource contentSource) {
        List<BootFailureDiagnostic> diagnostics = new ArrayList<>(revalidate(catalog, hardware));
        if (!volumeBinding.equals(currentBinding)) {
            diagnostics.add(BootFailureDiagnostic.of("BINDING_MISMATCH",
                    "Handoff volume binding does not match the current authoritative binding"));
        }
        Optional<BootEntry> entry = catalog.entry(entryId);
        if (entry.isEmpty()) {
            diagnostics.add(BootFailureDiagnostic.of("UNKNOWN_ENTRY",
                    "Handoff entry is not present in the current catalog"));
            return List.copyOf(diagnostics);
        }
        if (contentSource == null) {
            diagnostics.add(BootFailureDiagnostic.of("CONTENT_SOURCE_UNAVAILABLE",
                    "No content source is available to revalidate executable content"));
            return List.copyOf(diagnostics);
        }
        Optional<byte[]> content = contentSource.loaderContent(entry.orElseThrow());
        if (content.isEmpty()) {
            diagnostics.add(BootFailureDiagnostic.of("MISSING_OS_IMAGE",
                    "Selected executable content is not available"));
            return List.copyOf(diagnostics);
        }
        byte[] bytes = content.orElseThrow();
        if (!contentHash.equals(BootloaderProvisioner.sha256Hex(bytes))
                || !entry.orElseThrow().contentHash().equals(BootloaderProvisioner.sha256Hex(bytes))) {
            diagnostics.add(BootFailureDiagnostic.of("CONTENT_INTEGRITY",
                    "Re-read executable content hash does not match the handoff or catalog entry"));
            return List.copyOf(diagnostics);
        }
        dev.powerup.runtime.pbc.PbcDecodingResult decoded = dev.powerup.runtime.pbc.PbcCodec.decode(
                bytes, dev.powerup.runtime.pbc.PbcVerificationProfile.defaults());
        if (!decoded.isSuccess()) {
            diagnostics.add(BootFailureDiagnostic.of("LOADER_PBC_CORRUPT",
                    "Re-read executable PBC failed decoding"));
            return List.copyOf(diagnostics);
        }
        if (!dev.powerup.runtime.pbc.PbcVerifier.verify(decoded.moduleOrThrow(),
                dev.powerup.runtime.pbc.PbcVerificationProfile.defaults()).isValid()) {
            diagnostics.add(BootFailureDiagnostic.of("LOADER_PBC_INVALID",
                    "Re-read executable PBC failed canonical verification"));
            return List.copyOf(diagnostics);
        }
        if (!hasFunction(decoded.moduleOrThrow(), loaderEntry)) {
            diagnostics.add(BootFailureDiagnostic.of("INVALID_ENTRY_POINT",
                    "Requested loader entry point is not present in the re-read module"));
        }
        return List.copyOf(diagnostics);
    }

    private static boolean hasFunction(dev.powerup.runtime.pbc.PbcModule module, String name) {
        for (dev.powerup.runtime.pbc.PbcModule.Function function : module.functions()) {
            long nameIndex = function.nameIndex();
            if (nameIndex >= 0 && nameIndex < module.names().size()) {
                String functionName = new String(module.names().get((int) nameIndex).utf8(),
                        java.nio.charset.StandardCharsets.UTF_8);
                if (functionName.equals(name)) {
                    return true;
                }
            }
        }
        return false;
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
