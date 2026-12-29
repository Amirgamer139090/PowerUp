package dev.powerup.runtime.computer.os;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.computer.ComputerHardwareProfile;
import dev.powerup.runtime.computer.ComputerLifecycle;
import dev.powerup.runtime.computer.ComputerLifecycleState;
import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.computer.ComputerRuntime;
import dev.powerup.runtime.computer.ComputerRuntimeResult;
import dev.powerup.runtime.computer.ComputerRuntimeState;
import dev.powerup.runtime.computer.ComputerShell;
import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.computer.SourceProgramManager;
import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceMetadata;
import dev.powerup.runtime.device.DeviceState;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.device.TestDeviceAdapter;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.LoadedProgram;
import dev.powerup.runtime.storage.ProgramRepository;
import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.storage.StorageMetadata;
import dev.powerup.runtime.storage.StorageProfile;
import dev.powerup.runtime.storage.StorageQuota;
import dev.powerup.integration.neoforge.ComputerStorageBackend;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class ComputerOperatingSystemTest {
    private static int nextDevice;

    @Test
    void missingOsEntersRecoveryWithoutBootLoop() {
        Fixture fixture = new Fixture(defaultProfile());
        fixture.os.tick(true);
        assertEquals(OsState.BOOTING, fixture.os.state());
        fixture.os.tick(true);
        assertEquals(OsState.RECOVERY, fixture.os.state());
        for (int index = 0; index < 6; index++) {
            fixture.os.tick(true);
        }
        assertEquals(OsState.RECOVERY, fixture.os.state());
        assertTrue(fixture.os.installed().isEmpty());
    }

    @Test
    void validPackageBootsAndInitializesServices() {
        Fixture fixture = new Fixture(defaultProfile());
        fixture.os.install(OsTestFixtures.pkg("first", "1.0.0"));
        fixture.boot();
        assertEquals(OsState.READY, fixture.os.state());
        assertTrue(fixture.os.isReady());
        assertTrue(fixture.os.services().initialized());
        assertEquals("first", fixture.os.installed().orElseThrow().manifest().osId());
        assertTrue(fixture.os.services().systemInfo().contains("os=first"));
    }

    @Test
    void invalidAndIncompatibleUpgradesPreserveCurrentOs() {
        Fixture fixture = new Fixture(defaultProfile());
        fixture.os.install(OsTestFixtures.pkg("stable", "1.0.0"));
        fixture.boot();
        OsPackage incompatible = OsTestFixtures.pkg("future", "2.0.0", new ApiVersion(1, 1), Set.of(),
                "def main():\n    return 1\n");
        StorageException error = assertThrows(StorageException.class, () -> fixture.os.upgrade(incompatible));
        assertEquals("OS_INCOMPATIBLE", error.code());
        assertThrows(StorageException.class, () -> fixture.os.upgrade(OsTestFixtures.invalidPbc("broken")));
        assertEquals("stable", fixture.os.installed().orElseThrow().manifest().osId());
    }

    @Test
    void corruptedActivePackageRecoversPreviousOsAndPreservesUserData() {
        Fixture fixture = new Fixture(defaultProfile());
        fixture.os.install(OsTestFixtures.pkg("one", "1.0.0"));
        fixture.boot();
        fixture.files.write("/data/keep.txt", bytes("keep"));
        fixture.os.upgrade(OsTestFixtures.pkg("two", "2.0.0"));
        fixture.boot();
        assertEquals("two", fixture.os.installed().orElseThrow().manifest().osId());
        int activeSlot = fixture.os.inspect().active().slot();
        fixture.files.write(OsPackageStore.slotPath(activeSlot), new byte[] {9, 9, 9});
        fixture.os.reboot();
        fixture.boot();
        assertEquals(OsState.BOOT_ERROR, fixture.os.state());
        fixture.os.recover();
        fixture.boot();
        assertEquals(OsState.READY, fixture.os.state());
        assertEquals("one", fixture.os.installed().orElseThrow().manifest().osId());
        assertEquals("keep", new String(fixture.files.read("/data/keep.txt"), StandardCharsets.UTF_8));
    }

    @Test
    void corruptActiveMetadataIsInspectableAndRecoverable() {
        Fixture fixture = new Fixture(defaultProfile());
        fixture.os.install(OsTestFixtures.pkg("stable", "1.0.0"));
        fixture.boot();
        fixture.files.write(OsPackageStore.ACTIVE_PATH, new byte[] {1, 2, 3});
        OsPackageStore.Inspection inspection = assertDoesNotThrow(fixture.os::inspect);
        assertNotNull(inspection.activeError());
        fixture.os.recover();
        fixture.boot();
        assertEquals(OsState.READY, fixture.os.state());
        assertEquals("stable", fixture.os.installed().orElseThrow().manifest().osId());
    }

    @Test
    void quotaFailureDoesNotDestroyCurrentOsOrUserFiles() {
        OsPackage small = OsTestFixtures.pkg("small", "1.0.0");
        OsPackage large = OsTestFixtures.pkg("large", "2.0.0", ApiVersion.V1_0, Set.of(),
                "def main():\n    return \"" + "x".repeat(12_000) + "\"\n");
        int quota = small.content().length + 1_024;
        StorageProfile profile = new StorageProfile(32_768, 32_768, 32_768, 32_768, 32_768, quota, 16, 16);
        Fixture fixture = new Fixture(profile);
        fixture.files.write("/data/keep.txt", bytes("keep"));
        fixture.os.install(small);
        fixture.boot();
        assertThrows(StorageException.class, () -> fixture.os.upgrade(large));
        assertEquals("small", fixture.os.installed().orElseThrow().manifest().osId());
        assertEquals("keep", new String(fixture.files.read("/data/keep.txt"), StandardCharsets.UTF_8));
    }

    @Test
    void uninstallAndRecoveryKeepUserFiles() {
        Fixture fixture = new Fixture(defaultProfile());
        fixture.os.install(OsTestFixtures.pkg("stable", "1.0.0"));
        fixture.boot();
        fixture.files.write("/data/keep.txt", bytes("keep"));
        fixture.os.uninstall();
        assertTrue(fixture.os.installed().isEmpty());
        fixture.os.recover();
        fixture.boot();
        assertEquals("stable", fixture.os.installed().orElseThrow().manifest().osId());
        assertEquals("keep", new String(fixture.files.read("/data/keep.txt"), StandardCharsets.UTF_8));
    }

    @Test
    void existingFileAtOsDirectoryIsNotReinterpreted() {
        Fixture fixture = new Fixture(defaultProfile());
        fixture.files.write("/system/os", bytes("user-data"));
        assertThrows(StorageException.class, () -> fixture.os.install(OsTestFixtures.pkg("os", "1.0.0")));
        assertEquals("user-data", new String(fixture.files.read("/system/os"), StandardCharsets.UTF_8));
    }

    @Test
    void operatingSystemsAndUserFilesAreIsolatedPerComputer() {
        Fixture first = new Fixture(defaultProfile());
        Fixture second = new Fixture(defaultProfile());
        first.os.install(OsTestFixtures.pkg("first", "1.0.0"));
        second.os.install(OsTestFixtures.pkg("second", "1.0.0"));
        first.files.write("/data/private.txt", bytes("first"));
        assertEquals("first", first.os.installed().orElseThrow().manifest().osId());
        assertEquals("second", second.os.installed().orElseThrow().manifest().osId());
        assertThrows(StorageException.class, () -> second.files.read("/data/private.txt"));
    }

    @Test
    void osAndUserDataSurviveStorageReload() {
        StorageProfile profile = defaultProfile();
        Fixture original = new Fixture(profile);
        original.os.install(OsTestFixtures.pkg("persistent", "1.0.0"));
        original.boot();
        original.files.write("/data/keep.txt", bytes("keep"));
        ComputerStorageBackend restoredBackend = ComputerStorageBackend.deserialize(
                ((ComputerStorageBackend) original.backend).serialize(), profile);
        Fixture restored = new Fixture(restoredBackend, profile);
        restored.boot();
        assertEquals(OsState.READY, restored.os.state());
        assertEquals("persistent", restored.os.installed().orElseThrow().manifest().osId());
        assertEquals("keep", new String(restored.files.read("/data/keep.txt"), StandardCharsets.UTF_8));
    }

    @Test
    void shellOsCommandsValidatePathsAndRetainExistingCommands() {
        Fixture fixture = new Fixture(defaultProfile());
        ComputerShell shell = new ComputerShell(fixture.files, fixture.os);
        fixture.files.createDirectory(OsPackageStore.DIRECTORY);
        fixture.files.write("/system/os/test.pkg", OsTestFixtures.pkg("shellos", "1.0.0").content());
        assertTrue(shell.execute("os install /system/os/test.pkg", "/").success());
        fixture.boot();
        for (int index = 0; index < 31; index++) {
            fixture.files.write("/programs/p" + index + ".pbc", OsTestFixtures.pkg("p" + index, "1.0.0").entrypointPbc());
        }
        ComputerShell.Result programs = shell.execute("os programs", "/");
        assertTrue(programs.success());
        assertTrue(programs.output().size() <= ComputerShell.MAX_OUTPUT_LINES);
        assertTrue(shell.execute("os version", "/").output().contains("1.0.0"));
        assertTrue(shell.execute("os status", "/").success());
        assertTrue(shell.execute("os inspect", "/").success());
        assertTrue(shell.execute("os reboot", "/").success());
        fixture.boot();
        assertTrue(shell.execute("os shutdown", "/").success());
        assertTrue(shell.execute("os reboot", "/").success());
        fixture.boot();
        assertTrue(shell.execute("os recover", "/").success());
        assertTrue(shell.execute("os restart", "/").success());
        fixture.boot();
        assertEquals(OsState.READY, fixture.os.state());
        assertFalse(shell.execute("os install ../../etc/passwd", "/").success());
        assertFalse(shell.execute("os validate /data/not-a-package.pkg", "/").success());
        assertTrue(shell.execute("pwd", "/").success());
        assertTrue(shell.execute("help", "/").output().getFirst().contains("os"));
    }

    @Test
    void pathBasedInstallAndUpgradeRemainAvailable() {
        Fixture fixture = new Fixture(defaultProfile());
        ComputerShell shell = new ComputerShell(fixture.files, fixture.os);
        fixture.files.createDirectory(OsPackageStore.DIRECTORY);
        fixture.files.write("/system/os/first.pkg", OsTestFixtures.pkg("path-first", "1.0.0").content());
        fixture.files.write("/system/os/second.pkg", OsTestFixtures.pkg("path-second", "2.0.0").content());
        assertTrue(shell.execute("os install /system/os/first.pkg", "/").success());
        assertTrue(shell.execute("os upgrade /system/os/second.pkg", "/").success());
        assertEquals("path-second", fixture.os.installed().orElseThrow().manifest().osId());
    }

    @Test
    void builtInPackageInstallsBootsAndLaunchesThroughServerShell() {
        Fixture fixture = new Fixture(defaultProfile());
        ComputerShell shell = new ComputerShell(fixture.files, fixture.os);
        assertTrue(shell.execute("os validate builtin:powerup-basic", "/").success());
        ComputerShell.Result installed = shell.execute("os install builtin:powerup-basic", "/");
        assertTrue(installed.success(), installed.toString());
        assertEquals("installed=powerup-basic version=1.0.0", installed.output().getFirst());
        fixture.boot();
        assertEquals(OsState.READY, fixture.os.state());
        ComputerShell.Result launched = shell.execute("os launch", "/");
        assertTrue(launched.success(), launched.toString());
        for (int index = 0; index < 30 && fixture.lifecycle.isActive(); index++) {
            fixture.lifecycle.tick(true);
        }
        assertEquals(ComputerLifecycleState.READY, fixture.lifecycle.state());
        assertTrue(fixture.lifecycle.output().entries().contains("return=0"));
    }

    @Test
    void launchBeforeBootIsExplicitlyNotReadyAndWorksAfterBoot() {
        Fixture fixture = new Fixture(defaultProfile());
        fixture.os.install(OsTestFixtures.pkg("readiness", "1.0.0"));
        ComputerRuntimeResult early = fixture.os.launchApplication();
        assertFalse(early.isSuccess());
        assertEquals("OS_NOT_READY", early.code());
        fixture.boot();
        assertTrue(fixture.os.isReady());
        assertTrue(fixture.os.launchApplication().isSuccess());
    }

    @Test
    void builtInInstallRejectsUnknownAndAlreadyInstalledPackages() {
        Fixture fixture = new Fixture(defaultProfile());
        ComputerShell shell = new ComputerShell(fixture.files, fixture.os);
        ComputerShell.Result unknown = shell.execute("os install builtin:unknown", "/");
        assertFalse(unknown.success());
        assertEquals("OS_BUILTIN_NOT_FOUND", unknown.code());
        assertTrue(shell.execute("os install builtin:powerup-basic", "/").success());
        ComputerShell.Result duplicate = shell.execute("os install builtin:powerup-basic", "/");
        assertFalse(duplicate.success());
        assertEquals("OS_ALREADY_INSTALLED", duplicate.code());
        assertEquals("powerup-basic", fixture.os.installed().orElseThrow().manifest().osId());
    }

    @Test
    void builtInUpgradeAndComputerIsolationUseIndependentStores() {
        Fixture first = new Fixture(defaultProfile());
        Fixture second = new Fixture(defaultProfile());
        first.os.install(OsTestFixtures.pkg("old", "1.0.0"));
        first.boot();
        ComputerShell shell = new ComputerShell(first.files, first.os);
        assertTrue(shell.execute("os upgrade builtin:powerup-basic", "/").success());
        assertEquals("powerup-basic", first.os.installed().orElseThrow().manifest().osId());
        assertTrue(second.os.installed().isEmpty());
        second.os.install(OsTestFixtures.pkg("second", "1.0.0"));
        assertEquals("second", second.os.installed().orElseThrow().manifest().osId());
        assertEquals("powerup-basic", first.os.installed().orElseThrow().manifest().osId());
    }

    @Test
    void osApplicationLaunchUsesExistingVmAndScheduler() {
        Fixture fixture = new Fixture(defaultProfile());
        fixture.os.install(OsTestFixtures.pkg("application", "1.0.0"));
        fixture.boot();
        ComputerRuntimeResult launched = fixture.os.launchApplication();
        assertTrue(launched.isSuccess(), launched.toString());
        assertTrue(fixture.os.applicationModule("application").isPresent());
        assertTrue(fixture.os.applicationRevision("application") > 0);
        assertTrue(fixture.osApplication.get());
        assertEquals(ComputerLifecycleState.BOOTING, fixture.lifecycle.state());
        for (int index = 0; index < 30 && fixture.lifecycle.isActive(); index++) {
            fixture.lifecycle.tick(true);
        }
        assertEquals(ComputerLifecycleState.READY, fixture.lifecycle.state());
        assertTrue(fixture.lifecycle.output().entries().contains("return=1"));
        assertTrue(fixture.runtime.scheduler().isEmpty());
    }

    @Test
    void existingSourceProgramsStillRunAfterOsInstallation() {
        Fixture fixture = new Fixture(defaultProfile());
        SourceProgramManager sources = new SourceProgramManager(fixture.files, fixture.hardware);
        long revision = sources.create("/programs/user.pys", "def main():\n    return 7\n");
        SourceCompilationResult compiled = sources.compile("/programs/user.pys", revision, -1);
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        LoadedProgram loaded = fixture.files.loadProgram("user");
        fixture.runtime.installProgram(ComputerProgramReference.forModule(ProgramId.of("user"), loaded.module()),
                loaded.module());
        fixture.lifecycle.programInstalled(true);
        assertTrue(fixture.lifecycle.requestRun(true).isSuccess());
        runToCompletion(fixture);
        fixture.os.install(OsTestFixtures.pkg("os", "1.0.0"));
        fixture.boot();
        assertTrue(fixture.files.programIds().contains("user"));
        assertTrue(fixture.lifecycle.requestRun(true).isSuccess());
        runToCompletion(fixture);
        assertTrue(fixture.lifecycle.output().entries().contains("return=7"));
        assertEquals(ComputerRuntimeState.STOPPED, fixture.runtime.state());
    }

    @Test
    void failedActiveDescriptorSwapPreservesCurrentOs() {
        StorageProfile profile = defaultProfile();
        FailingBackend backend = new FailingBackend(new ComputerStorageBackend(profile));
        Fixture fixture = new Fixture(backend, profile);
        fixture.os.install(OsTestFixtures.pkg("stable", "1.0.0"));
        fixture.boot();
        backend.failAt = backend.writes + 2;
        assertThrows(StorageException.class,
                () -> fixture.os.upgrade(OsTestFixtures.pkg("candidate", "2.0.0")));
        assertEquals("stable", fixture.os.installed().orElseThrow().manifest().osId());
    }

    private static void runToCompletion(Fixture fixture) {
        for (int index = 0; index < 40 && fixture.lifecycle.isActive(); index++) {
            fixture.lifecycle.tick(true);
        }
        assertEquals(ComputerLifecycleState.READY, fixture.lifecycle.state());
    }

    private static StorageProfile defaultProfile() {
        return ComputerHardwareProfile.defaults().toStorageProfile();
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static final class FailingBackend implements StorageBackend {
        private final ComputerStorageBackend delegate;
        private int writes;
        private int failAt = -1;

        private FailingBackend(ComputerStorageBackend delegate) {
            this.delegate = delegate;
        }

        @Override
        public byte[] read(StorageIdentifier id) {
            return delegate.read(id);
        }

        @Override
        public void write(StorageIdentifier id, byte[] payload) {
            beforeWrite();
            delegate.write(id, payload);
        }

        @Override
        public void atomicReplace(StorageIdentifier id, byte[] payload, long expectedGeneration) {
            beforeWrite();
            delegate.atomicReplace(id, payload, expectedGeneration);
        }

        @Override
        public boolean delete(StorageIdentifier id) {
            return delegate.delete(id);
        }

        @Override
        public boolean exists(StorageIdentifier id) {
            return delegate.exists(id);
        }

        @Override
        public StorageMetadata metadata(StorageIdentifier id) {
            return delegate.metadata(id);
        }

        @Override
        public StorageQuota quota() {
            return delegate.quota();
        }

        @Override
        public List<StorageMetadata> list(String namespace, String prefix, StorageIdentifier after, int limit) {
            return delegate.list(namespace, prefix, after, limit);
        }

        @Override
        public void recover() {
            delegate.recover();
        }

        private void beforeWrite() {
            writes++;
            if (writes == failAt) {
                throw new StorageException("INJECTED_WRITE_FAILURE", "Injected storage failure");
            }
        }
    }

    private static final class Fixture {
        private final StorageBackend backend;
        private final StorageProfile profile;
        private final ComputerHardwareProfile hardware = ComputerHardwareProfile.defaults();
        private final ComputerFileSystem files;
        private final ComputerRuntime runtime;
        private final ComputerLifecycle lifecycle;
        private final ComputerOperatingSystem os;
        private final AtomicBoolean osApplication = new AtomicBoolean();

        private Fixture(StorageProfile profile) {
            this(new ComputerStorageBackend(profile), profile);
        }

        private Fixture(StorageBackend backend, StorageProfile profile) {
            this.backend = backend;
            this.profile = profile;
            this.files = new ComputerFileSystem(backend, profile,
                    new ProgramRepository(backend, PbcVerificationProfile.defaults()));
            DeviceId deviceId = DeviceId.of("computer-os-test-" + ++nextDevice);
            DeviceMetadata metadata = new DeviceMetadata(deviceId, "test.device", "Test computer",
                    hardware.supportedCapabilities(), DeviceState.AVAILABLE, hardware.toDeviceResourceProfile(),
                    ApiVersion.V1_0);
            this.runtime = new ComputerRuntime(deviceId, hardware, new TestDeviceAdapter(metadata));
            this.lifecycle = new ComputerLifecycle(runtime);
            assertTrue(lifecycle.activate(true));
            this.os = new ComputerOperatingSystem(files, hardware, runtime, lifecycle, osApplication::set);
            this.os.activate(true);
        }

        private void boot() {
            for (int index = 0; index < 4; index++) {
                os.tick(true);
            }
        }
    }
}
