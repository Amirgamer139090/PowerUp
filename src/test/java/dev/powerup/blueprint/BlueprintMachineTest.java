package dev.powerup.blueprint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.ast.Ast;
import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceMetadata;
import dev.powerup.runtime.device.DeviceResourceProfile;
import dev.powerup.runtime.device.DeviceState;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.device.TestDeviceAdapter;
import dev.powerup.runtime.energy.EnergyStore;
import dev.powerup.runtime.machine.EnergyStoreMachineEnergy;
import dev.powerup.runtime.machine.MachineKind;
import dev.powerup.runtime.device.MachineState;
import dev.powerup.runtime.machine.ProgrammableMachine;
import dev.powerup.runtime.machine.ProgrammableMachineDeviceAdapter;
import dev.powerup.runtime.computer.ComputerHardwareProfile;
import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.computer.ComputerRuntime;
import dev.powerup.runtime.computer.ComputerRuntimeState;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BlueprintMachineTest {
    private static final DeviceId COMPUTER = DeviceId.of("blueprint-computer");
    private static final DeviceId MACHINE = DeviceId.of("blueprint-machine");

    @Test
    void machineFlowNodesLowerToExecutableDeviceCalls() {
        BlueprintCompilationResult result = BlueprintCompiler.compile(machineFlowGraph(), BlueprintCompilerFixtures.registry());
        assertTrue(result.isSuccess(), () -> result.diagnostics().toString());
        List<Ast.ExpressionStatement> calls = result.programOrThrow().statements().stream()
                .filter(Ast.ExpressionStatement.class::isInstance).map(Ast.ExpressionStatement.class::cast).toList();
        assertEquals(2, calls.size());
        assertTrue(calls.get(0).expression().toString().contains("configureFor"));
        assertTrue(calls.get(1).expression().toString().contains("startFor"));
        assertPbc(result.programOrThrow());
    }

    @Test
    void machineReadNodesUseExistingDataFlowLowering() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        BlueprintGraph graph = BlueprintCompilerFixtures.graph(List.of(
                BlueprintCompilerFixtures.instance("entry", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.ENTRY)),
                BlueprintCompilerFixtures.constant("machine", BlueprintCompilerFixtures.STRING, MACHINE.value()),
                BlueprintCompilerFixtures.constant("zero", BlueprintCompilerFixtures.INTEGER, "0"),
                BlueprintCompilerFixtures.instance("progress", BlueprintCompilerFixtures.definition(registry,
                        "powerup:device/machine/progress")),
                BlueprintCompilerFixtures.instance("compare", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.COMPARE), BlueprintCompilerFixtures.metadata("operator", ">")),
                BlueprintCompilerFixtures.instance("branch", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.BRANCH)),
                BlueprintCompilerFixtures.instance("end", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.END))), List.of(
                BlueprintCompilerFixtures.connection("flow-1", "entry", "exec-out", "branch", "exec-in"),
                BlueprintCompilerFixtures.connection("data-1", "machine", "value", "progress", "machineId"),
                BlueprintCompilerFixtures.connection("data-2", "progress", "result", "compare", "a"),
                BlueprintCompilerFixtures.connection("data-3", "zero", "value", "compare", "b"),
                BlueprintCompilerFixtures.connection("data-4", "compare", "result", "branch", "condition"),
                BlueprintCompilerFixtures.connection("flow-2", "branch", "exec-true", "end", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-3", "branch", "exec-false", "end", "exec-in")));
        BlueprintCompilationResult result = BlueprintCompiler.compile(graph, registry);
        assertTrue(result.isSuccess(), () -> result.diagnostics().toString());
        assertTrue(result.programOrThrow().toString().contains("progressFor"));
        assertPbc(result.programOrThrow());
    }

    @Test
    void blueprintMachineFlowExecutesThroughComputerRuntime() {
        BlueprintCompilationResult blueprint = BlueprintCompiler.compile(machineFlowGraph(), BlueprintCompilerFixtures.registry());
        assertTrue(blueprint.isSuccess(), () -> blueprint.diagnostics().toString());
        PbcModule module = assertPbc(blueprint.programOrThrow());
        ComputerHardwareProfile hardware = new ComputerHardwareProfile(100_000, 1_048_576, 1_048_576, 4, 100,
                10_000, 10_000, 1_000, Set.of(Capability.MACHINE));
        DeviceMetadata metadata = new DeviceMetadata(COMPUTER, "test.computer", "Computer", hardware.supportedCapabilities(),
                DeviceState.AVAILABLE, DeviceResourceProfile.defaults(), ApiVersion.V1_0);
        ComputerRuntime runtime = new ComputerRuntime(COMPUTER, hardware, new TestDeviceAdapter(metadata));
        ProgrammableMachine machine = ProgrammableMachine.create(MACHINE, MachineKind.PROCESSOR,
                new EnergyStoreMachineEnergy(new EnergyStore(10_000, 1_000, 1_000, 100)));
        machine.insertInput("minecraft:stone", 1);
        assertTrue(runtime.registerAttachedDevice(new ProgrammableMachineDeviceAdapter(machine)));
        assertTrue(runtime.activate());
        runtime.installProgram(ComputerProgramReference.forModule(ProgramId.of("blueprint-program"), module), module);
        assertTrue(runtime.start(true).isSuccess(), runtime.diagnostic());
        for (int index = 0; index < 100 && runtime.state() == ComputerRuntimeState.RUNNING; index++) {
            assertTrue(runtime.tick(true).isSuccess(), runtime.diagnostic());
        }
        assertEquals(ComputerRuntimeState.STOPPED, runtime.state(), runtime.diagnostic());
        assertEquals(MachineState.RUNNING, machine.state());
        assertEquals(0, machine.input().get("minecraft:stone"));
        for (int index = 0; index < 4; index++) {
            machine.tick();
        }
        assertEquals(1, machine.output().get("minecraft:cobblestone"));
    }

    private static BlueprintGraph machineFlowGraph() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        return BlueprintCompilerFixtures.graph(List.of(
                BlueprintCompilerFixtures.instance("entry", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.ENTRY)),
                BlueprintCompilerFixtures.constant("machine", BlueprintCompilerFixtures.STRING, MACHINE.value()),
                BlueprintCompilerFixtures.constant("key", BlueprintCompilerFixtures.STRING, "recipe"),
                BlueprintCompilerFixtures.constant("value", BlueprintCompilerFixtures.STRING, "stone_to_cobblestone"),
                BlueprintCompilerFixtures.instance("configure", BlueprintCompilerFixtures.definition(registry,
                        "powerup:device/machine/configure")),
                BlueprintCompilerFixtures.instance("start", BlueprintCompilerFixtures.definition(registry,
                        "powerup:device/machine/start")),
                BlueprintCompilerFixtures.instance("end", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.END))), List.of(
                BlueprintCompilerFixtures.connection("flow-1", "entry", "exec-out", "configure", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-2", "configure", "exec-out", "start", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-3", "start", "exec-out", "end", "exec-in"),
                BlueprintCompilerFixtures.connection("data-1", "machine", "value", "configure", "machineId"),
                BlueprintCompilerFixtures.connection("data-2", "key", "value", "configure", "key"),
                BlueprintCompilerFixtures.connection("data-3", "value", "value", "configure", "value"),
                BlueprintCompilerFixtures.connection("data-4", "machine", "value", "start", "machineId")));
    }

    private static PbcModule assertPbc(Ast.Program program) {
        CompilationResult compiled = Compiler.compile(program);
        assertTrue(compiled.isSuccess(), () -> compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), () -> PbcVerifier.verify(module).diagnostics().toString());
        return module;
    }
}
