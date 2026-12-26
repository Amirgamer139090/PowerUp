package dev.powerup.runtime.device;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.integration.neoforge.ComputerStorageBackend;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.FileStorageBackend;
import dev.powerup.runtime.storage.ProgramRepository;
import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageProfile;
import dev.powerup.runtime.storage.VirtualPath;
import dev.powerup.runtime.vm.VmCheckpointProfile;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GuestFileApiTest {
    @TempDir
    Path temporaryDirectory;
    private static final DeviceId DEVICE = DeviceId.of("file-device");
    private static final ProgramId PROGRAM = ProgramId.of("file-program");

    @Test
    void guestFileRoundTripUsesRealVmPipeline() {
        Harness harness = new Harness(CapabilityProfile.of(Capability.STORAGE));
        TaskSnapshot result = harness.run("""
                def main():
                    handle = powerup.file.open('/data/hello.txt', 'w+')
                    powerup.file.write(handle, 'hello')
                    powerup.file.seek(handle, 0)
                    text = powerup.file.read(handle, -1)
                    powerup.file.close(handle)
                    return text
                """);
        assertEquals(TaskStatus.COMPLETED, result.status(), result.diagnostics().toString());
        assertEquals("hello", ((StringValue) result.result().orElseThrow().valueOrThrow()).value());
    }

    @Test
    void appendAndUtf8PositionsAreDeterministic() {
        Harness harness = new Harness(CapabilityProfile.of(Capability.STORAGE));
        TaskSnapshot result = harness.run("""
                def main():
                    handle = powerup.file.open('/data/utf8.txt', 'w')
                    powerup.file.write(handle, 'a')
                    powerup.file.close(handle)
                    handle = powerup.file.open('/data/utf8.txt', 'a')
                    powerup.file.write(handle, '😀b')
                    powerup.file.close(handle)
                    handle = powerup.file.open('/data/utf8.txt', 'r+')
                    powerup.file.seek(handle, 1)
                    character = powerup.file.read(handle, 1)
                    powerup.file.close(handle)
                    return character
                """);
        assertEquals(TaskStatus.COMPLETED, result.status(), result.diagnostics().toString());
        assertEquals("😀", ((StringValue) result.result().orElseThrow().valueOrThrow()).value());
    }

    @Test
    void traversalAndClosedHandlesBecomeGuestValueErrors() {
        Harness harness = new Harness(CapabilityProfile.of(Capability.STORAGE));
        TaskSnapshot result = harness.run("""
                def main():
                    try:
                        powerup.file.open('/data/../config/secret', 'w')
                    except ValueError:
                        pass
                    handle = powerup.file.open('/data/closed.txt', 'w')
                    powerup.file.close(handle)
                    try:
                        powerup.file.read(handle, -1)
                    except ValueError:
                        return 42
                    return 0
                """);
        assertEquals(TaskStatus.COMPLETED, result.status(), result.diagnostics().toString());
        assertEquals(42, ((IntValue) result.result().orElseThrow().valueOrThrow()).value());
    }

    @Test
    void storageCapabilityIsDefaultDeny() {
        Harness harness = new Harness(CapabilityProfile.empty());
        TaskSnapshot result = harness.run("""
                def main():
                    return powerup.file.exists('/data/hello.txt')
                """);
        assertEquals(TaskStatus.FAILED, result.status());
        assertFalse(result.diagnostics().isEmpty());
    }


    @Test
    void overwriteDirectoriesRenameAndMetadataWork() {
        Harness harness = new Harness(CapabilityProfile.of(Capability.STORAGE));
        TaskSnapshot result = harness.run("""
                def main():
                    powerup.file.mkdir('/data/docs')
                    handle = powerup.file.open('/data/docs/a.txt', 'w+')
                    powerup.file.write(handle, 'abcdef')
                    powerup.file.seek(handle, 2)
                    powerup.file.write(handle, 'XY')
                    powerup.file.close(handle)
                    powerup.file.rename('/data/docs/a.txt', '/data/docs/b.txt')
                    names = powerup.file.list('/data/docs')
                    metadata = powerup.file.stat('/data/docs/b.txt')
                    powerup.file.remove('/data/docs/b.txt')
                    powerup.file.removeDirectory('/data/docs')
                    return names
                """);
        assertEquals(TaskStatus.COMPLETED, result.status(), result.diagnostics().toString());
        ListValue names = (ListValue) result.result().orElseThrow().valueOrThrow();
        assertEquals(1, names.size());
        assertEquals("b.txt", ((StringValue) names.get(0)).value());
    }

    @Test
    void handleLimitIsEnforcedBeforeAnotherOpen() {
        StringBuilder source = new StringBuilder("def main():\n");
        for (int i = 0; i < 17; i++) {
            source.append("    handle").append(i).append(" = powerup.file.open('/data/limit.txt', 'w')\n");
        }
        source.append("    return 1\n");
        Harness harness = new Harness(CapabilityProfile.of(Capability.STORAGE));
        TaskSnapshot result = harness.run(source.toString());
        assertEquals(TaskStatus.FAILED, result.status());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("FILE_HANDLE_LIMIT")),
                result.diagnostics().toString());
    }

    @Test
    void storageQuotaFailuresAreStructured() {
        StorageProfile profile = new StorageProfile(128, 128, 128, 128, 128, 80, 16, 16);
        Harness harness = new Harness(CapabilityProfile.of(Capability.STORAGE),
                new ComputerStorageBackend(profile), DeviceQuota.defaults());
        TaskSnapshot result = harness.run("""
                def main():
                    handle = powerup.file.open('/data/quota.txt', 'w')
                    powerup.file.write(handle, '123456789012345678901234567890123456789012345678901234567890')
                    powerup.file.close(handle)
                    return 1
                """);
        assertEquals(TaskStatus.FAILED, result.status());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("FILE_QUOTA_EXCEEDED")),
                result.diagnostics().toString());
    }

    @Test
    void persistenceSurvivesAdapterRecreation() {
        ComputerStorageBackend storage = new ComputerStorageBackend(StorageProfile.defaults());
        Harness first = new Harness(CapabilityProfile.of(Capability.STORAGE), storage, DeviceQuota.defaults());
        TaskSnapshot written = first.run("""
                def main():
                    handle = powerup.file.open('/data/persistent.txt', 'w')
                    powerup.file.write(handle, 'saved')
                    powerup.file.close(handle)
                    return 1
                """);
        assertEquals(TaskStatus.COMPLETED, written.status(), written.diagnostics().toString());
        ComputerStorageBackend restored = ComputerStorageBackend.deserialize(storage.serialize(), StorageProfile.defaults());
        Harness second = new Harness(CapabilityProfile.of(Capability.STORAGE), restored, DeviceQuota.defaults());
        TaskSnapshot read = second.run("""
                def main():
                    handle = powerup.file.open('/data/persistent.txt', 'r')
                    text = powerup.file.read(handle, -1)
                    powerup.file.close(handle)
                    return text
                """);
        assertEquals(TaskStatus.COMPLETED, read.status(), read.diagnostics().toString());
        assertEquals("saved", ((StringValue) read.result().orElseThrow().valueOrThrow()).value());
    }

    @Test
    void programsHaveIsolatedVirtualRoots() {
        ComputerStorageBackend storage = new ComputerStorageBackend(StorageProfile.defaults());
        Harness first = new Harness(CapabilityProfile.of(Capability.STORAGE), storage, DeviceQuota.defaults(),
                ProgramId.of("program-a"));
        Harness second = new Harness(CapabilityProfile.of(Capability.STORAGE), storage, DeviceQuota.defaults(),
                ProgramId.of("program-b"));
        TaskSnapshot written = first.run("""
                def main():
                    handle = powerup.file.open('/data/shared.txt', 'w')
                    powerup.file.write(handle, 'first')
                    powerup.file.close(handle)
                    return 1
                """);
        assertEquals(TaskStatus.COMPLETED, written.status(), written.diagnostics().toString());
        TaskSnapshot isolated = second.run("""
                def main():
                    return powerup.file.exists('/data/shared.txt')
                """);
        assertEquals(TaskStatus.COMPLETED, isolated.status(), isolated.diagnostics().toString());
        assertEquals(false, ((dev.powerup.runtime.BooleanValue) isolated.result().orElseThrow().valueOrThrow()).value());
        TaskSnapshot secondWrite = second.run("""
                def main():
                    handle = powerup.file.open('/data/shared.txt', 'w')
                    powerup.file.write(handle, 'second')
                    powerup.file.close(handle)
                    return 1
                """);
        assertEquals(TaskStatus.COMPLETED, secondWrite.status(), secondWrite.diagnostics().toString());
        TaskSnapshot firstRead = first.run("""
                def main():
                    handle = powerup.file.open('/data/shared.txt', 'r')
                    text = powerup.file.read(handle, -1)
                    powerup.file.close(handle)
                    return text
                """);
        assertEquals("first", ((StringValue) firstRead.result().orElseThrow().valueOrThrow()).value());
    }

    @Test
    void invalidModesMissingFilesAndReadSizesAreCatchable() {
        Harness harness = new Harness(CapabilityProfile.of(Capability.STORAGE));
        TaskSnapshot result = harness.run("""
                def main():
                    caught = 0
                    try:
                        powerup.file.open('/data/invalid.txt', 'bad')
                    except ValueError:
                        caught = caught + 1
                    try:
                        powerup.file.open('/data/missing.txt', 'r')
                    except ValueError:
                        caught = caught + 1
                    try:
                        powerup.file.open('/data', 'a')
                    except ValueError:
                        caught = caught + 1
                    handle = powerup.file.open('/data/sizes.txt', 'w+')
                    powerup.file.flush(handle)
                    try:
                        powerup.file.read(handle, -2)
                    except ValueError:
                        caught = caught + 1
                    powerup.file.close(handle)
                    return caught
                """);
        assertEquals(TaskStatus.COMPLETED, result.status(), result.diagnostics().toString());
        assertEquals(4, ((IntValue) result.result().orElseThrow().valueOrThrow()).value());
    }

    @Test
    void deviceWorkBudgetRejectsLargeWrites() {
        Harness harness = new Harness(CapabilityProfile.of(Capability.STORAGE),
                new ComputerStorageBackend(StorageProfile.defaults()), new DeviceQuota(100, 10, 1_000_000, 100, 1_000_000));
        TaskSnapshot result = harness.run("""
                def main():
                    handle = powerup.file.open('/data/work.txt', 'w')
                    powerup.file.write(handle, '12345678901')
                    powerup.file.close(handle)
                    return 1
                """);
        assertEquals(TaskStatus.FAILED, result.status());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("DEVICE_QUOTA_EXCEEDED")),
                result.diagnostics().toString());
    }

    @Test
    void adapterFailuresDoNotEscapeAsHostExceptions() {
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory, StorageProfile.defaults(), id -> {
            throw new StorageException("IO_ERROR", "injected adapter failure");
        });
        Harness harness = new Harness(CapabilityProfile.of(Capability.STORAGE), backend, DeviceQuota.defaults());
        TaskSnapshot result = harness.run("""
                def main():
                    handle = powerup.file.open('/data/failure.txt', 'w')
                    powerup.file.close(handle)
                    return 1
                """);
        assertEquals(TaskStatus.FAILED, result.status());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("FILE_STORAGE_FAILURE")),
                result.diagnostics().toString());
    }

    @Test
    void openHandlesBlockCheckpointAndCancellationReleasesThem() {
        Harness harness = new Harness(CapabilityProfile.of(Capability.STORAGE, Capability.TIME));
        TaskSnapshot task = harness.register("""
                def main():
                    handle = powerup.file.open('/data/wait.txt', 'w')
                    powerup.time.wait(5)
                    powerup.file.close(handle)
                    return 1
                """);
        harness.advanceUntilNotReady(task.taskId());
        assertEquals(TaskStatus.WAITING, harness.scheduler.task(task.taskId()).status());
        assertEquals(1, harness.context(task.taskId()).openFileHandleCount());
        assertFalse(harness.context(task.taskId()).checkpoint(VmCheckpointProfile.defaults()).isSuccess());
        assertFalse(harness.scheduler.checkpoint(task.taskId(), VmCheckpointProfile.defaults()).isSuccess());
        harness.scheduler.cancel(task.taskId());
        harness.advanceUntilTerminal(task.taskId());
        assertEquals(0, harness.context(task.taskId()).openFileHandleCount());
    }

    @Test
    void garbageCollectionPreservesSuspendedFileState() {
        Harness harness = new Harness(CapabilityProfile.of(Capability.STORAGE, Capability.TIME));
        TaskSnapshot task = harness.register("""
                def main():
                    handle = powerup.file.open('/data/gc.txt', 'w+')
                    powerup.file.write(handle, 'retained')
                    powerup.time.wait(1)
                    powerup.file.seek(handle, 0)
                    text = powerup.file.read(handle, -1)
                    powerup.file.close(handle)
                    return text
                """);
        harness.advanceUntilNotReady(task.taskId());
        assertEquals(TaskStatus.WAITING, harness.scheduler.task(task.taskId()).status());
        harness.scheduler.collectGarbage();
        harness.advanceUntilTerminal(task.taskId());
        TaskSnapshot result = harness.scheduler.task(task.taskId());
        assertEquals(TaskStatus.COMPLETED, result.status(), result.diagnostics().toString());
        assertEquals("retained", ((StringValue) result.result().orElseThrow().valueOrThrow()).value());
    }

    @Test
    void invalidUtf8IsACatchableGuestError() {
        ComputerStorageBackend storage = new ComputerStorageBackend(StorageProfile.defaults());
        ComputerFileSystem hostFiles = new ComputerFileSystem(storage, StorageProfile.defaults(),
                new ProgramRepository(storage, PbcVerificationProfile.defaults()));
        hostFiles.createDirectory("/data/programs");
        hostFiles.createDirectory("/data/programs/file-program");
        hostFiles.write("/data/programs/file-program/binary.txt", new byte[] {(byte) 0xC3, (byte) 0x28});
        Harness harness = new Harness(CapabilityProfile.of(Capability.STORAGE), storage, DeviceQuota.defaults());
        TaskSnapshot result = harness.run("""
                def main():
                    try:
                        handle = powerup.file.open('/data/binary.txt', 'r')
                        powerup.file.read(handle, -1)
                    except ValueError:
                        return 42
                    return 0
                """);
        assertEquals(TaskStatus.COMPLETED, result.status(), result.diagnostics().toString());
        assertEquals(42, ((IntValue) result.result().orElseThrow().valueOrThrow()).value());
    }

    @Test
    void interruptedReplacementPreservesPreviousGeneration() {
        boolean[] fail = {false};
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory, StorageProfile.defaults(), id -> {
            if (fail[0]) {
                throw new StorageException("IO_ERROR", "injected publish failure");
            }
        });
        Harness harness = new Harness(CapabilityProfile.of(Capability.STORAGE), backend, DeviceQuota.defaults());
        TaskSnapshot first = harness.run("""
                def main():
                    handle = powerup.file.open('/data/atomic.txt', 'w')
                    powerup.file.write(handle, 'original')
                    powerup.file.close(handle)
                    return 1
                """);
        assertEquals(TaskStatus.COMPLETED, first.status(), first.diagnostics().toString());
        fail[0] = true;
        TaskSnapshot failed = harness.run("""
                def main():
                    handle = powerup.file.open('/data/atomic.txt', 'r+')
                    powerup.file.write(handle, 'changed')
                    powerup.file.close(handle)
                    return 1
                """);
        assertEquals(TaskStatus.FAILED, failed.status());
        fail[0] = false;
        TaskSnapshot read = harness.run("""
                def main():
                    handle = powerup.file.open('/data/atomic.txt', 'r')
                    text = powerup.file.read(handle, -1)
                    powerup.file.close(handle)
                    return text
                """);
        assertEquals(TaskStatus.COMPLETED, read.status(), read.diagnostics().toString());
        assertEquals("original", ((StringValue) read.result().orElseThrow().valueOrThrow()).value());
    }

    @Test
    void programStorageProfileLimitsSubtreeGrowth() {
        DeviceMetadata metadata = TestDeviceAdapter.defaultMetadata(DEVICE).withResourceProfile(
                new DeviceResourceProfile(1_000_000, 100, 150));
        ComputerStorageBackend storage = new ComputerStorageBackend(StorageProfile.defaults());
        Harness harness = new Harness(CapabilityProfile.of(Capability.STORAGE),
                storage, DeviceQuota.defaults(), PROGRAM, metadata);
        TaskSnapshot first = harness.run("""
                def main():
                    handle = powerup.file.open('/data/first.txt', 'w')
                    powerup.file.write(handle, '123456789012345678901234567890123456789012345678901234567890')
                    powerup.file.close(handle)
                    return 1
                """);
        assertEquals(TaskStatus.COMPLETED, first.status(), first.diagnostics().toString());
        TaskSnapshot second = harness.run("""
                def main():
                    handle = powerup.file.open('/data/second.txt', 'w')
                    powerup.file.close(handle)
                    return 1
                """);
        assertEquals(TaskStatus.FAILED, second.status());
        assertTrue(second.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("FILE_QUOTA_EXCEEDED")),
                second.diagnostics().toString());
    }

    @Test
    void guestPathParserRejectsHostAndTraversalForms() {
        for (String path : List.of("relative.txt", "../etc/passwd", "/data/../config/x", "/data//x",
                "/data/./x", "C:/Windows/x", "C:\\Windows\\x", "//server/share/x", "/data/\\x",
                "/data/\u0000x")) {
            assertThrows(IllegalArgumentException.class, () -> VirtualPath.parseGuest(path), path);
        }
        assertEquals("/data/file.txt", VirtualPath.parseGuest("/data/file.txt").value());
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult compiled = Compiler.compile(parsed.program());
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        return module;
    }

    private static final class Harness {
        private final Scheduler scheduler = new Scheduler();
        private final DeviceRegistry registry = new DeviceRegistry();
        private final DeviceBindingRegistry bindings = DeviceBindingRegistry.standard();
        private final CapabilityProfile capabilities;
        private final DeviceQuota quota;
        private final ProgramId programId;
        private final TestDeviceAdapter adapter;
        private final Map<Long, DeviceExecutionContext> contexts = new HashMap<>();

        private Harness(CapabilityProfile capabilities) {
            this(capabilities, new ComputerStorageBackend(StorageProfile.defaults()), DeviceQuota.defaults(), PROGRAM);
        }

        private Harness(CapabilityProfile capabilities, StorageBackend storage, DeviceQuota quota) {
            this(capabilities, storage, quota, PROGRAM);
        }

        private Harness(CapabilityProfile capabilities, StorageBackend storage, DeviceQuota quota,
                        ProgramId programId) {
            this(capabilities, storage, quota, programId, TestDeviceAdapter.defaultMetadata(DEVICE));
        }

        private Harness(CapabilityProfile capabilities, StorageBackend storage, DeviceQuota quota,
                        ProgramId programId, DeviceMetadata metadata) {
            this.capabilities = capabilities;
            this.quota = quota;
            this.programId = programId;
            adapter = new TestDeviceAdapter(metadata, registry, storage);
            registry.register(adapter);
        }

        private TaskSnapshot register(String source) {
            return scheduler.register(compile(source), VmExecutionProfile.defaults(), "main", List.of(), taskId -> {
                DeviceExecutionContext context = contexts.computeIfAbsent(taskId, id -> new DeviceExecutionContext(
                        scheduler, id, programId, DEVICE, capabilities, registry, bindings, quota));
                return new DeviceVmBridge(context);
            });
        }

        private DeviceExecutionContext context(long taskId) {
            return contexts.get(taskId);
        }

        private void advanceUntilNotReady(long taskId) {
            for (int i = 0; i < 1000 && scheduler.task(taskId).status() == TaskStatus.READY; i++) {
                scheduler.advanceCycle();
            }
        }

        private void advanceUntilTerminal(long taskId) {
            for (int i = 0; i < 1000 && !isTerminal(scheduler.task(taskId).status()); i++) {
                scheduler.advanceCycle();
            }
        }

        private TaskSnapshot run(String source) {
            TaskSnapshot task = register(source);
            advanceUntilTerminal(task.taskId());
            return scheduler.task(task.taskId());
        }

        private static boolean isTerminal(TaskStatus status) {
            return status == TaskStatus.COMPLETED || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED;
        }
    }
}
