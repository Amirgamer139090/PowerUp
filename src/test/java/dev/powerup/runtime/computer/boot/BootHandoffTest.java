package dev.powerup.runtime.computer.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.computer.SourceCompiler;
import dev.powerup.runtime.pkg.SemanticVersion;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** OS-4 regression tests for the strong {@link BootHandoff#revalidate} correction:
 *  content re-read, hash recomputation, canonical PBC decode/verify, entry-point
 *  identity, binding, generation, and hardware fingerprint checks. */
class BootHandoffTest {
    private static final UUID COMPUTER = UUID.nameUUIDFromBytes("handoff-computer".getBytes(StandardCharsets.UTF_8));
    private static final UUID OTHER_COMPUTER = UUID.nameUUIDFromBytes("handoff-other".getBytes(StandardCharsets.UTF_8));
    private static final UUID OWNER = UUID.nameUUIDFromBytes("handoff-owner".getBytes(StandardCharsets.UTF_8));
    private static final BootVolumeBinding BINDING = new BootVolumeBinding(COMPUTER, OWNER);
    private static final BootVolumeBinding OTHER_BINDING = new BootVolumeBinding(OTHER_COMPUTER, OWNER);
    private static final String FINGERPRINT = "hw-fp-1";

    private static BootHardwareView hardware() {
        return new BootHardwareView("DESKTOP", "X86_64", 16L << 30, 1L << 40,
                Set.of("system", "time"), 1, FINGERPRINT);
    }

    private static byte[] loaderPbc() {
        SourceCompilationResult result = SourceCompiler.compile(
                "def loader_main():\n    return 0\n", "handoff-loader-test", VmExecutionProfile.defaults());
        assertTrue(result.success(), result.diagnostics().toString());
        return result.pbc();
    }

    private static BootEntry entry(String id, String loaderEntry, byte[] content) {
        return new BootEntry(BootEntryId.of(id), "test-os-" + id, SemanticVersion.of(1, 0, 0), "vol-" + id,
                loaderEntry, "kernel_main", 10, true, 100, Set.of(), Set.of(), 0, 0, Set.of(),
                false, BootRecoveryFallback.NONE, BootloaderProvisioner.sha256Hex(content), 1);
    }

    private static BootCatalog catalog(BootEntry... entries) {
        return new BootCatalog(1, List.of(entries));
    }

    private static BootContentSource contentSource(Map<BootEntryId, byte[]> contents) {
        return entry -> Optional.ofNullable(contents.get(entry.id()));
    }

    private static Map<BootEntryId, byte[]> contents(BootEntry... entries) {
        Map<BootEntryId, byte[]> map = new HashMap<>();
        for (BootEntry entry : entries) {
            map.put(entry.id(), loaderPbc());
        }
        return map;
    }

    private static List<BootFailureDiagnostic> strong(BootHandoff handoff, BootCatalog catalog,
                                                      BootHardwareView hardware, BootVolumeBinding binding,
                                                      BootContentSource source) {
        return handoff.revalidate(catalog, hardware, binding, source);
    }

    private static boolean hasCode(List<BootFailureDiagnostic> diagnostics, String code) {
        return diagnostics.stream().anyMatch(d -> d.code().equals(code));
    }

    @Test
    void validHandoffStrongRevalidateReturnsNoDiagnostics() {
        BootEntry entry = entry("alpha", "loader_main", loaderPbc());
        BootCatalog catalog = catalog(entry);
        BootHandoff handoff = BootHandoff.fromEntry(entry, BINDING, catalog.generation(), hardware()).orElseThrow();
        List<BootFailureDiagnostic> diagnostics = strong(handoff, catalog, hardware(), BINDING,
                contentSource(contents(entry)));
        assertTrue(diagnostics.isEmpty(), diagnostics.toString());
    }

    @Test
    void strongRevalidateRejectsStaleCatalogGeneration() {
        BootEntry entry = entry("alpha", "loader_main", loaderPbc());
        BootHandoff handoff = BootHandoff.fromEntry(entry, BINDING, 1, hardware()).orElseThrow();
        BootCatalog stale = new BootCatalog(2, List.of(entry));
        List<BootFailureDiagnostic> diagnostics = strong(handoff, stale, hardware(), BINDING,
                contentSource(contents(entry)));
        assertTrue(hasCode(diagnostics, "STALE_CATALOG"), diagnostics.toString());
    }

    @Test
    void strongRevalidateRejectsChangedBinding() {
        BootEntry entry = entry("alpha", "loader_main", loaderPbc());
        BootCatalog catalog = catalog(entry);
        BootHandoff handoff = BootHandoff.fromEntry(entry, BINDING, catalog.generation(), hardware()).orElseThrow();
        List<BootFailureDiagnostic> diagnostics = strong(handoff, catalog, hardware(), OTHER_BINDING,
                contentSource(contents(entry)));
        assertTrue(hasCode(diagnostics, "BINDING_MISMATCH"), diagnostics.toString());
    }

    @Test
    void strongRevalidateRejectsChangedHardwareFingerprint() {
        BootEntry entry = entry("alpha", "loader_main", loaderPbc());
        BootCatalog catalog = catalog(entry);
        BootHandoff handoff = BootHandoff.fromEntry(entry, BINDING, catalog.generation(), hardware()).orElseThrow();
        BootHardwareView changed = new BootHardwareView("DESKTOP", "X86_64", 16L << 30, 1L << 40,
                Set.of("system", "time"), 1, "hw-fp-2");
        List<BootFailureDiagnostic> diagnostics = strong(handoff, catalog, changed, BINDING,
                contentSource(contents(entry)));
        assertTrue(hasCode(diagnostics, "STALE_PROFILE"), diagnostics.toString());
    }

    @Test
    void strongRevalidateRejectsChangedContent() {
        BootEntry entry = entry("alpha", "loader_main", loaderPbc());
        BootCatalog catalog = catalog(entry);
        BootHandoff handoff = BootHandoff.fromEntry(entry, BINDING, catalog.generation(), hardware()).orElseThrow();
        byte[] tampered = loaderPbc();
        tampered[tampered.length - 1] ^= 0x5A;
        Map<BootEntryId, byte[]> tamperedContents = new HashMap<>();
        tamperedContents.put(entry.id(), tampered);
        List<BootFailureDiagnostic> diagnostics = strong(handoff, catalog, hardware(), BINDING,
                contentSource(tamperedContents));
        assertTrue(hasCode(diagnostics, "CONTENT_INTEGRITY"), diagnostics.toString());
    }

    @Test
    void strongRevalidateRejectsMissingContent() {
        BootEntry entry = entry("alpha", "loader_main", loaderPbc());
        BootCatalog catalog = catalog(entry);
        BootHandoff handoff = BootHandoff.fromEntry(entry, BINDING, catalog.generation(), hardware()).orElseThrow();
        List<BootFailureDiagnostic> diagnostics = strong(handoff, catalog, hardware(), BINDING,
                contentSource(Map.of()));
        assertTrue(hasCode(diagnostics, "MISSING_OS_IMAGE"), diagnostics.toString());
    }

    @Test
    void strongRevalidateRejectsNullContentSource() {
        BootEntry entry = entry("alpha", "loader_main", loaderPbc());
        BootCatalog catalog = catalog(entry);
        BootHandoff handoff = BootHandoff.fromEntry(entry, BINDING, catalog.generation(), hardware()).orElseThrow();
        List<BootFailureDiagnostic> diagnostics = strong(handoff, catalog, hardware(), BINDING, null);
        assertTrue(hasCode(diagnostics, "CONTENT_SOURCE_UNAVAILABLE"), diagnostics.toString());
    }

    @Test
    void strongRevalidateRejectsCorruptLoaderPbc() {
        byte[] garbage = "not-a-pbc-module".getBytes(StandardCharsets.UTF_8);
        BootEntry entry = entry("alpha", "loader_main", garbage);
        BootCatalog catalog = catalog(entry);
        BootHandoff handoff = BootHandoff.fromEntry(entry, BINDING, catalog.generation(), hardware()).orElseThrow();
        Map<BootEntryId, byte[]> corrupt = new HashMap<>();
        corrupt.put(entry.id(), garbage);
        List<BootFailureDiagnostic> diagnostics = strong(handoff, catalog, hardware(), BINDING,
                contentSource(corrupt));
        assertTrue(hasCode(diagnostics, "LOADER_PBC_CORRUPT"), diagnostics.toString());
    }

    @Test
    void strongRevalidateRejectsInvalidLoaderEntryPoint() {
        BootEntry entry = entry("alpha", "missing_main", loaderPbc());
        BootCatalog catalog = catalog(entry);
        BootHandoff handoff = BootHandoff.fromEntry(entry, BINDING, catalog.generation(), hardware()).orElseThrow();
        List<BootFailureDiagnostic> diagnostics = strong(handoff, catalog, hardware(), BINDING,
                contentSource(contents(entry)));
        assertTrue(hasCode(diagnostics, "INVALID_ENTRY_POINT"), diagnostics.toString());
    }

    @Test
    void strongRevalidateRejectsUnknownEntry() {
        BootEntry entry = entry("alpha", "loader_main", loaderPbc());
        BootHandoff handoff = BootHandoff.fromEntry(entry, BINDING, 1, hardware()).orElseThrow();
        BootCatalog withoutEntry = catalog(entry("beta", "loader_main", loaderPbc()));
        List<BootFailureDiagnostic> diagnostics = strong(handoff, withoutEntry, hardware(), BINDING,
                contentSource(contents(entry)));
        assertTrue(hasCode(diagnostics, "UNKNOWN_ENTRY"), diagnostics.toString());
    }

    @Test
    void strongRevalidateRejectsHandoffFieldMismatch() {
        BootEntry entry = entry("alpha", "loader_main", loaderPbc());
        BootCatalog catalog = catalog(entry);
        BootHandoff handoff = BootHandoff.fromEntry(entry, BINDING, catalog.generation(), hardware()).orElseThrow();
        BootEntry changed = new BootEntry(entry.id(), "other-os", entry.osVersion(), entry.volumeId(),
                entry.loaderEntry(), entry.kernelEntry(), entry.priority(), entry.defaultEntry(),
                entry.timeoutTicks(), entry.requiredPlatformFamilies(), entry.requiredArchitectures(),
                entry.minRamBytes(), entry.minStorageBytes(), entry.requiredCapabilities(),
                entry.recoveryEntry(), entry.recoveryFallback(), entry.contentHash(), entry.revision());
        BootCatalog changedCatalog = new BootCatalog(1, List.of(changed));
        List<BootFailureDiagnostic> diagnostics = strong(handoff, changedCatalog, hardware(), BINDING,
                contentSource(contents(entry)));
        assertTrue(hasCode(diagnostics, "HANDOFF_MISMATCH"), diagnostics.toString());
    }

    @Test
    void legacyTwoArgumentRevalidateRemainsCompatible() {
        BootEntry entry = entry("alpha", "loader_main", loaderPbc());
        BootCatalog catalog = catalog(entry);
        BootHandoff handoff = BootHandoff.fromEntry(entry, BINDING, catalog.generation(), hardware()).orElseThrow();
        assertTrue(handoff.revalidate(catalog, hardware()).isEmpty());
        assertEquals(1, handoff.revalidate(new BootCatalog(2, List.of(entry)), hardware()).size());
    }
}
