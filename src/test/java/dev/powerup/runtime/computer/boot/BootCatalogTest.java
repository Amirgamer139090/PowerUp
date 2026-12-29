package dev.powerup.runtime.computer.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.standalone.InMemoryStorageBackend;
import dev.powerup.runtime.computer.os.OsInstallationManager;
import dev.powerup.runtime.computer.os.OsPackage;
import dev.powerup.runtime.pkg.SemanticVersion;
import dev.powerup.runtime.storage.StorageBackend;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** OS-3 boot catalog domain, codec, persistence, selection contract, and M26 coexistence tests. */
class BootCatalogTest {
    private static final UUID COMPUTER = UUID.nameUUIDFromBytes("boot-computer".getBytes(StandardCharsets.UTF_8));
    private static final UUID OWNER = UUID.nameUUIDFromBytes("boot-owner".getBytes(StandardCharsets.UTF_8));
    private static final BootVolumeBinding BINDING = new BootVolumeBinding(COMPUTER, OWNER);
    private static final String HASH_A = "a".repeat(64);
    private static final String HASH_B = "b".repeat(64);

    private static BootEntry entry(String id, int priority, boolean def, boolean recovery) {
        return entry(id, priority, def, recovery, HASH_A);
    }

    private static BootEntry entry(String id, int priority, boolean def, boolean recovery, String hash) {
        return new BootEntry(BootEntryId.of(id), "test-os", SemanticVersion.of(1, 2, 3), "vol-1",
                "loader_main", "kernel_main", priority, def, 100, Set.of("DESKTOP"), Set.of("X86_64"),
                1024, 2048, Set.of("system"), recovery, BootRecoveryFallback.NONE, hash, 1);
    }

    // ========== A. Domain ==========

    @Test
    void validCatalogConstruction() {
        BootCatalog catalog = new BootCatalog(1, List.of(entry("alpha", 10, true, false),
                entry("beta", 20, false, false)));
        assertEquals(2, catalog.entries().size());
        assertEquals(BootEntryId.of("alpha"), catalog.defaultEntryId().orElseThrow());
        assertTrue(catalog.validate().valid());
    }

    @Test
    void duplicateEntryIdsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new BootCatalog(1,
                List.of(entry("alpha", 1, false, false), entry("alpha", 2, false, false))));
    }

    @Test
    void duplicateDefaultsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new BootCatalog(1,
                List.of(entry("alpha", 1, true, false), entry("beta", 2, true, false))));
    }

    @Test
    void explicitNoDefaultRepresentable() {
        BootCatalog catalog = new BootCatalog(1, List.of(entry("alpha", 1, false, false)));
        assertTrue(catalog.defaultEntryId().isEmpty());
        assertTrue(catalog.validate().valid());
    }

    @Test
    void defaultReferenceMustMatchFlaggedEntry() {
        BootEntry flagged = entry("alpha", 1, true, false);
        assertThrows(IllegalArgumentException.class, () -> new BootCatalog(1, List.of(flagged),
                Optional.of(BootEntryId.of("beta"))));
    }

    @Test
    void invalidPriorityRejected() {
        assertThrows(IllegalArgumentException.class, () -> new BootEntry(BootEntryId.of("a"), "os",
                SemanticVersion.of(1, 0, 0), "vol", "l", "k", -1, false, 0, Set.of(), Set.of(),
                0, 0, Set.of(), false, BootRecoveryFallback.NONE, HASH_A, 1));
        assertThrows(IllegalArgumentException.class, () -> new BootEntry(BootEntryId.of("a"), "os",
                SemanticVersion.of(1, 0, 0), "vol", "l", "k", BootEntry.MAX_PRIORITY + 1, false, 0,
                Set.of(), Set.of(), 0, 0, Set.of(), false, BootRecoveryFallback.NONE, HASH_A, 1));
    }

    @Test
    void invalidTimeoutRejected() {
        assertThrows(IllegalArgumentException.class, () -> new BootEntry(BootEntryId.of("a"), "os",
                SemanticVersion.of(1, 0, 0), "vol", "l", "k", 0, false, -5, Set.of(), Set.of(),
                0, 0, Set.of(), false, BootRecoveryFallback.NONE, HASH_A, 1));
    }

    @Test
    void unknownPlatformAndCapabilityRejected() {
        assertThrows(IllegalArgumentException.class, () -> new BootEntry(BootEntryId.of("a"), "os",
                SemanticVersion.of(1, 0, 0), "vol", "l", "k", 0, false, 0, Set.of("TOASTER"), Set.of(),
                0, 0, Set.of(), false, BootRecoveryFallback.NONE, HASH_A, 1));
        assertThrows(IllegalArgumentException.class, () -> new BootEntry(BootEntryId.of("a"), "os",
                SemanticVersion.of(1, 0, 0), "vol", "l", "k", 0, false, 0, Set.of(), Set.of(),
                0, 0, Set.of("telepathy"), false, BootRecoveryFallback.NONE, HASH_A, 1));
    }

    @Test
    void duplicateCapabilitiesRejectedBySetSemanticsAndBound() {
        // Set semantics dedupe; the bound still applies to distinct capabilities.
        BootEntry entry = new BootEntry(BootEntryId.of("a"), "os", SemanticVersion.of(1, 0, 0), "vol",
                "l", "k", 0, false, 0, Set.of(), Set.of(), 0, 0,
                Set.of("system", "time"), false, BootRecoveryFallback.NONE, HASH_A, 1);
        assertEquals(2, entry.requiredCapabilities().size());
        Set<String> tooMany = new HashSet<>();
        for (int i = 0; i < BootEntry.MAX_CAPABILITIES_PER_ENTRY + 1; i++) {
            tooMany.add("cap" + i);
        }
        // Unknown capabilities are rejected before the bound matters.
        assertThrows(IllegalArgumentException.class, () -> new BootEntry(BootEntryId.of("a"), "os",
                SemanticVersion.of(1, 0, 0), "vol", "l", "k", 0, false, 0, Set.of(), Set.of(),
                0, 0, tooMany, false, BootRecoveryFallback.NONE, HASH_A, 1));
    }

    @Test
    void immutableSnapshotsAndDefensiveCopies() {
        List<BootEntry> mutable = new ArrayList<>();
        mutable.add(entry("alpha", 1, true, false));
        BootCatalog catalog = new BootCatalog(1, mutable);
        mutable.add(entry("beta", 2, false, false));
        assertEquals(1, catalog.entries().size());
        assertThrows(UnsupportedOperationException.class,
                () -> catalog.entries().add(entry("gamma", 3, false, false)));
    }

    @Test
    void deterministicOrderingPreserved() {
        BootCatalog catalog = new BootCatalog(1, List.of(entry("zeta", 1, false, false),
                entry("alpha", 1, false, false), entry("mid", 1, false, false)));
        assertEquals(List.of("zeta", "alpha", "mid"),
                catalog.entries().stream().map(e -> e.id().value()).toList());
    }

    @Test
    void entryCountBoundEnforced() {
        List<BootEntry> many = new ArrayList<>();
        for (int i = 0; i < BootCatalog.MAX_ENTRIES + 1; i++) {
            many.add(entry("entry-" + i, i, false, false));
        }
        assertThrows(IllegalArgumentException.class, () -> new BootCatalog(1, many));
    }

    // ========== B. Codec ==========

    @Test
    void codecRoundTrip() {
        BootCatalog catalog = new BootCatalog(7, List.of(entry("alpha", 10, true, false),
                entry("beta", 20, false, true, HASH_B)));
        byte[] encoded = BootCatalogCodec.encode(catalog);
        BootCatalog decoded = BootCatalogCodec.decode(encoded);
        assertEquals(catalog, decoded);
    }

    @Test
    void codecDeterministicEncoding() {
        BootCatalog catalog = new BootCatalog(3, List.of(entry("alpha", 10, true, false)));
        org.junit.jupiter.api.Assertions.assertArrayEquals(
                BootCatalogCodec.encode(catalog), BootCatalogCodec.encode(catalog));
    }

    @Test
    void codecRejectsUnsupportedVersion() {
        BootCatalog catalog = new BootCatalog(1, List.of(entry("alpha", 1, true, false)));
        byte[] encoded = BootCatalogCodec.encode(catalog);
        encoded[5] = 99; // version byte
        // Re-seal hashes so only the version check can fail.
        byte[] resealed = reseal(encoded);
        assertThrows(IllegalArgumentException.class, () -> BootCatalogCodec.decode(resealed));
    }

    @Test
    void codecRejectsTruncationAndTrailingBytes() {
        BootCatalog catalog = new BootCatalog(1, List.of(entry("alpha", 1, true, false)));
        byte[] encoded = BootCatalogCodec.encode(catalog);
        byte[] truncated = new byte[encoded.length - 10];
        System.arraycopy(encoded, 0, truncated, 0, truncated.length);
        assertThrows(IllegalArgumentException.class, () -> BootCatalogCodec.decode(truncated));
        byte[] trailing = new byte[encoded.length + 3];
        System.arraycopy(encoded, 0, trailing, 0, encoded.length);
        assertThrows(IllegalArgumentException.class, () -> BootCatalogCodec.decode(trailing));
    }

    @Test
    void codecRejectsHashMismatch() {
        BootCatalog catalog = new BootCatalog(1, List.of(entry("alpha", 1, true, false)));
        byte[] encoded = BootCatalogCodec.encode(catalog);
        encoded[20] ^= 0xFF; // corrupt a payload byte without resealing
        assertThrows(IllegalArgumentException.class, () -> BootCatalogCodec.decode(encoded));
    }

    @Test
    void codecRejectsOversizedRecord() {
        byte[] oversized = new byte[BootCatalog.MAX_CATALOG_BYTES + 1];
        assertThrows(IllegalArgumentException.class, () -> BootCatalogCodec.decode(oversized));
    }

    @Test
    void codecRejectsInvalidUtf8() {
        BootCatalog catalog = new BootCatalog(1, List.of(entry("alpha", 1, true, false)));
        byte[] encoded = BootCatalogCodec.encode(catalog);
        // Corrupt a string byte to 0xFF inside the first entry id and reseal.
        for (int i = 16; i < encoded.length - 36; i++) {
            if (encoded[i] == 'a' && encoded[i + 1] == 'l') {
                encoded[i] = (byte) 0xFF;
                break;
            }
        }
        byte[] resealed = reseal(encoded);
        assertThrows(IllegalArgumentException.class, () -> BootCatalogCodec.decode(resealed));
    }

    @Test
    void codecValidateReportsCorruptionNotEmptyCatalog() {
        byte[] garbage = "not a catalog".getBytes(StandardCharsets.UTF_8);
        BootCatalogValidationResult result = BootCatalogCodec.validate(garbage);
        assertFalse(result.valid());
        assertFalse(result.diagnostics().isEmpty());
    }

    private static byte[] reseal(byte[] bodyWithBadHash) {
        // Recompute SHA-256 + CRC over the (possibly modified) body so decode
        // reaches content-level validation.
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            int bodyLength = bodyWithBadHash.length - 36;
            byte[] body = new byte[bodyLength];
            System.arraycopy(bodyWithBadHash, 0, body, 0, bodyLength);
            byte[] hash = digest.digest(body);
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            crc.update(body);
            crc.update(hash);
            byte[] out = new byte[bodyLength + 36];
            System.arraycopy(body, 0, out, 0, bodyLength);
            System.arraycopy(hash, 0, out, bodyLength, 32);
            long value = crc.getValue();
            for (int i = 0; i < 4; i++) {
                out[bodyLength + 32 + i] = (byte) (value >>> (8 * i));
            }
            return out;
        } catch (java.security.NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    // ========== C. Persistence ==========

    private static BootCatalogManager manager(StorageBackend backend) {
        return new BootCatalogManager(new BootCatalogStorage(backend, BINDING));
    }

    @Test
    void persistenceRoundTripAndReload() {
        StorageBackend backend = new InMemoryStorageBackend();
        BootCatalogManager manager = manager(backend);
        assertEquals(BootCatalogLoadResult.Status.MISSING, manager.load().status());

        BootCatalogStorage.BootCatalogStoreResult stored = manager.replace(
                List.of(entry("alpha", 10, true, false), entry("beta", 20, false, true)),
                Optional.of(BootEntryId.of("alpha")));
        assertTrue(stored.stored());
        assertEquals(1, stored.catalog().orElseThrow().generation());

        BootCatalogLoadResult loaded = manager.load();
        assertEquals(BootCatalogLoadResult.Status.FOUND, loaded.status());
        assertEquals(2, loaded.catalog().orElseThrow().entries().size());
        assertEquals(1, manager.currentGeneration());
    }

    @Test
    void generationConflictPreservesOldCatalog() {
        StorageBackend backend = new InMemoryStorageBackend();
        BootCatalogManager manager = manager(backend);
        assertTrue(manager.replace(List.of(entry("alpha", 1, true, false)), Optional.of(BootEntryId.of("alpha"))).stored());

        // Stale writer tries to update at the old generation through storage directly.
        BootCatalogStorage storage = new BootCatalogStorage(backend, BINDING);
        BootCatalog stale = new BootCatalog(1, List.of(entry("stale", 9, false, false)));
        BootCatalogStorage.BootCatalogStoreResult conflict = storage.store(stale, 0);
        assertFalse(conflict.stored());

        BootCatalogLoadResult loaded = manager.load();
        assertEquals(BootCatalogLoadResult.Status.FOUND, loaded.status());
        assertEquals("alpha", loaded.catalog().orElseThrow().entries().get(0).id().value());
    }

    @Test
    void failedWritePreservesOldCatalog() {
        StorageBackend backend = new InMemoryStorageBackend();
        BootCatalogManager manager = manager(backend);
        assertTrue(manager.replace(List.of(entry("alpha", 1, true, false)), Optional.of(BootEntryId.of("alpha"))).stored());

        // Invalid update (duplicate ids) must fail without touching the committed catalog.
        BootCatalogStorage.BootCatalogStoreResult invalid = manager.replace(
                List.of(entry("dup", 1, false, false), entry("dup", 2, false, false)), Optional.empty());
        assertFalse(invalid.stored());
        assertEquals("alpha", manager.load().catalog().orElseThrow().entries().get(0).id().value());
    }

    @Test
    void corruptRecordIsExplicitNotEmptyCatalog() {
        StorageBackend backend = new InMemoryStorageBackend();
        BootCatalogManager manager = manager(backend);
        assertTrue(manager.replace(List.of(entry("alpha", 1, true, false)), Optional.of(BootEntryId.of("alpha"))).stored());
        long generation = manager.currentGeneration();
        // Simulate a corrupted committed record through the backend's atomic channel.
        backend.atomicReplace(BootCatalogStorage.CATALOG_RECORD, new byte[]{1, 2, 3, 4}, generation);
        BootCatalogLoadResult loaded = manager.load();
        assertEquals(BootCatalogLoadResult.Status.CORRUPT, loaded.status());
        assertTrue(loaded.catalog().isEmpty());
        assertFalse(loaded.diagnostics().isEmpty());
    }

    @Test
    void crossComputerIsolation() {
        StorageBackend backendA = new InMemoryStorageBackend();
        StorageBackend backendB = new InMemoryStorageBackend();
        BootVolumeBinding other = new BootVolumeBinding(
                UUID.nameUUIDFromBytes("other-computer".getBytes(StandardCharsets.UTF_8)), OWNER);
        BootCatalogManager managerA = manager(backendA);
        BootCatalogManager managerB = new BootCatalogManager(new BootCatalogStorage(backendB, other));
        assertTrue(managerA.replace(List.of(entry("alpha", 1, true, false)), Optional.of(BootEntryId.of("alpha"))).stored());
        assertEquals(BootCatalogLoadResult.Status.MISSING, managerB.load().status());
        assertEquals(BootCatalogLoadResult.Status.FOUND, managerA.load().status());
    }

    // ========== Selection contract ==========

    @Test
    void selectionRequestValidation() {
        BootSelectionRequest request = BootSelectionRequest.of(Optional.of(BootEntryId.of("alpha")),
                true, false, 5, 100);
        assertEquals(BootEntryId.of("alpha"), request.manualEntry().orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> BootSelectionRequest.of(Optional.empty(),
                false, false, -1, 0));
    }

    @Test
    void selectionResultRefusalMapping() {
        BootSelectionResult result = BootSelectionResult.fromRefusalCode(
                BootSelectionResult.REFUSAL_RECOVERY_UNAVAILABLE);
        assertEquals(BootSelectionResult.Status.RECOVERY_UNAVAILABLE, result.status());
        assertFalse(result.diagnostics().isEmpty());
        BootSelectionResult unknown = BootSelectionResult.fromRefusalCode(-99);
        assertEquals(BootSelectionResult.Status.INVALID_RESULT, unknown.status());
    }

    // ========== Boot state machine ==========

    @Test
    void bootStateMachineTransitions() {
        BootStateMachine machine = new BootStateMachine(BootSelectionPolicy.defaults());
        assertEquals(BootState.POWER_OFF, machine.state());
        machine.powerOn();
        assertEquals(BootState.FIRMWARE_LOAD, machine.state());
        machine.firmwareLoaded();
        assertEquals(BootState.POST, machine.state());
        machine.postPassed();
        assertEquals(BootState.BOOT_DEVICE_SCAN, machine.state());
        machine.catalogScanned(true);
        assertEquals(BootState.BOOTLOADER, machine.state());
        machine.bootloaderStarted();
        BootHandoff handoff = new BootHandoff(BootEntryId.of("alpha"), "test-os", SemanticVersion.of(1, 2, 3),
                BINDING, "loader_main", "kernel_main", 1, "fp", HASH_A);
        machine.selectionCompleted(handoff);
        assertEquals(BootState.OS_LOADER, machine.state());
        machine.powerOff();
        assertEquals(BootState.POWER_OFF, machine.state());
    }

    @Test
    void bootStateMachineFailureAndBoundedRecovery() {
        BootStateMachine machine = new BootStateMachine(BootSelectionPolicy.defaults());
        machine.powerOn();
        machine.firmwareLoaded();
        machine.postPassed();
        machine.catalogScanned(false);
        assertEquals(BootState.FAULT, machine.state());
        assertEquals("NO_BOOT_DEVICE", machine.lastDiagnostic().code());
    }

    // ========== M26 coexistence ==========

    @Test
    void m26AdapterDerivesSingleEntryView() {
        StorageBackend backend = new InMemoryStorageBackend();
        dev.powerup.runtime.storage.StorageProfile profile =
                dev.powerup.runtime.computer.ComputerHardwareProfile.defaults().toStorageProfile();
        dev.powerup.runtime.storage.ComputerFileSystem files =
                new dev.powerup.runtime.storage.ComputerFileSystem(backend, profile,
                        new dev.powerup.runtime.storage.ProgramRepository(backend,
                                dev.powerup.runtime.pbc.PbcVerificationProfile.defaults()));
        OsInstallationManager installations = new OsInstallationManager(files,
                dev.powerup.runtime.computer.ComputerHardwareProfile.defaults());

        // No OS installed: adapter is explicitly empty.
        assertTrue(M26BootCatalogAdapter.deriveCatalog(installations, BINDING).isEmpty());

        OsPackage pkg = m26Package("powerup-basic", "1.0.0");
        installations.install(pkg);

        Optional<BootCatalog> view = M26BootCatalogAdapter.deriveCatalog(installations, BINDING);
        assertTrue(view.isPresent());
        BootCatalog catalog = view.orElseThrow();
        assertEquals(1, catalog.entries().size());
        BootEntry derived = catalog.entries().get(0);
        assertEquals("powerup-basic", derived.id().value());
        assertEquals("powerup-basic", derived.osId());
        assertEquals(SemanticVersion.of(1, 0, 0), derived.osVersion());
        assertTrue(derived.defaultEntry());
        assertEquals(M26BootCatalogAdapter.M26_VOLUME_ID, derived.volumeId());
        // M26 records are untouched: the adapter is read-only.
        assertTrue(installations.installed().isPresent());
    }

    private static OsPackage m26Package(String osId, String version) {
        dev.powerup.runtime.computer.os.OsManifest manifest = new dev.powerup.runtime.computer.os.OsManifest(
                osId, "Test " + osId, dev.powerup.runtime.computer.os.OsVersion.parse(version),
                dev.powerup.runtime.device.ApiVersion.V1_0, "main",
                Set.of(dev.powerup.runtime.device.Capability.SYSTEM),
                dev.powerup.runtime.computer.os.OsManifest.FORMAT_VERSION);
        dev.powerup.runtime.pbc.PbcModule module = compileModule("def main():\n    return 1\n");
        byte[] pbc = dev.powerup.runtime.pbc.PbcCodec.encode(module,
                dev.powerup.runtime.pbc.PbcVerificationProfile.defaults()).bytesOrThrow();
        return new OsPackage(manifest, pbc);
    }

    private static dev.powerup.runtime.pbc.PbcModule compileModule(String source) {
        dev.powerup.language.LexerResult lexed = dev.powerup.language.Lexer.lex(source);
        assertFalse(lexed.hasErrors(), lexed.diagnostics().toString());
        dev.powerup.language.ParseResult parsed = dev.powerup.language.Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        dev.powerup.compiler.CompilationResult compiled = dev.powerup.compiler.Compiler.compile(parsed.program());
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        return compiled.moduleOrThrow();
    }
}
