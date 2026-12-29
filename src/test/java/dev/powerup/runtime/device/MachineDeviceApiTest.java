package dev.powerup.runtime.device;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast;
import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.machine.EnergyStoreMachineEnergy;
import dev.powerup.runtime.machine.MachineKind;
import dev.powerup.runtime.machine.ProgrammableMachine;
import dev.powerup.runtime.machine.ProgrammableMachineDeviceAdapter;
import dev.powerup.runtime.energy.EnergyStore;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MachineDeviceApiTest {
    private static final DeviceId COMPUTER = DeviceId.of("computer-machine-api");
    private static final DeviceId MACHINE = DeviceId.of("machine-api");
    private static final ProgramId PROGRAM = ProgramId.of("machine-program");

    @Test
    void targetedOperationsUseTheAttachedMachineAdapter() {
        Fixture fixture = fixture(true, Set.of(Capability.MACHINE));
        fixture.machine.insertInput("minecraft:stone", 1);
        assertEquals("machine-api", string(fixture.context.invoke("powerup.machine", "identity",
                List.of(values.string(MACHINE.value()))).valueOrThrow() instanceof DictValue dictionary
                ? dictionary.get(values.string("id")) : null));
        assertTrue(fixture.context.invoke("powerup.machine", "inputs",
                List.of(values.string(MACHINE.value()))).isSuccess());
        assertTrue(fixture.context.invoke("powerup.machine", "outputs",
                List.of(values.string(MACHINE.value()))).isSuccess());
        assertTrue(fixture.context.invoke("powerup.machine", "energy",
                List.of(values.string(MACHINE.value()))).isSuccess());
        assertTrue(bool(fixture.context.invoke("powerup.machine", "configureFor",
                List.of(values.string(MACHINE.value()), values.string("speed"), values.string("4")))));
        assertEquals("running", string(fixture.context.invoke("powerup.machine", "startFor",
                List.of(values.string(MACHINE.value())))));
        assertEquals("running", string(fixture.context.invoke("powerup.machine", "stateFor",
                List.of(values.string(MACHINE.value())))));
        assertEquals(0, integer(fixture.context.invoke("powerup.machine", "progressFor",
                List.of(values.string(MACHINE.value())))));
        assertEquals("stopped", string(fixture.context.invoke("powerup.machine", "stopFor",
                List.of(values.string(MACHINE.value())))));
        assertEquals(1, fixture.machine.input().get("minecraft:stone"));
    }

    @Test
    void targetedOperationsEnforceSourceGrantAssignmentAndTargetIdentity() {
        Fixture denied = fixture(true, Set.of());
        assertStatus(DeviceOperationResult.Status.PERMISSION_DENIED, denied.context.invoke("powerup.machine", "identity",
                List.of(values.string(MACHINE.value()))));

        Fixture unassigned = fixture(false, Set.of(Capability.MACHINE));
        DeviceOperationResult notAssigned = unassigned.context.invoke("powerup.machine", "identity",
                List.of(values.string(MACHINE.value())));
        assertStatus(DeviceOperationResult.Status.PERMISSION_DENIED, notAssigned);
        assertEquals("DEVICE_NOT_ASSIGNED", notAssigned.error().orElseThrow().code());

        Fixture fixture = fixture(true, Set.of(Capability.MACHINE));
        assertStatus(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, fixture.context.invoke("powerup.machine", "identity",
                List.of(values.string("missing-machine"))));
        assertStatus(DeviceOperationResult.Status.INVALID_ARGUMENT, fixture.context.invoke("powerup.machine", "identity",
                List.of(values.integer(1))));
        assertStatus(DeviceOperationResult.Status.INVALID_ARGUMENT, fixture.context.invoke("powerup.machine", "identity",
                List.of()));
        assertStatus(DeviceOperationResult.Status.PERMISSION_DENIED, fixture.context.invoke(DeviceId.of("other-computer"),
                "powerup.machine", "identity", List.of(values.string(MACHINE.value()))));
    }

    @Test
    void targetCapabilityIsCheckedIndependentlyOfSourceCapability() {
        DeviceRegistry registry = new DeviceRegistry();
        DeviceMetadata computerMetadata = new DeviceMetadata(COMPUTER, "test.computer", "Computer",
                Set.of(Capability.MACHINE), DeviceState.AVAILABLE, DeviceResourceProfile.defaults(), ApiVersion.V1_0);
        registry.register(new TestDeviceAdapter(computerMetadata));
        DeviceMetadata targetMetadata = new DeviceMetadata(MACHINE, "test.machine", "Machine", Set.of(),
                DeviceState.AVAILABLE, DeviceResourceProfile.defaults(), ApiVersion.V1_0);
        registry.register(new TestDeviceAdapter(targetMetadata));
        registry.assign(COMPUTER, MACHINE);
        Scheduler scheduler = new Scheduler();
        long task = scheduler.register(compile("def f():\n    return 1\n"), VmExecutionProfile.defaults(), "f", List.of())
                .taskId();
        DeviceExecutionContext context = new DeviceExecutionContext(scheduler, task, PROGRAM, COMPUTER,
                CapabilityProfile.of(Capability.MACHINE), registry, DeviceBindingRegistry.standard(), DeviceQuota.defaults());
        DeviceOperationResult result = context.invoke("powerup.machine", "identity",
                List.of(values.string(MACHINE.value())));
        assertStatus(DeviceOperationResult.Status.PERMISSION_DENIED, result);
    }

    @Test
    void realVmProgramUsesTheSameTargetedMachineApi() {
        Fixture fixture = fixture(true, Set.of(Capability.MACHINE));
        fixture.machine.insertInput("minecraft:stone", 1);
        String source = """
                def main():
                    powerup.machine.configureFor("machine-api", "recipe", "stone_to_cobblestone")
                    powerup.machine.startFor("machine-api")
                    return powerup.machine.stateFor("machine-api")
                """;
        TaskSnapshot result = runVm(fixture, source);
        assertEquals(TaskStatus.COMPLETED, result.status(), result.diagnostics().toString());
        assertEquals("running", ((StringValue) result.result().orElseThrow().valueOrThrow()).value());
        assertEquals(MachineState.RUNNING, fixture.machine.state());
        for (int index = 0; index < 4; index++) {
            fixture.machine.tick();
        }
        assertEquals(1, fixture.machine.output().get("minecraft:cobblestone"));
    }

    @Test
    void realVmProgramReceivesPermissionFailureWithoutMachineGrant() {
        Fixture fixture = fixture(true, Set.of());
        TaskSnapshot result = runVm(fixture, """
                def main():
                    return powerup.machine.identity("machine-api")
                """);
        assertEquals(TaskStatus.FAILED, result.status());
        assertFalse(result.diagnostics().isEmpty());
        assertTrue(result.diagnostics().get(0).code().contains("PERMISSION")
                || result.diagnostics().get(0).code().contains("DEVICE"));
    }

    @Test
    void legacyAdapterCannotBeUsedAsATargetedMachineEndpoint() {
        DeviceRegistry registry = new DeviceRegistry();
        DeviceMetadata sourceMetadata = new DeviceMetadata(COMPUTER, "test.computer", "Computer",
                Set.of(Capability.MACHINE), DeviceState.AVAILABLE, DeviceResourceProfile.defaults(), ApiVersion.V1_0);
        registry.register(new TestDeviceAdapter(sourceMetadata));
        DeviceMetadata targetMetadata = new DeviceMetadata(MACHINE, "test.legacy", "Legacy machine",
                Set.of(Capability.MACHINE), DeviceState.AVAILABLE, DeviceResourceProfile.defaults(), ApiVersion.V1_0);
        registry.register(new NonTargetedMachineAdapter(targetMetadata));
        registry.assign(COMPUTER, MACHINE);
        Scheduler scheduler = new Scheduler();
        long task = scheduler.register(compile("def f():\n    return 1\n"), VmExecutionProfile.defaults(), "f", List.of())
                .taskId();
        DeviceExecutionContext context = new DeviceExecutionContext(scheduler, task, PROGRAM, COMPUTER,
                CapabilityProfile.of(Capability.MACHINE), registry, DeviceBindingRegistry.standard(), DeviceQuota.defaults());
        assertStatus(DeviceOperationResult.Status.UNSUPPORTED, context.invoke("powerup.machine", "identity",
                List.of(values.string(MACHINE.value()))));
    }

    @Test
    void unavailableCallingDeviceCannotUseTargetedMachineOperations() {
        Fixture fixture = fixture(true, Set.of(Capability.MACHINE));
        assertTrue(fixture.registry().setState(COMPUTER, DeviceState.UNAVAILABLE));
        assertStatus(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, fixture.context.invoke("powerup.machine", "identity",
                List.of(values.string(MACHINE.value()))));
    }

    @Test
    void computerAttachmentsAreIsolatedPerRuntime() {
        dev.powerup.runtime.computer.ComputerHardwareProfile hardware =
                new dev.powerup.runtime.computer.ComputerHardwareProfile(100_000, 1_048_576, 1_048_576, 4, 100,
                        10_000, 10_000, 1_000, Set.of(Capability.MACHINE));
        DeviceId otherComputer = DeviceId.of("computer-machine-api-other");
        DeviceId otherMachine = DeviceId.of("machine-api-other");
        dev.powerup.runtime.computer.ComputerRuntime first = new dev.powerup.runtime.computer.ComputerRuntime(COMPUTER,
                hardware, new TestDeviceAdapter(new DeviceMetadata(COMPUTER, "test.computer", "Computer",
                        hardware.supportedCapabilities(), DeviceState.AVAILABLE, DeviceResourceProfile.defaults(),
                        ApiVersion.V1_0)));
        dev.powerup.runtime.computer.ComputerRuntime second = new dev.powerup.runtime.computer.ComputerRuntime(otherComputer,
                hardware, new TestDeviceAdapter(new DeviceMetadata(otherComputer, "test.computer", "Computer",
                        hardware.supportedCapabilities(), DeviceState.AVAILABLE, DeviceResourceProfile.defaults(),
                        ApiVersion.V1_0)));
        ProgrammableMachine firstMachine = ProgrammableMachine.create(MACHINE, MachineKind.PROCESSOR,
                new EnergyStoreMachineEnergy(new EnergyStore(10_000, 1_000, 1_000, 100)));
        ProgrammableMachine secondMachine = ProgrammableMachine.create(otherMachine, MachineKind.PROCESSOR,
                new EnergyStoreMachineEnergy(new EnergyStore(10_000, 1_000, 1_000, 100)));
        assertTrue(first.registerAttachedDevice(new ProgrammableMachineDeviceAdapter(firstMachine)));
        assertTrue(second.registerAttachedDevice(new ProgrammableMachineDeviceAdapter(secondMachine)));
        first.unregisterAttachedDevice(MACHINE);
        assertFalse(first.deviceRegistry().metadata(MACHINE).isPresent());
        assertTrue(second.deviceRegistry().metadata(otherMachine).isPresent());
        assertEquals(MachineState.IDLE, secondMachine.state());
    }

    @Test
    void duplicateAttachmentDoesNotDetachExistingDevice() {
        DeviceMetadata computerMetadata = new DeviceMetadata(COMPUTER, "test.computer", "Computer",
                Set.of(Capability.MACHINE), DeviceState.AVAILABLE, DeviceResourceProfile.defaults(), ApiVersion.V1_0);
        dev.powerup.runtime.computer.ComputerHardwareProfile hardware =
                new dev.powerup.runtime.computer.ComputerHardwareProfile(100_000, 1_048_576, 1_048_576, 4, 100,
                        10_000, 10_000, 1_000, Set.of(Capability.MACHINE));
        dev.powerup.runtime.computer.ComputerRuntime runtime = new dev.powerup.runtime.computer.ComputerRuntime(COMPUTER,
                hardware, new TestDeviceAdapter(computerMetadata));
        ProgrammableMachine machine = ProgrammableMachine.create(MACHINE, MachineKind.PROCESSOR,
                new EnergyStoreMachineEnergy(new EnergyStore(10_000, 1_000, 1_000, 100)));
        ProgrammableMachineDeviceAdapter adapter = new ProgrammableMachineDeviceAdapter(machine);
        assertTrue(runtime.registerAttachedDevice(adapter));
        ProgrammableMachineDeviceAdapter duplicate = new ProgrammableMachineDeviceAdapter(machine);
        assertFalse(runtime.registerAttachedDevice(duplicate));
        assertTrue(runtime.deviceRegistry().metadata(MACHINE).isPresent());
        runtime.unregisterAttachedDevice(DeviceId.of("not-assigned"));
        assertTrue(runtime.deviceRegistry().metadata(MACHINE).isPresent());
        runtime.unregisterAttachedDevice(MACHINE);
        assertFalse(runtime.deviceRegistry().metadata(MACHINE).isPresent());
    }

    private static Fixture fixture(boolean assigned, Set<Capability> capabilities) {
        DeviceRegistry registry = new DeviceRegistry();
        DeviceMetadata computerMetadata = new DeviceMetadata(COMPUTER, "test.computer", "Computer", capabilities,
                DeviceState.AVAILABLE, DeviceResourceProfile.defaults(), ApiVersion.V1_0);
        registry.register(new TestDeviceAdapter(computerMetadata));
        ProgrammableMachine machine = ProgrammableMachine.create(MACHINE, MachineKind.PROCESSOR,
                new EnergyStoreMachineEnergy(new EnergyStore(10_000, 1_000, 1_000, 100)));
        registry.register(new ProgrammableMachineDeviceAdapter(machine));
        if (assigned) {
            registry.assign(COMPUTER, MACHINE);
        }
        Scheduler scheduler = new Scheduler();
        long task = scheduler.register(compile("def f():\n    return 1\n"), VmExecutionProfile.defaults(), "f", List.of())
                .taskId();
        DeviceExecutionContext context = new DeviceExecutionContext(scheduler, task, PROGRAM, COMPUTER,
                CapabilityProfile.of(capabilities.toArray(Capability[]::new)), registry, DeviceBindingRegistry.standard(),
                DeviceQuota.defaults());
        return new Fixture(scheduler, registry, machine, context);
    }

    private static TaskSnapshot runVm(Fixture fixture, String source) {
        Scheduler scheduler = fixture.scheduler();
        PbcModule module = compile(source);
        TaskSnapshot task = scheduler.register(module, VmExecutionProfile.defaults(), "main", List.of(), taskId -> {
            DeviceExecutionContext context = new DeviceExecutionContext(scheduler, taskId, PROGRAM, COMPUTER,
                    CapabilityProfile.of(fixture.context().capabilityProfile().grantedCapabilities().toArray(Capability[]::new)),
                    fixture.registry(), DeviceBindingRegistry.standard(), DeviceQuota.defaults());
            return new DeviceVmBridge(context);
        });
        for (int index = 0; index < 100 && scheduler.task(task.taskId()).status() == TaskStatus.READY; index++) {
            scheduler.advanceCycle();
        }
        return scheduler.task(task.taskId());
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        Ast.Program program = parsed.program();
        CompilationResult compiled = Compiler.compile(program);
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        return module;
    }

    private static final ValueRuntime values = new ValueRuntime();

    private static long integer(DeviceOperationResult result) {
        assertTrue(result.isSuccess(), result.error().toString());
        return ((IntValue) result.valueOrThrow()).value();
    }

    private static String string(DeviceOperationResult result) {
        assertTrue(result.isSuccess(), result.error().toString());
        return string(result.valueOrThrow());
    }

    private static String string(Object value) {
        assertTrue(value instanceof StringValue);
        return ((StringValue) value).value();
    }

    private static boolean bool(DeviceOperationResult result) {
        assertTrue(result.isSuccess(), result.error().toString());
        return ((dev.powerup.runtime.BooleanValue) result.valueOrThrow()).value();
    }

    private static void assertStatus(DeviceOperationResult.Status expected, DeviceOperationResult result) {
        assertEquals(expected, result.status(), result.error().toString());
    }

    private static final class NonTargetedMachineAdapter implements MachineDeviceAdapter {
        private final DeviceMetadata metadata;

        private NonTargetedMachineAdapter(DeviceMetadata metadata) {
            this.metadata = metadata;
        }

        @Override
        public DeviceMetadata metadata() {
            return metadata;
        }

        @Override
        public boolean supportsTargetedMachineOperations() {
            return false;
        }
    }

    private record Fixture(Scheduler scheduler, DeviceRegistry registry, ProgrammableMachine machine,
                           DeviceExecutionContext context) {
    }
}
