package dev.powerup.runtime.device;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.BooleanValue;
import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.storage.FileStorageBackend;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DeviceApiTest {
    private static final DeviceId DEVICE = DeviceId.of("device-1");
    private static final DeviceId OTHER_DEVICE = DeviceId.of("device-2");
    private static final ProgramId PROGRAM = ProgramId.of("program-a");

    @TempDir
    Path temporaryDirectory;

    @Test
    void registryAndCapabilitiesAreDefaultDeny() {
        Fixture denied = fixture(CapabilityProfile.empty(), DeviceQuota.defaults());
        DeviceOperationResult result = denied.context.invoke("powerup.system", "info", List.of());
        assertStatus(DeviceOperationResult.Status.PERMISSION_DENIED, result);
        assertFalse(result.error().orElseThrow().catchable());

        Fixture allowed = fixture(CapabilityProfile.of(Capability.SYSTEM), DeviceQuota.defaults());
        assertTrue(allowed.context.invoke("powerup.system", "info", List.of()).isSuccess());
        assertStatus(DeviceOperationResult.Status.PERMISSION_DENIED,
                allowed.context.invoke("powerup.energy", "state", List.of()));
        assertThrows(IllegalArgumentException.class, () -> allowed.registry.register(allowed.adapter));
        assertTrue(allowed.registry.remove(DEVICE));
        assertStatus(DeviceOperationResult.Status.DEVICE_UNAVAILABLE,
                allowed.context.invoke("powerup.system", "info", List.of()));
        assertFalse(allowed.registry.remove(DEVICE));
        assertThrows(IllegalArgumentException.class, () -> allowed.registry.register(allowed.adapter));
        DeviceRegistry removedRegistry = new DeviceRegistry();
        TestDeviceAdapter removedAdapter = new TestDeviceAdapter(DEVICE);
        assertThrows(IllegalArgumentException.class, () -> removedRegistry.register(
                removedAdapter.metadata().withState(DeviceState.REMOVED), removedAdapter));
    }

    @Test
    void revocationAndDeviceGrantsAreCheckedAtOperationTime() {
        Fixture fixture = fixture(CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        TaskSnapshot secondTask = fixture.scheduler.register(fixture.module, VmExecutionProfile.defaults(), "f", List.of());
        DeviceExecutionContext other = new DeviceExecutionContext(fixture.scheduler, secondTask.taskId(), PROGRAM,
                DEVICE, CapabilityProfile.empty(), fixture.registry, fixture.bindings, DeviceQuota.defaults());
        assertStatus(DeviceOperationResult.Status.PERMISSION_DENIED,
                other.invoke("powerup.system", "info", List.of()));
        assertTrue(fixture.context.invoke("powerup.system", "info", List.of()).isSuccess());

        fixture.context.revokeCapability(Capability.ENERGY);
        fixture.context.revokeCapability(Capability.ENERGY);
        assertStatus(DeviceOperationResult.Status.PERMISSION_DENIED,
                fixture.context.invoke("powerup.energy", "state", List.of()));
        assertTrue(fixture.registry.revokeCapability(DEVICE, Capability.SYSTEM));
        assertFalse(fixture.registry.revokeCapability(DEVICE, Capability.SYSTEM));
        assertStatus(DeviceOperationResult.Status.PERMISSION_DENIED,
                fixture.context.invoke("powerup.system", "info", List.of()));

        CapabilityProfile restricted = CapabilityProfile.of(Capability.values())
                .withDeviceGrant(DEVICE, Set.of(Capability.SYSTEM));
        DeviceExecutionContext restrictedContext = new DeviceExecutionContext(fixture.scheduler, secondTask.taskId(),
                PROGRAM, DEVICE, restricted, fixture.registry, fixture.bindings, DeviceQuota.defaults());
        assertStatus(DeviceOperationResult.Status.PERMISSION_DENIED,
                restrictedContext.invoke("powerup.energy", "state", List.of()));
    }

    @Test
    void domainApisReturnDeterministicValues() {
        Fixture fixture = fixture(CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        assertInstanceOf(DictValue.class, fixture.context.invoke("powerup.system", "info", List.of()).valueOrThrow());
        assertEquals("program-a", string(fixture.context.invoke("powerup.system", "program", List.of())));
        assertEquals(0, integer(fixture.context.invoke("powerup.time", "logicalTime", List.of())));
        assertEquals(100, integer(fixture.context.invoke("powerup.time", "ticksToMillis",
                List.of(new ValueRuntime().integer(2)))));

        ListValue energy = (ListValue) fixture.context.invoke("powerup.energy", "state", List.of()).valueOrThrow();
        assertEquals(500, integer(energy.get(0)));
        assertEquals(1_000, integer(energy.get(1)));
        assertEquals(30, integer(fixture.context.invoke("powerup.energy", "extract",
                List.of(new ValueRuntime().integer(30)))));
        assertEquals(20, integer(fixture.context.invoke("powerup.energy", "insert",
                List.of(new ValueRuntime().integer(20)))));
        energy = (ListValue) fixture.context.invoke("powerup.energy", "state", List.of()).valueOrThrow();
        assertEquals(490, integer(energy.get(0)));

        assertEquals("running", string(fixture.context.invoke("powerup.machine", "start", List.of())));
        fixture.adapter.setMachineProgress(45);
        assertEquals(45, integer(fixture.context.invoke("powerup.machine", "progress", List.of())));
        assertTrue(bool(fixture.context.invoke("powerup.machine", "configure",
                List.of(new ValueRuntime().string("mode"), new ValueRuntime().string("eco")))));
        assertEquals("stopped", string(fixture.context.invoke("powerup.machine", "stop", List.of())));

        DictValue reading = (DictValue) fixture.context.invoke("powerup.sensor", "read", List.of()).valueOrThrow();
        assertTrue(bool(reading.get(new ValueRuntime().string("valid"))));
        assertEquals("sensor-1", string(reading.get(new ValueRuntime().string("sensorId"))));
        assertEquals("temperature", string(reading.get(new ValueRuntime().string("sensorType"))));
        assertEquals("stopped", string(fixture.context.invoke("powerup.machine", "state", List.of())));

        ListValue position = (ListValue) fixture.context.invoke("powerup.robot", "move",
                List.of(new ValueRuntime().integer(1), new ValueRuntime().integer(2), new ValueRuntime().integer(3)))
                .valueOrThrow();
        assertEquals(1, integer(position.get(0)));
        assertEquals(2, integer(position.get(1)));
        assertEquals(3, integer(position.get(2)));
        assertEquals("WEST", string(fixture.context.invoke("powerup.robot", "setOrientation",
                List.of(new ValueRuntime().string("WEST")))));
        assertEquals(2, integer(fixture.context.invoke("powerup.robot", "addItem",
                List.of(new ValueRuntime().string("stone"), new ValueRuntime().integer(2)))));
        DictValue robotStatus = (DictValue) fixture.context.invoke("powerup.robot", "status", List.of()).valueOrThrow();
        assertEquals("inventory", string(robotStatus.get(new ValueRuntime().string("action"))));
        assertEquals("device-1", string(robotStatus.get(new ValueRuntime().string("id"))));
    }

    @Test
    void invalidNumericValuesDoNotMutateState() {
        Fixture fixture = fixture(CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        assertStatus(DeviceOperationResult.Status.INVALID_ARGUMENT, fixture.context.invoke("powerup.energy", "extract",
                List.of(new ValueRuntime().integer(-1))));
        assertStatus(DeviceOperationResult.Status.INVALID_ARGUMENT, fixture.context.invoke("powerup.energy", "insert",
                List.of(new ValueRuntime().integer(1_001))));
        ListValue energy = (ListValue) fixture.context.invoke("powerup.energy", "state", List.of()).valueOrThrow();
        assertEquals(500, integer(energy.get(0)));
        assertStatus(DeviceOperationResult.Status.INVALID_ARGUMENT, fixture.context.invoke("powerup.time", "ticksToMillis",
                List.of(new ValueRuntime().integer(-1))));
        assertStatus(DeviceOperationResult.Status.INVALID_ARGUMENT, fixture.context.invoke("powerup.robot", "move",
                List.of(new ValueRuntime().integer(1_001), new ValueRuntime().integer(0), new ValueRuntime().integer(0))));
        ListValue position = (ListValue) fixture.context.invoke("powerup.robot", "move",
                List.of(new ValueRuntime().integer(0), new ValueRuntime().integer(0), new ValueRuntime().integer(0)))
                .valueOrThrow();
        assertEquals(0, integer(position.get(0)));
        assertStatus(DeviceOperationResult.Status.INVALID_ARGUMENT, fixture.context.invoke("powerup.time", "wait",
                List.of(new ValueRuntime().integer(Long.MAX_VALUE))));
        assertEquals(TaskStatus.READY, fixture.context.task().status());
    }

    @Test
    void energyTransferChecksBothEndpointsAndIsAtomic() {
        DeviceRegistry registry = new DeviceRegistry();
        TestDeviceAdapter source = new TestDeviceAdapter(TestDeviceAdapter.defaultMetadata(DEVICE), registry, null);
        TestDeviceAdapter destination = new TestDeviceAdapter(TestDeviceAdapter.defaultMetadata(OTHER_DEVICE), registry, null);
        source.setEnergy(500, 1_000, 100);
        destination.setEnergy(100, 1_000, 100);
        registry.register(source);
        registry.register(destination);
        Scheduler scheduler = new Scheduler();
        PbcModule module = compile("def f():\n    return 1\n");
        long sourceTask = scheduler.register(module, VmExecutionProfile.defaults(), "f", List.of()).taskId();
        long destinationTask = scheduler.register(module, VmExecutionProfile.defaults(), "f", List.of()).taskId();
        DeviceExecutionContext sourceContext = new DeviceExecutionContext(scheduler, sourceTask, PROGRAM, DEVICE,
                CapabilityProfile.of(Capability.values()), registry, DeviceBindingRegistry.standard(), DeviceQuota.defaults());
        DeviceExecutionContext destinationContext = new DeviceExecutionContext(scheduler, destinationTask,
                ProgramId.of("program-b"), OTHER_DEVICE, CapabilityProfile.of(Capability.SYSTEM), registry,
                DeviceBindingRegistry.standard(), DeviceQuota.defaults());
        assertEquals(40, integer(sourceContext.invoke("powerup.energy", "transfer",
                List.of(new ValueRuntime().string(OTHER_DEVICE.value()), new ValueRuntime().integer(40)))));
        DeviceExecutionContext destinationObserver = new DeviceExecutionContext(scheduler, destinationTask, PROGRAM,
                OTHER_DEVICE, CapabilityProfile.of(Capability.values()), registry, DeviceBindingRegistry.standard(),
                DeviceQuota.defaults());
        assertEquals(460, integer(((ListValue) sourceContext.invoke("powerup.energy", "state", List.of()).valueOrThrow()).get(0)));
        assertEquals(140, integer(((ListValue) destinationObserver.invoke("powerup.energy", "state", List.of()).valueOrThrow()).get(0)));
        DeviceOperationResult denied = destinationContext.invoke("powerup.energy", "transfer",
                List.of(new ValueRuntime().string(DEVICE.value()), new ValueRuntime().integer(1)));
        assertStatus(DeviceOperationResult.Status.PERMISSION_DENIED, denied);
        assertEquals(460, integer(((ListValue) sourceContext.invoke("powerup.energy", "state", List.of()).valueOrThrow()).get(0)));
    }

    @Test
    void crossDeviceOperationsRejectIncompatibleTargets() {
        DeviceRegistry registry = new DeviceRegistry();
        TestDeviceAdapter source = new TestDeviceAdapter(TestDeviceAdapter.defaultMetadata(DEVICE), registry, null);
        TestDeviceAdapter destination = new TestDeviceAdapter(
                TestDeviceAdapter.defaultMetadata(OTHER_DEVICE).withApiVersion(new ApiVersion(2, 0)), registry, null);
        registry.register(source);
        registry.register(destination);
        Scheduler scheduler = new Scheduler();
        PbcModule module = compile("def f():\n    return 1\n");
        long task = scheduler.register(module, VmExecutionProfile.defaults(), "f", List.of()).taskId();
        DeviceExecutionContext context = new DeviceExecutionContext(scheduler, task, PROGRAM, DEVICE,
                CapabilityProfile.of(Capability.values()), registry, DeviceBindingRegistry.standard(), DeviceQuota.defaults());
        DeviceOperationResult energy = context.invoke("powerup.energy", "transfer",
                List.of(new ValueRuntime().string(OTHER_DEVICE.value()), new ValueRuntime().integer(1)));
        assertStatus(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, energy);
        assertEquals("DEVICE_API_VERSION_MISMATCH", energy.error().orElseThrow().code());
        DeviceOperationResult network = context.invoke("powerup.network", "send",
                List.of(new ValueRuntime().string(OTHER_DEVICE.value()), new ValueRuntime().string("payload")));
        assertStatus(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, network);
        assertEquals("DEVICE_API_VERSION_MISMATCH", network.error().orElseThrow().code());
        assertEquals(500, integer(((ListValue) context.invoke("powerup.energy", "state", List.of()).valueOrThrow()).get(0)));
    }

    @Test
    void networkDeliveryIsDeterministicAndSandboxed() {
        DeviceRegistry registry = new DeviceRegistry();
        NetworkBus bus = new NetworkBus();
        TestDeviceAdapter first = new TestDeviceAdapter(TestDeviceAdapter.defaultMetadata(DEVICE), registry,
                new FileStorageBackend(temporaryDirectory), bus, dev.powerup.runtime.storage.PersistentDataProfile.defaults());
        TestDeviceAdapter second = new TestDeviceAdapter(TestDeviceAdapter.defaultMetadata(OTHER_DEVICE), registry,
                new FileStorageBackend(temporaryDirectory), bus, dev.powerup.runtime.storage.PersistentDataProfile.defaults());
        registry.register(first);
        registry.register(second);
        Scheduler scheduler = new Scheduler();
        PbcModule module = compile("def f():\n    return 1\n");
        long firstTask = scheduler.register(module, VmExecutionProfile.defaults(), "f", List.of()).taskId();
        long secondTask = scheduler.register(module, VmExecutionProfile.defaults(), "f", List.of()).taskId();
        DeviceExecutionContext firstContext = new DeviceExecutionContext(scheduler, firstTask, PROGRAM, DEVICE,
                CapabilityProfile.of(Capability.values()), registry, DeviceBindingRegistry.standard(), DeviceQuota.defaults());
        DeviceExecutionContext secondContext = new DeviceExecutionContext(scheduler, secondTask, ProgramId.of("program-b"),
                OTHER_DEVICE, CapabilityProfile.of(Capability.values()), registry, DeviceBindingRegistry.standard(),
                DeviceQuota.defaults());
        DeviceOperationResult sent = firstContext.invoke("powerup.network", "send",
                List.of(new ValueRuntime().string(OTHER_DEVICE.value()), new ValueRuntime().string("hello")));
        assertTrue(sent.isSuccess(), sent.error().toString());
        assertEquals(1, integer(sent));
        DictValue received = (DictValue) secondContext.invoke("powerup.network", "receive", List.of()).valueOrThrow();
        assertEquals("device-1", string(received.get(new ValueRuntime().string("source"))));
        assertEquals("hello", string(received.get(new ValueRuntime().string("payload"))));
        assertInstanceOf(NoneValue.class, secondContext.invoke("powerup.network", "receive", List.of()).valueOrThrow());
        assertStatus(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, firstContext.invoke("powerup.network", "send",
                List.of(new ValueRuntime().string("missing"), new ValueRuntime().string("x"))));
    }

    @Test
    void storageIsOwnershipIsolatedAndRejectsTraversal() {
        Fixture fixture = fixture(CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        assertTrue(bool(fixture.context.invoke("powerup.storage", "write",
                List.of(new ValueRuntime().string("state"), new ValueRuntime().integer(42)))));
        assertEquals(42, integer(fixture.context.invoke("powerup.storage", "read",
                List.of(new ValueRuntime().string("state")))));
        TaskSnapshot otherTask = fixture.scheduler.register(fixture.module, VmExecutionProfile.defaults(), "f", List.of());
        DeviceExecutionContext other = new DeviceExecutionContext(fixture.scheduler, otherTask.taskId(), ProgramId.of("program-b"),
                DEVICE, CapabilityProfile.of(Capability.values()), fixture.registry, fixture.bindings, DeviceQuota.defaults());
        assertTrue(bool(other.invoke("powerup.storage", "write",
                List.of(new ValueRuntime().string("state"), new ValueRuntime().integer(7)))));
        assertEquals(7, integer(other.invoke("powerup.storage", "read", List.of(new ValueRuntime().string("state")))));
        assertEquals(42, integer(fixture.context.invoke("powerup.storage", "read",
                List.of(new ValueRuntime().string("state")))));
        assertStatus(DeviceOperationResult.Status.INVALID_ARGUMENT, fixture.context.invoke("powerup.storage", "write",
                List.of(new ValueRuntime().string("../escape"), new ValueRuntime().integer(1))));
        assertStatus(DeviceOperationResult.Status.INVALID_ARGUMENT, fixture.context.invoke("powerup.storage", "read",
                List.of(new ValueRuntime().string("/tmp/passwd"))));
    }

    @Test
    void quotasAndAdapterFailuresAreStructured() {
        Fixture limited = fixture(CapabilityProfile.of(Capability.SYSTEM), new DeviceQuota(1, 100, 100_000, 10, 1_000));
        assertTrue(limited.context.invoke("powerup.system", "info", List.of()).isSuccess());
        DeviceOperationResult exhausted = limited.context.invoke("powerup.system", "capabilities", List.of());
        assertStatus(DeviceOperationResult.Status.RESOURCE_EXHAUSTED, exhausted);
        assertFalse(exhausted.error().orElseThrow().catchable());
        assertEquals(1, limited.context.usage().operationCount());

        DeviceRegistry registry = new DeviceRegistry();
        DeviceId badId = DeviceId.of("bad-device");
        DeviceMetadata metadata = TestDeviceAdapter.defaultMetadata(badId);
        DeviceAdapter bad = new SystemDeviceAdapter() {
            @Override
            public DeviceMetadata metadata() {
                return metadata;
            }

            @Override
            public DeviceOperationResult systemInfo(DeviceCall call) {
                throw new RuntimeException("host-secret");
            }
        };
        registry.register(bad);
        Scheduler scheduler = new Scheduler();
        PbcModule module = compile("def f():\n    return 1\n");
        long task = scheduler.register(module, VmExecutionProfile.defaults(), "f", List.of()).taskId();
        DeviceExecutionContext context = new DeviceExecutionContext(scheduler, task, PROGRAM, badId,
                CapabilityProfile.of(Capability.SYSTEM), registry, DeviceBindingRegistry.standard(), DeviceQuota.defaults());
        DeviceOperationResult failure = context.invoke("powerup.system", "info", List.of());
        assertStatus(DeviceOperationResult.Status.ADAPTER_FAILURE, failure);
        assertFalse(failure.error().orElseThrow().catchable());
        assertFalse(failure.error().orElseThrow().message().contains("host-secret"));
    }

    @Test
    void apiVersionAndMissingDomainFailuresAreExplicit() {
        DeviceRegistry registry = new DeviceRegistry();
        DeviceMetadata versioned = TestDeviceAdapter.defaultMetadata(DEVICE).withApiVersion(new ApiVersion(2, 0));
        registry.register(new TestDeviceAdapter(versioned));
        Scheduler scheduler = new Scheduler();
        PbcModule module = compile("def f():\n    return 1\n");
        long task = scheduler.register(module, VmExecutionProfile.defaults(), "f", List.of()).taskId();
        DeviceExecutionContext context = new DeviceExecutionContext(scheduler, task, PROGRAM, DEVICE,
                CapabilityProfile.of(Capability.values()), registry, DeviceBindingRegistry.standard(), DeviceQuota.defaults());
        DeviceOperationResult mismatch = context.invoke("powerup.system", "info", List.of());
        assertStatus(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, mismatch);
        assertEquals("DEVICE_API_VERSION_MISMATCH", mismatch.error().orElseThrow().code());

        DeviceRegistry systemOnlyRegistry = new DeviceRegistry();
        DeviceMetadata systemMetadata = TestDeviceAdapter.defaultMetadata(DEVICE);
        systemOnlyRegistry.register(new SystemDeviceAdapter() {
            @Override
            public DeviceMetadata metadata() {
                return systemMetadata;
            }
        });
        long secondTask = scheduler.register(module, VmExecutionProfile.defaults(), "f", List.of()).taskId();
        DeviceExecutionContext systemOnly = new DeviceExecutionContext(scheduler, secondTask, PROGRAM, DEVICE,
                CapabilityProfile.of(Capability.values()), systemOnlyRegistry, DeviceBindingRegistry.standard(),
                DeviceQuota.defaults());
        assertStatus(DeviceOperationResult.Status.UNSUPPORTED,
                systemOnly.invoke("powerup.energy", "state", List.of()));
    }

    @Test
    void bindingContractsCannotBeRelabeled() {
        DeviceOperationDefinition canonical = DeviceApis.operations().stream()
                .filter(definition -> definition.key().equals("powerup.system.info"))
                .findFirst().orElseThrow();
        DeviceOperationDefinition relabeled = new DeviceOperationDefinition(canonical.module(), canonical.function(),
                Capability.ENERGY, canonical.apiVersion(), canonical.parameters(), canonical.returnType(), canonical.cost(),
                canonical.blocking(), canonical.checkpointable());
        assertThrows(IllegalArgumentException.class, () -> new DeviceBindingRegistry().register(relabeled));
    }

    @Test
    void hostReferencesCannotCrossTheBindingBoundary() {
        Fixture fixture = fixture(CapabilityProfile.of(Capability.values()), DeviceQuota.defaults());
        ValueRuntime values = new ValueRuntime();
        ListValue list = values.list(new HostReference());
        assertFalse(DeviceValues.isSafeGuestValue(list));
        DeviceOperationResult result = fixture.context.invoke("powerup.storage", "write",
                List.of(values.string("unsafe"), list));
        assertStatus(DeviceOperationResult.Status.INVALID_ARGUMENT, result);
    }

    @Test
    void networkPayloadAndInboxQuotasAreEnforced() {
        DeviceResourceProfile small = new DeviceResourceProfile(4, 1, 100);
        DeviceRegistry registry = new DeviceRegistry();
        NetworkBus bus = new NetworkBus();
        TestDeviceAdapter first = new TestDeviceAdapter(TestDeviceAdapter.defaultMetadata(DEVICE).withResourceProfile(small),
                registry, null, bus, dev.powerup.runtime.storage.PersistentDataProfile.defaults());
        TestDeviceAdapter second = new TestDeviceAdapter(TestDeviceAdapter.defaultMetadata(OTHER_DEVICE).withResourceProfile(small),
                registry, null, bus, dev.powerup.runtime.storage.PersistentDataProfile.defaults());
        registry.register(first);
        registry.register(second);
        Scheduler scheduler = new Scheduler();
        PbcModule module = compile("def f():\n    return 1\n");
        long firstTask = scheduler.register(module, VmExecutionProfile.defaults(), "f", List.of()).taskId();
        long secondTask = scheduler.register(module, VmExecutionProfile.defaults(), "f", List.of()).taskId();
        DeviceExecutionContext firstContext = new DeviceExecutionContext(scheduler, firstTask, PROGRAM, DEVICE,
                CapabilityProfile.of(Capability.values()), registry, DeviceBindingRegistry.standard(), DeviceQuota.defaults());
        DeviceExecutionContext secondContext = new DeviceExecutionContext(scheduler, secondTask, ProgramId.of("program-b"),
                OTHER_DEVICE, CapabilityProfile.of(Capability.values()), registry, DeviceBindingRegistry.standard(),
                DeviceQuota.defaults());
        assertTrue(firstContext.invoke("powerup.network", "send",
                List.of(new ValueRuntime().string(OTHER_DEVICE.value()), new ValueRuntime().string("1234"))).isSuccess());
        assertStatus(DeviceOperationResult.Status.RESOURCE_EXHAUSTED, firstContext.invoke("powerup.network", "send",
                List.of(new ValueRuntime().string(OTHER_DEVICE.value()), new ValueRuntime().string("x"))));
        assertStatus(DeviceOperationResult.Status.RESOURCE_EXHAUSTED, firstContext.invoke("powerup.network", "send",
                List.of(new ValueRuntime().string(OTHER_DEVICE.value()), new ValueRuntime().string("12345"))));
        assertEquals(1, bus.inboxSize(OTHER_DEVICE));
        assertTrue(secondContext.invoke("powerup.network", "receive", List.of()).isSuccess());
    }

    @Test
    void resultPayloadCountsTowardCumulativeQuota() {
        Fixture probe = fixture(CapabilityProfile.of(Capability.SYSTEM), DeviceQuota.defaults());
        long resultBytes = DeviceValues.payloadSize(
                probe.context.invoke("powerup.system", "program", List.of()).valueOrThrow(), Long.MAX_VALUE);
        assertTrue(resultBytes >= 0);
        Fixture limited = fixture(CapabilityProfile.of(Capability.SYSTEM),
                new DeviceQuota(10, 1_000, resultBytes, 10, 1_000));
        assertTrue(limited.context.invoke("powerup.system", "program", List.of()).isSuccess());
        assertEquals(resultBytes, limited.context.usage().payloadBytes());
        assertStatus(DeviceOperationResult.Status.RESOURCE_EXHAUSTED,
                limited.context.invoke("powerup.system", "program", List.of()));
    }

    private Fixture fixture(CapabilityProfile capabilities, DeviceQuota quota) {
        Scheduler scheduler = new Scheduler();
        PbcModule module = compile("def f():\n    return 1\n");
        TaskSnapshot task = scheduler.register(module, VmExecutionProfile.defaults(), "f", List.of());
        DeviceRegistry registry = new DeviceRegistry();
        TestDeviceAdapter adapter = new TestDeviceAdapter(TestDeviceAdapter.defaultMetadata(DEVICE), registry,
                new FileStorageBackend(temporaryDirectory));
        registry.register(adapter);
        DeviceBindingRegistry bindings = DeviceBindingRegistry.standard();
        DeviceExecutionContext context = new DeviceExecutionContext(scheduler, task.taskId(), PROGRAM, DEVICE, capabilities,
                registry, bindings, quota);
        return new Fixture(scheduler, module, registry, adapter, bindings, context);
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

    private static long integer(DeviceOperationResult result) {
        assertTrue(result.isSuccess(), result.error().toString());
        return assertInstanceOf(IntValue.class, result.valueOrThrow()).value();
    }

    private static long integer(Value value) {
        return assertInstanceOf(IntValue.class, value).value();
    }

    private static String string(DeviceOperationResult result) {
        assertTrue(result.isSuccess(), result.error().toString());
        return assertInstanceOf(StringValue.class, result.valueOrThrow()).value();
    }

    private static String string(Value value) {
        return assertInstanceOf(StringValue.class, value).value();
    }

    private static boolean bool(DeviceOperationResult result) {
        assertTrue(result.isSuccess(), result.error().toString());
        return assertInstanceOf(BooleanValue.class, result.valueOrThrow()).value();
    }

    private static boolean bool(Value value) {
        return assertInstanceOf(BooleanValue.class, value).value();
    }

    private static void assertStatus(DeviceOperationResult.Status expected, DeviceOperationResult result) {
        assertEquals(expected, result.status(), result.error().toString());
    }

    private static final class HostReference implements dev.powerup.runtime.ReferenceValue {
        @Override
        public dev.powerup.runtime.ValueKind kind() {
            return dev.powerup.runtime.ValueKind.REFERENCE;
        }

        @Override
        public dev.powerup.runtime.ObjectIdentity identity() {
            return new dev.powerup.runtime.ObjectIdentity(dev.powerup.runtime.ValueKind.REFERENCE, 1, null);
        }

        @Override
        public long resourceBytes() {
            return 16;
        }
    }

    private record Fixture(Scheduler scheduler, PbcModule module, DeviceRegistry registry, TestDeviceAdapter adapter,
                           DeviceBindingRegistry bindings, DeviceExecutionContext context) {
    }
}
