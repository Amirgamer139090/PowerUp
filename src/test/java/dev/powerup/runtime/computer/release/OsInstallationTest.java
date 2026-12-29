package dev.powerup.runtime.computer.release;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.computer.SourceCompiler;
import dev.powerup.runtime.computer.boot.BootCatalog;
import dev.powerup.runtime.computer.boot.BootEntry;
import dev.powerup.runtime.computer.boot.BootEntryId;
import dev.powerup.runtime.computer.boot.BootHandoff;
import dev.powerup.runtime.computer.boot.BootHardwareView;
import dev.powerup.runtime.computer.boot.BootFailureDiagnostic;
import dev.powerup.runtime.computer.boot.BootVolumeBinding;
import dev.powerup.runtime.computer.kernel.KernelAbi;
import dev.powerup.runtime.computer.volume.VolumeId;
import dev.powerup.runtime.computer.volume.VolumeKind;
import dev.powerup.runtime.computer.volume.VolumeManager;
import dev.powerup.runtime.computer.volume.VolumeException;
import dev.powerup.runtime.pkg.PackageArchive;
import dev.powerup.runtime.pkg.PackageId;
import dev.powerup.runtime.pkg.SemanticVersion;
import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.standalone.InMemoryStorageBackend;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** OS-5 end-to-end installation, upgrade, recovery, security, and boot integration tests. */
class OsInstallationTest {
    private static final UUID COMPUTER = UUID.nameUUIDFromBytes("inst-computer".getBytes(StandardCharsets.UTF_8));
    private static final UUID OTHER_COMPUTER = UUID.nameUUIDFromBytes("inst-other".getBytes(StandardCharsets.UTF_8));
    private static final UUID OWNER = UUID.nameUUIDFromBytes("inst-owner".getBytes(StandardCharsets.UTF_8));
    private static final UUID OTHER_OWNER = UUID.nameUUIDFromBytes("inst-other-owner".getBytes(StandardCharsets.UTF_8));
    private static final BootVolumeBinding BINDING = new BootVolumeBinding(COMPUTER, OWNER);
    private static final BootHardwareView HARDWARE = new BootHardwareView("DESKTOP", "X86_64",
            16L << 30, 1L << 40, Set.of("system", "time"), 1, "hw-fp-1");

    private static byte[] compilePbc(String programId, String source) {
        SourceCompilationResult result = SourceCompiler.compile(source, programId,
                VmExecutionProfile.defaults());
        assertTrue(result.success(), result.diagnostics().toString());
        return result.pbc();
    }

    private static OsReleasePackage osPackage(String packageId, String osId, long major,
                                              OsReleaseMetadata metadata, byte[] extra) {
        List<PackageArchive.Entry> files = new java.util.ArrayList<>(List.of(
                new PackageArchive.Entry(OsReleasePackage.LOADER_ENTRY_FILE,
                        compilePbc(packageId + "-loader", "def loader_main():\n    return 0\n")),
                new PackageArchive.Entry(OsReleasePackage.KERNEL_ENTRY_FILE,
                        compilePbc(packageId + "-kernel",
                                "def kernel_main(startup_json):\n    return 0\n"))));
        if (extra != null) {
            files.add(new PackageArchive.Entry("data/payload.bin", extra));
        }
        return OsReleasePackage.of(PackageId.of(packageId), osId, SemanticVersion.of(major, 0, 0),
                metadata, files);
    }

    private static OsReleaseMetadata metadata(String osId) {
        return new OsReleaseMetadata(OsReleaseMetadata.FORMAT_VERSION, OsReleaseMetadata.KIND_OS, osId,
                Set.of("DESKTOP"), Set.of("X86_64"), KernelAbi.ABI_VERSION, Set.of("system"),
                "loader_main", "kernel_main", 0, 0, List.of());
    }

    private static OsReleasePackage alphaPackage() {
        return osPackage("os.alpha", "os-alpha", 1, metadata("os-alpha"), null);
    }

    private static OsReleasePackage betaPackage() {
        return osPackage("os.beta", "os-beta", 2, metadata("os-beta"), null);
    }

    private static StorageBackend newBackend() {
        return new InMemoryStorageBackend();
    }

    private static VolumeManager newVolumes(StorageBackend backend, UUID computerId) {
        return new VolumeManager(backend, computerId);
    }

    private static VolumeId createSystemVolume(VolumeManager volumes, String id) {
        volumes.createVolume(VolumeId.of(id), VolumeKind.SYSTEM, OWNER, Optional.empty(),
                4_000_000, 0, "/mnt/" + id, false, true, "owner");
        return VolumeId.of(id);
    }

    // ========== Lifecycle ==========

    @Test
    void installListInspectSelectRemoveLifecycle() {
        StorageBackend backend = newBackend();
        VolumeManager volumes = newVolumes(backend, COMPUTER);
        OsPackageManager manager = new OsPackageManager(backend, volumes, COMPUTER);
        VolumeId volume = createSystemVolume(volumes, "vol-a");
        InstalledOsPackage installed = manager.install(alphaPackage(), volume, OWNER, HARDWARE);
        assertEquals(InstallationState.COMMITTED, installed.state());
        assertEquals(1, manager.list().size());
        assertEquals(installed.installationId(),
                manager.inspectInstallation(installed.installationId()).orElseThrow().installationId());
        manager.select(installed.installationId(), OWNER);
        assertEquals(installed.installationId(), manager.selected().orElseThrow().installationId());
        // The selected installation can never be removed.
        assertThrows(OsReleaseException.class, () -> manager.remove(installed.installationId(), OWNER));
        // A second, inactive installation can be removed safely.
        VolumeId volumeB = createSystemVolume(volumes, "vol-b");
        InstalledOsPackage beta = manager.install(betaPackage(), volumeB, OWNER, HARDWARE);
        assertTrue(manager.remove(beta.installationId(), OWNER));
        assertEquals(InstallationState.REMOVED,
                manager.inspectInstallation(beta.installationId()).orElseThrow().state());
        assertTrue(manager.readContent(beta, OsReleasePackage.LOADER_ENTRY_FILE).isEmpty());
        // The selected installation is untouched.
        assertEquals(installed.installationId(), manager.selected().orElseThrow().installationId());
    }

    @Test
    void stagedInstallationContentLayout() {
        StorageBackend backend = newBackend();
        VolumeManager volumes = newVolumes(backend, COMPUTER);
        OsPackageManager manager = new OsPackageManager(backend, volumes, COMPUTER);
        VolumeId volume = createSystemVolume(volumes, "vol-a");
        InstalledOsPackage installed = manager.install(alphaPackage(), volume, OWNER, HARDWARE);
        // Candidate namespace is removed after commit; committed content is present and verified.
        assertFalse(backend.exists(StorageIdentifier.of("data",
                "volumes/vol-a/candidates/" + installed.installationId() + "/loader.pbc")));
        assertTrue(manager.readContent(installed, OsReleasePackage.LOADER_ENTRY_FILE).isPresent());
        assertTrue(manager.readContent(installed, OsReleasePackage.KERNEL_ENTRY_FILE).isPresent());
    }

    @Test
    void duplicateInstallationRequestsAreIdempotent() {
        StorageBackend backend = newBackend();
        VolumeManager volumes = newVolumes(backend, COMPUTER);
        OsPackageManager manager = new OsPackageManager(backend, volumes, COMPUTER);
        VolumeId volume = createSystemVolume(volumes, "vol-a");
        InstalledOsPackage first = manager.install(alphaPackage(), volume, OWNER, HARDWARE);
        InstalledOsPackage second = manager.install(alphaPackage(), volume, OWNER, HARDWARE);
        assertEquals(first.installationId(), second.installationId());
        assertEquals(1, manager.list().size());
    }

    // ========== Recovery and upgrade safety ==========

    @Test
    void interruptedInstallationRecovery() {
        StorageBackend backend = newBackend();
        VolumeManager volumes = newVolumes(backend, COMPUTER);
        OsPackageManager manager = new OsPackageManager(backend, volumes, COMPUTER);
        VolumeId volume = createSystemVolume(volumes, "vol-a");
        InstalledOsPackage installed = manager.install(alphaPackage(), volume, OWNER, HARDWARE);
        // Simulate interrupted operations: orphan candidate and committed namespaces with no record.
        backend.write(StorageIdentifier.of("data", "volumes/vol-a/candidates/inst-99/loader.pbc"),
                new byte[]{1});
        backend.write(StorageIdentifier.of("data", "volumes/vol-a/os/inst-98/loader.pbc"), new byte[]{2});
        int removed = manager.reconcile();
        assertEquals(2, removed);
        assertFalse(backend.exists(StorageIdentifier.of("data",
                "volumes/vol-a/candidates/inst-99/loader.pbc")));
        assertFalse(backend.exists(StorageIdentifier.of("data", "volumes/vol-a/os/inst-98/loader.pbc")));
        // The committed installation is never touched by reconciliation.
        assertTrue(manager.readContent(installed, OsReleasePackage.LOADER_ENTRY_FILE).isPresent());
    }

    @Test
    void failedUpgradePreservesPreviousWorkingInstallation() {
        StorageBackend backend = newBackend();
        VolumeManager volumes = newVolumes(backend, COMPUTER);
        OsPackageManager manager = new OsPackageManager(backend, volumes, COMPUTER);
        VolumeId volume = createSystemVolume(volumes, "vol-a");
        InstalledOsPackage installed = manager.install(alphaPackage(), volume, OWNER, HARDWARE);
        manager.select(installed.installationId(), OWNER);
        // An incompatible upgrade is rejected before any content is written.
        OsReleaseMetadata incompatible = new OsReleaseMetadata(OsReleaseMetadata.FORMAT_VERSION,
                OsReleaseMetadata.KIND_OS, "os-alpha-v2", Set.of("DESKTOP"), Set.of("X86_64"), 99,
                Set.of("system"), "loader_main", "kernel_main", 0, 0, List.of());
        OsReleasePackage badUpgrade = osPackage("os.alpha", "os-alpha-v2", 2, incompatible, null);
        assertThrows(OsReleaseException.class,
                () -> manager.upgrade(badUpgrade, volume, OWNER, HARDWARE));
        // The previous installation is still committed, selected, and bootable.
        assertEquals(InstallationState.COMMITTED,
                manager.inspectInstallation(installed.installationId()).orElseThrow().state());
        assertEquals(installed.installationId(), manager.selected().orElseThrow().installationId());
        OsBootCatalogAdapter.DerivedBootView view = OsBootCatalogAdapter.derive(manager, volumes, BINDING);
        assertEquals(1, view.catalog().entries().size());
        assertTrue(manager.readContent(installed, OsReleasePackage.LOADER_ENTRY_FILE).isPresent());
    }

    // ========== Security ==========

    @Test
    void crossComputerAndOwnerIsolation() {
        StorageBackend backend = newBackend();
        VolumeManager volumes = newVolumes(backend, COMPUTER);
        OsPackageManager manager = new OsPackageManager(backend, volumes, COMPUTER);
        VolumeId volume = createSystemVolume(volumes, "vol-a");
        OsReleaseException owner = assertThrows(OsReleaseException.class,
                () -> manager.install(alphaPackage(), volume, OTHER_OWNER, HARDWARE));
        assertEquals("OWNER_DENIED", owner.code());
        // A volume owned by another computer is rejected by a manager for this computer.
        VolumeManager otherVolumes = newVolumes(backend, OTHER_COMPUTER);
        OsPackageManager otherManager = new OsPackageManager(backend, otherVolumes, OTHER_COMPUTER);
        OsReleaseException cross = assertThrows(OsReleaseException.class,
                () -> otherManager.install(alphaPackage(), volume, OWNER, HARDWARE));
        assertEquals("CROSS_COMPUTER_DENIED", cross.code());
        assertTrue(manager.list().isEmpty());
    }

    @Test
    void capacityExhaustionIsRejected() {
        StorageBackend backend = newBackend();
        VolumeManager volumes = newVolumes(backend, COMPUTER);
        OsPackageManager manager = new OsPackageManager(backend, volumes, COMPUTER);
        volumes.createVolume(VolumeId.of("tiny"), VolumeKind.SYSTEM, OWNER, Optional.empty(),
                1_000_000, 1_000, "/mnt/tiny", false, true, "owner");
        OsReleasePackage big = osPackage("os.big", "os-big", 1, metadata("os-big"),
                new byte[200_000]);
        assertThrows(VolumeException.class,
                () -> manager.install(big, VolumeId.of("tiny"), OWNER, HARDWARE));
        assertTrue(manager.list().isEmpty());
    }

    // ========== Boot integration ==========

    @Test
    void bootCatalogIntegrationAndStrongHandoff() {
        StorageBackend backend = newBackend();
        VolumeManager volumes = newVolumes(backend, COMPUTER);
        OsPackageManager manager = new OsPackageManager(backend, volumes, COMPUTER);
        VolumeId volumeA = createSystemVolume(volumes, "vol-a");
        VolumeId volumeB = createSystemVolume(volumes, "vol-b");
        InstalledOsPackage alpha = manager.install(alphaPackage(), volumeA, OWNER, HARDWARE);
        InstalledOsPackage beta = manager.install(betaPackage(), volumeB, OWNER, HARDWARE);
        manager.select(alpha.installationId(), OWNER);

        OsBootCatalogAdapter.DerivedBootView view = OsBootCatalogAdapter.derive(manager, volumes, BINDING);
        assertEquals(2, view.catalog().entries().size());
        BootEntry alphaEntry = view.catalog().entry(BootEntryId.of("os-alpha-1.0.0")).orElseThrow();
        BootEntry betaEntry = view.catalog().entry(BootEntryId.of("os-beta-2.0.0")).orElseThrow();
        assertTrue(alphaEntry.defaultEntry());
        assertFalse(betaEntry.defaultEntry());
        assertEquals("vol-a", alphaEntry.volumeId());
        assertEquals("vol-b", betaEntry.volumeId());

        // The derived handoff passes the strong OS-3 revalidation against authoritative state.
        BootHandoff handoff = BootHandoff.fromEntry(alphaEntry, BINDING,
                view.catalog().generation(), HARDWARE).orElseThrow();
        List<BootFailureDiagnostic> diagnostics = handoff.revalidate(view.catalog(), HARDWARE, BINDING,
                view.contentSource());
        assertTrue(diagnostics.isEmpty(), diagnostics.toString());

        // Selecting the other OS swaps the default entry deterministically.
        manager.select(beta.installationId(), OWNER);
        OsBootCatalogAdapter.DerivedBootView view2 = OsBootCatalogAdapter.derive(manager, volumes, BINDING);
        assertFalse(view2.catalog().entry(BootEntryId.of("os-alpha-1.0.0")).orElseThrow().defaultEntry());
        assertTrue(view2.catalog().entry(BootEntryId.of("os-beta-2.0.0")).orElseThrow().defaultEntry());
    }

    @Test
    void removedInstallationLeavesNoDanglingBootEntry() {
        StorageBackend backend = newBackend();
        VolumeManager volumes = newVolumes(backend, COMPUTER);
        OsPackageManager manager = new OsPackageManager(backend, volumes, COMPUTER);
        VolumeId volume = createSystemVolume(volumes, "vol-a");
        InstalledOsPackage installed = manager.install(alphaPackage(), volume, OWNER, HARDWARE);
        OsBootCatalogAdapter.DerivedBootView before = OsBootCatalogAdapter.derive(manager, volumes, BINDING);
        BootEntry entry = before.catalog().entry(BootEntryId.of("os-alpha-1.0.0")).orElseThrow();
        BootHandoff handoff = BootHandoff.fromEntry(entry, BINDING, before.catalog().generation(),
                HARDWARE).orElseThrow();
        assertTrue(manager.remove(installed.installationId(), OWNER));
        OsBootCatalogAdapter.DerivedBootView after = OsBootCatalogAdapter.derive(manager, volumes, BINDING);
        assertTrue(after.catalog().entries().isEmpty());
        List<BootFailureDiagnostic> diagnostics = handoff.revalidate(after.catalog(), HARDWARE, BINDING,
                after.contentSource());
        assertFalse(diagnostics.isEmpty());
        assertTrue(diagnostics.stream().anyMatch(d -> d.code().equals("UNKNOWN_ENTRY")));
    }

    @Test
    void incompleteInstallationProducesNoBootMetadata() {
        StorageBackend backend = newBackend();
        VolumeManager volumes = newVolumes(backend, COMPUTER);
        OsPackageManager manager = new OsPackageManager(backend, volumes, COMPUTER);
        VolumeId volume = createSystemVolume(volumes, "vol-a");
        InstalledOsPackage installed = manager.install(alphaPackage(), volume, OWNER, HARDWARE);
        // Corrupt the installed loader content: the installation is now incomplete.
        backend.delete(StorageIdentifier.of("data", "volumes/vol-a/os/"
                + installed.installationId() + "/loader.pbc"));
        OsBootCatalogAdapter.DerivedBootView view = OsBootCatalogAdapter.derive(manager, volumes, BINDING);
        assertTrue(view.catalog().entries().isEmpty());
    }
}
