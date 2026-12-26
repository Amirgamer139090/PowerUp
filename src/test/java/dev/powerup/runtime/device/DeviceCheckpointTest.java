package dev.powerup.runtime.device;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.SchedulerCheckpoint;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.storage.CheckpointStore;
import dev.powerup.runtime.storage.FileStorageBackend;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.storage.StorageProfile;
import dev.powerup.runtime.vm.VmCheckpointProfile;
import dev.powerup.runtime.vm.VmCheckpointResult;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DeviceCheckpointTest {
    private static final DeviceId DEVICE = DeviceId.of("device-1");
    private static final ProgramId PROGRAM = ProgramId.of("program-a");

    @TempDir
    Path temporaryDirectory;

    @Test
    void checkpointRoundTripRestoresDeviceContextAndUsage() throws Exception {
        Fixture fixture = fixture(CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        assertTrue(fixture.context.invoke("powerup.system", "info", List.of()).isSuccess());
        DeviceCheckpointManager manager = new DeviceCheckpointManager(fixture.registry, fixture.bindings);
        DeviceCheckpointResult encoded = manager.checkpoint(fixture.context, VmCheckpointProfile.defaults());
        assertTrue(encoded.isSuccess(), encoded.errors().toString());
        DeviceCheckpoint decoded = DeviceCheckpointCodec.decode(encoded.bytesOrThrow(), 1_048_576);
        assertEquals(fixture.context.schedulerTaskId(), decoded.taskId());
        assertEquals(PROGRAM, decoded.programId());
        assertEquals(DEVICE, decoded.deviceId());
        assertEquals(fixture.context.usage(), decoded.usage());
        assertFalse(new String(encoded.bytesOrThrow(), java.nio.charset.StandardCharsets.ISO_8859_1)
                .contains("TestDeviceAdapter"));

        Scheduler restoredScheduler = new Scheduler();
        DeviceRestoreResult restored = manager.restore(encoded.bytesOrThrow(), restoredScheduler, fixture.module,
                VmExecutionProfile.defaults(), VmCheckpointProfile.defaults(), PROGRAM,
                CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        assertTrue(restored.isSuccess(), restored.errors().toString());
        assertEquals(fixture.context.schedulerTaskId(), restored.contextOrThrow().schedulerTaskId());
        assertEquals(fixture.context.usage(), restored.contextOrThrow().usage());
        assertTrue(restored.contextOrThrow().invoke("powerup.system", "info", List.of()).isSuccess());
    }

    @Test
    void restoreRevalidatesPermissionsOwnershipAndDeviceAvailability() {
        Fixture fixture = fixture(CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        DeviceCheckpointManager manager = new DeviceCheckpointManager(fixture.registry, fixture.bindings);
        byte[] checkpoint = manager.checkpoint(fixture.context, VmCheckpointProfile.defaults()).bytesOrThrow();

        CapabilityProfile revoked = CapabilityProfile.of(Capability.values()).without(Capability.ENERGY);
        Scheduler revokedScheduler = new Scheduler();
        DeviceRestoreResult permissionFailure = manager.restore(checkpoint, revokedScheduler, fixture.module,
                VmExecutionProfile.defaults(), VmCheckpointProfile.defaults(), PROGRAM, revoked, DeviceQuota.defaults());
        assertFalse(permissionFailure.isSuccess());
        assertEquals("CHECKPOINT_PERMISSION_CHANGED", permissionFailure.errors().get(0).code());
        assertTrue(revokedScheduler.tasks().isEmpty());

        Scheduler ownershipScheduler = new Scheduler();
        DeviceRestoreResult ownershipFailure = manager.restore(checkpoint, ownershipScheduler, fixture.module,
                VmExecutionProfile.defaults(), VmCheckpointProfile.defaults(), ProgramId.of("program-b"),
                CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        assertEquals("CHECKPOINT_OWNERSHIP_MISMATCH", ownershipFailure.errors().get(0).code());
        assertTrue(ownershipScheduler.tasks().isEmpty());

        assertTrue(fixture.registry.remove(DEVICE));
        Scheduler missingScheduler = new Scheduler();
        DeviceRestoreResult missing = manager.restore(checkpoint, missingScheduler, fixture.module,
                VmExecutionProfile.defaults(), VmCheckpointProfile.defaults(), PROGRAM,
                CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        assertEquals("DEVICE_UNAVAILABLE", missing.errors().get(0).code());
        assertTrue(missingScheduler.tasks().isEmpty());
    }

    @Test
    void pendingOperationAndCorruptionAreRejected() {
        DeviceRegistry registry = new DeviceRegistry();
        DeviceMetadata metadata = TestDeviceAdapter.defaultMetadata(DEVICE);
        VmCheckpointResult[] nested = new VmCheckpointResult[1];
        DeviceExecutionContext[] holder = new DeviceExecutionContext[1];
        DeviceAdapter adapter = new SystemDeviceAdapter() {
            @Override
            public DeviceMetadata metadata() {
                return metadata;
            }

            @Override
            public DeviceOperationResult systemInfo(DeviceCall call) {
                nested[0] = holder[0].checkpoint(VmCheckpointProfile.defaults());
                return DeviceOperationResult.success(call.values().dictionary());
            }
        };
        registry.register(adapter);
        Scheduler scheduler = new Scheduler();
        PbcModule module = compile("def f():\n    return 1\n");
        long task = scheduler.register(module, VmExecutionProfile.defaults(), "f", List.of()).taskId();
        DeviceExecutionContext context = new DeviceExecutionContext(scheduler, task, PROGRAM, DEVICE,
                CapabilityProfile.of(Capability.SYSTEM), registry, DeviceBindingRegistry.standard(), DeviceQuota.defaults());
        holder[0] = context;
        assertTrue(context.invoke("powerup.system", "info", List.of()).isSuccess());
        assertFalse(nested[0].isSuccess());
        assertEquals("CHECKPOINT_PENDING_OPERATION", nested[0].diagnostics().get(0).code());

        Fixture fixture = fixture(CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        DeviceCheckpointManager manager = new DeviceCheckpointManager(fixture.registry, fixture.bindings);
        byte[] checkpoint = manager.checkpoint(fixture.context, VmCheckpointProfile.defaults()).bytesOrThrow();
        checkpoint[checkpoint.length - 1] ^= 1;
        DeviceRestoreResult corrupted = manager.restore(checkpoint, new Scheduler(), fixture.module,
                VmExecutionProfile.defaults(), VmCheckpointProfile.defaults(), PROGRAM,
                CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        assertFalse(corrupted.isSuccess());
    }

    @Test
    void mismatchedSchedulerIdentityIsRejectedBeforeRestore() throws Exception {
        Fixture fixture = fixture(CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        DeviceCheckpointManager manager = new DeviceCheckpointManager(fixture.registry, fixture.bindings);
        DeviceCheckpoint decoded = DeviceCheckpointCodec.decode(
                manager.checkpoint(fixture.context, VmCheckpointProfile.defaults()).bytesOrThrow(), 1_048_576);
        SchedulerCheckpoint nested = SchedulerCheckpoint.fromBytes(decoded.schedulerCheckpoint(), 1_048_576);
        SchedulerCheckpoint mismatched = new SchedulerCheckpoint(nested.taskId() + 1, nested.status(), nested.deadline(),
                nested.instructionsExecuted(), nested.schedulerTime(), nested.vmCheckpoint());
        DeviceCheckpoint changed = new DeviceCheckpoint(decoded.taskId(), decoded.programId(), decoded.deviceId(),
                decoded.apiVersion(), decoded.capabilities(), decoded.schedulerTime(), decoded.usage(),
                mismatched.toBytes(), false);
        byte[] forged = DeviceCheckpointCodec.encode(changed, 1_048_576);
        Scheduler target = new Scheduler();
        DeviceRestoreResult result = manager.restore(forged, target, fixture.module, VmExecutionProfile.defaults(),
                VmCheckpointProfile.defaults(), PROGRAM, CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        assertFalse(result.isSuccess());
        assertEquals("CHECKPOINT_COMPATIBILITY", result.errors().get(0).code());
        assertTrue(target.tasks().isEmpty());
    }

    @Test
    void restoredUsageCannotExceedCurrentQuota() {
        Fixture fixture = fixture(CapabilityProfile.of(Capability.SYSTEM), DeviceQuota.defaults());
        assertTrue(fixture.context.invoke("powerup.system", "info", List.of()).isSuccess());
        DeviceCheckpointManager manager = new DeviceCheckpointManager(fixture.registry, fixture.bindings);
        byte[] checkpoint = manager.checkpoint(fixture.context, VmCheckpointProfile.defaults()).bytesOrThrow();
        DeviceQuota noOperations = new DeviceQuota(0, 100, 1_000, 10, 1_000);
        DeviceRestoreResult result = manager.restore(checkpoint, new Scheduler(), fixture.module,
                VmExecutionProfile.defaults(), VmCheckpointProfile.defaults(), PROGRAM,
                CapabilityProfile.of(Capability.SYSTEM), noOperations);
        assertFalse(result.isSuccess());
        assertEquals("DEVICE_QUOTA_EXCEEDED", result.errors().get(0).code());
    }

    @Test
    void waitingDeadlineSurvivesDeviceCheckpointRestore() {
        Fixture fixture = fixture(CapabilityProfile.of(Capability.TIME), DeviceQuota.defaults());
        DeviceOperationResult wait = fixture.context.invoke("powerup.time", "wait",
                List.of(new dev.powerup.runtime.ValueRuntime().integer(5)));
        assertTrue(wait.isSuccess(), wait.error().toString());
        assertEquals(TaskStatus.WAITING, fixture.context.task().status());
        DeviceCheckpointManager manager = new DeviceCheckpointManager(fixture.registry, fixture.bindings);
        byte[] checkpoint = manager.checkpoint(fixture.context, VmCheckpointProfile.defaults()).bytesOrThrow();
        DeviceRestoreResult restored = manager.restore(checkpoint, new Scheduler(), fixture.module,
                VmExecutionProfile.defaults(), VmCheckpointProfile.defaults(), PROGRAM,
                CapabilityProfile.of(Capability.TIME), DeviceQuota.defaults());
        assertTrue(restored.isSuccess(), restored.errors().toString());
        assertEquals(TaskStatus.WAITING, restored.contextOrThrow().task().status());
        assertEquals(5, restored.contextOrThrow().task().deadline().orElseThrow());
    }

    @Test
    void checkpointStoreRestoresDeviceRecord() {
        Fixture fixture = fixture(CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        DeviceCheckpointManager manager = new DeviceCheckpointManager(fixture.registry, fixture.bindings);
        byte[] checkpoint = manager.checkpoint(fixture.context, VmCheckpointProfile.defaults()).bytesOrThrow();
        CheckpointStore store = new CheckpointStore(new FileStorageBackend(temporaryDirectory), StorageProfile.defaults());
        StorageIdentifier id = StorageIdentifier.of("checkpoint/device-task");
        store.write(id, checkpoint);
        DeviceRestoreResult restored = store.restoreDevice(id, manager, new Scheduler(), fixture.module,
                VmExecutionProfile.defaults(), VmCheckpointProfile.defaults(), PROGRAM,
                CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        assertTrue(restored.isSuccess(), restored.errors().toString());
    }

    @Test
    void failedRestoreDoesNotPublishATask() {
        Fixture fixture = fixture(CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        DeviceCheckpointManager manager = new DeviceCheckpointManager(fixture.registry, fixture.bindings);
        byte[] checkpoint = manager.checkpoint(fixture.context, VmCheckpointProfile.defaults()).bytesOrThrow();
        PbcModule other = compile("def f():\n    return 2\n");
        Scheduler target = new Scheduler();
        DeviceRestoreResult result = manager.restore(checkpoint, target, other, VmExecutionProfile.defaults(),
                VmCheckpointProfile.defaults(), PROGRAM, CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        assertFalse(result.isSuccess());
        assertTrue(target.tasks().isEmpty());
    }

    @Test
    void pendingCheckpointRecordsCannotBeEncoded() throws Exception {
        Fixture fixture = fixture(CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        DeviceCheckpointManager manager = new DeviceCheckpointManager(fixture.registry, fixture.bindings);
        byte[] bytes = manager.checkpoint(fixture.context, VmCheckpointProfile.defaults()).bytesOrThrow();
        DeviceCheckpoint decoded = DeviceCheckpointCodec.decode(bytes, 1_048_576);
        DeviceCheckpoint pending = new DeviceCheckpoint(decoded.taskId(), decoded.programId(), decoded.deviceId(),
                decoded.apiVersion(), decoded.capabilities(), decoded.schedulerTime(), decoded.usage(),
                decoded.schedulerCheckpoint(), true);
        assertThrows(DeviceCheckpointException.class,
                () -> DeviceCheckpointCodec.encode(pending, 1_048_576));
    }

    private Fixture fixture(CapabilityProfile capabilities, DeviceQuota quota) {
        Scheduler scheduler = new Scheduler();
        PbcModule module = compile("def f():\n    return 1\n");
        long task = scheduler.register(module, VmExecutionProfile.defaults(), "f", List.of()).taskId();
        DeviceRegistry registry = new DeviceRegistry();
        TestDeviceAdapter adapter = new TestDeviceAdapter(TestDeviceAdapter.defaultMetadata(DEVICE), registry,
                new FileStorageBackend(temporaryDirectory));
        registry.register(adapter);
        DeviceBindingRegistry bindings = DeviceBindingRegistry.standard();
        DeviceExecutionContext context = new DeviceExecutionContext(scheduler, task, PROGRAM, DEVICE, capabilities,
                registry, bindings, quota);
        return new Fixture(scheduler, module, registry, bindings, context);
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        Program program = parsed.program();
        CompilationResult compiled = Compiler.compile(program);
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        return module;
    }

    private record Fixture(Scheduler scheduler, PbcModule module, DeviceRegistry registry,
                           DeviceBindingRegistry bindings, DeviceExecutionContext context) {
    }
}
