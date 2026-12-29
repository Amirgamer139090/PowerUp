package dev.powerup.standalone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.storage.StorageProfile;
import dev.powerup.runtime.vm.VmExecutionStatus;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StandaloneSecurityTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void privilegedCapabilitiesAreDeniedByDefault() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                RuntimeLimits.defaults(), CapabilityPolicy.defaults(), out, err))) {
            RuntimeResult file = runtime.executeSource("denied", "powerup.file.exists(\"/data/x\")\n");
            assertEquals(VmExecutionStatus.FAILED, file.status());
            assertTrue(file.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().contains("PERMISSION")));

            RuntimeResult environment = runtime.executeSource("denied_env", "value = powerup.io.getenv(\"HOME\")\n");
            assertEquals(VmExecutionStatus.FAILED, environment.status());
            assertTrue(environment.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().contains("PERMISSION")));
        }
    }

    @Test
    void environmentRequiresAnExplicitGrantAndReturnsOnlyGuestValues() {
        RuntimeLimits limits = RuntimeLimits.defaults();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        var configuration = StandaloneTestSupport.configuration(limits, CapabilityPolicy.defaults().with(
                CapabilityPolicy.Capability.ENVIRONMENT), new java.io.ByteArrayInputStream(new byte[0]), out, err,
                Map.of("TOKEN", "guest-value"), null);
        try (StandaloneRuntime runtime = StandaloneRuntime.create(configuration)) {
            RuntimeResult result = runtime.executeSource("env", "value = powerup.io.getenv(\"TOKEN\")\n");
            assertTrue(result.isSuccess(), result.diagnostics().toString());
            assertEquals("guest-value", ((StringValue) result.globals().get("value")).value());
        }
    }

    @Test
    void inputDoesNotBlockWhenNoDataIsAvailable() {
        RuntimeLimits limits = RuntimeLimits.defaults();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        var configuration = StandaloneTestSupport.configuration(limits,
                CapabilityPolicy.defaults().with(CapabilityPolicy.Capability.STDIN),
                new java.io.ByteArrayInputStream(new byte[0]), out, err, Map.of(), null);
        try (StandaloneRuntime runtime = StandaloneRuntime.create(configuration)) {
            RuntimeResult result = runtime.executeSource("input", "value = powerup.io.readLine()\n");
            assertTrue(result.isSuccess(), result.diagnostics().toString());
            assertTrue(result.globals().get("value") instanceof NoneValue);
        }
    }

    @Test
    void outputLimitStopsFurtherGuestOutput() {
        RuntimeLimits limits = RuntimeLimits.builder().maxOutputBytes(8).build();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                limits, CapabilityPolicy.defaults(), out, err))) {
            RuntimeResult result = runtime.executeSource("output", "print(\"12345\")\nprint(\"67890\")\n");
            assertEquals(4, result.exitCode());
            assertTrue(result.outputLimitExceeded());
            assertEquals("12345\n", out.toString());
        }
    }

    @Test
    void guestPathsCannotTraverseOutsideVirtualStorage() {
        RuntimeLimits limits = RuntimeLimits.defaults();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        var configuration = StandaloneTestSupport.configuration(limits,
                CapabilityPolicy.defaults().with(CapabilityPolicy.Capability.VIRTUAL_STORAGE), out, err);
        try (StandaloneRuntime runtime = StandaloneRuntime.create(configuration)) {
            RuntimeResult result = runtime.executeSource("traversal", "powerup.file.exists(\"/data/../secret\")\n");
            assertEquals(VmExecutionStatus.FAILED, result.status());
            assertFalse(result.diagnostics().isEmpty());
        }
    }

    @Test
    void storageBackendEnforcesQuotaAndRecordLimits() {
        StorageProfile profile = new StorageProfile(128, 128, 128, 128, 128, 32, 8, 1);
        InMemoryStorageBackend backend = new InMemoryStorageBackend(profile);
        StorageException quota = assertThrows(StorageException.class,
                () -> backend.write(StorageIdentifier.of("data", "key"), new byte[] {1}));
        assertEquals("QUOTA_EXCEEDED", quota.code());
        backend.close();
        assertThrows(IllegalStateException.class,
                () -> backend.exists(StorageIdentifier.of("data", "key")));
    }

    @Test
    void openHandlesAreReleasedOnSessionClose() {
        RuntimeLimits limits = RuntimeLimits.defaults();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        var configuration = StandaloneTestSupport.configuration(limits,
                CapabilityPolicy.defaults().with(CapabilityPolicy.Capability.VIRTUAL_STORAGE), out, err);
        try (StandaloneRuntime runtime = StandaloneRuntime.create(configuration)) {
            RuntimeSession session = runtime.createSession(ProgramSource.source("handles",
                    "handle = powerup.file.open(\"/data/file\", \"w\")\npowerup.file.write(handle, \"data\")\n"));
            assertTrue(session.run().isSuccess(), session.resultOrThrow().diagnostics().toString());
            assertEquals(1, session.openFileHandles());
            session.close();
            assertEquals(0, session.openFileHandles());
        }
    }

    @Test
    void symbolicLinksCannotEscapeConfinedModuleRoots() throws Exception {
        Path root = Files.createDirectory(temporaryDirectory.resolve("modules"));
        Path outside = Files.createDirectory(temporaryDirectory.resolve("outside"));
        Files.writeString(outside.resolve("secret.pu"), "print(\"ESCAPED\")\n");
        Files.createSymbolicLink(root.resolve("escape"), outside);
        RuntimeLimits limits = RuntimeLimits.defaults();
        HostServices services = HostServices.inMemory(limits, root);
        try {
            StandaloneModuleLoader loader = new StandaloneModuleLoader(services, limits, true,
                    List.of(ProgramSource.source("main", "import escape.secret\n")));
            assertThrows(IllegalArgumentException.class, () -> loader.loadModule("escape.secret"));
        } finally {
            services.close();
        }

        Path link = temporaryDirectory.resolve("root-link");
        Files.createSymbolicLink(link, root);
        assertThrows(IllegalArgumentException.class, () -> HostServices.fileBacked(link, limits));
    }

    @Test
    void networkAndProcessGrantsAreRejectedInsteadOfBeingSilentlyIgnored() {
        assertThrows(IllegalArgumentException.class, () -> RuntimeConfiguration.builder()
                .capabilities(CapabilityPolicy.of(CapabilityPolicy.Capability.NETWORK)).build());
        assertThrows(IllegalArgumentException.class, () -> RuntimeConfiguration.builder()
                .capabilities(CapabilityPolicy.of(CapabilityPolicy.Capability.PROCESS)).build());
    }
}
