package dev.powerup.blueprint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceMetadata;
import dev.powerup.runtime.device.DeviceResourceProfile;
import dev.powerup.runtime.device.DeviceState;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.device.TestDeviceAdapter;
import dev.powerup.runtime.robot.RobotHardware;
import dev.powerup.runtime.robot.RobotHardwareDeviceAdapter;
import dev.powerup.runtime.robot.RobotMovementController;
import dev.powerup.runtime.robot.RobotMovementDirection;
import dev.powerup.runtime.robot.RobotMovementPose;
import dev.powerup.runtime.robot.RobotMovementSink;
import dev.powerup.runtime.robot.RobotMovementWorld;
import dev.powerup.runtime.robot.RobotProgramAssignment;
import dev.powerup.runtime.robot.RobotProgramController;
import dev.powerup.runtime.robot.RobotExecutionState;
import dev.powerup.runtime.robot.RobotModuleRegistry;
import dev.powerup.runtime.computer.ComputerHardwareProfile;
import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.computer.ComputerRuntime;
import dev.powerup.runtime.computer.ComputerRuntimeState;
import dev.powerup.runtime.computer.RuntimeHardwareProfile;
import dev.powerup.runtime.device.DeviceQuota;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.scheduler.SchedulerProfile;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BlueprintRobotTest {
    private static final DeviceId COMPUTER = DeviceId.of("blueprint-robot-computer");
    private static final DeviceId ROBOT = DeviceId.of("blueprint-robot");

    @Test
    void robotNodesLowerThroughExistingBlueprintPipeline() {
        BlueprintCompilationResult result = BlueprintCompiler.compile(robotFlowGraph(), BlueprintCompilerFixtures.registry());
        assertTrue(result.isSuccess(), () -> result.diagnostics().toString());
        assertTrue(result.programOrThrow().toString().contains("startFor"));
        assertTrue(result.programOrThrow().toString().contains("moveFor"));
        PbcModule module = compile(result.programOrThrow());
        assertTrue(PbcVerifier.verify(module).isValid());
    }

    @Test
    void targetedRobotStartExecutesThroughComputerRuntime() {
        RobotHardware hardware = RobotHardware.create(ROBOT.value(), "basic_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor"), RobotModuleRegistry.withDefaults(), 2_000);
        RobotHardwareDeviceAdapter robotAdapter = new RobotHardwareDeviceAdapter(hardware);
        RobotMovementController movement = new RobotMovementController(hardware, new TestWorld(), new TestSink(),
                new RobotMovementPose(0, 0, 64, 0, RobotMovementDirection.NORTH));
        robotAdapter.setMovementController(movement);
        RobotProgramController program = new RobotProgramController(hardware, robotAdapter, null);
        program.assign(RobotProgramAssignment.create(ComputerProgramReference.main(ProgramId.of("robot-blueprint")),
                compile("def main():\n    return 1\n"), robotAdapter.metadata().supportedCapabilities()));

        ComputerHardwareProfile delegate = ComputerHardwareProfile.defaults();
        RuntimeHardwareProfile profile = new RuntimeHardwareProfile() {
            @Override
            public Set<Capability> supportedCapabilities() {
                return Set.of(Capability.ROBOT);
            }

            @Override
            public VmExecutionProfile toVmExecutionProfile() {
                return delegate.toVmExecutionProfile();
            }

            @Override
            public SchedulerProfile toSchedulerProfile() {
                return delegate.toSchedulerProfile();
            }

            @Override
            public DeviceQuota toDeviceQuota() {
                return delegate.toDeviceQuota();
            }
        };
        DeviceMetadata computerMetadata = new DeviceMetadata(COMPUTER, "test.computer", "Computer", Set.of(Capability.ROBOT),
                DeviceState.AVAILABLE, DeviceResourceProfile.defaults(), ApiVersion.V1_0);
        ComputerRuntime runtime = new ComputerRuntime(COMPUTER, profile, new TestDeviceAdapter(computerMetadata), null);
        assertTrue(runtime.activate());
        assertTrue(runtime.registerAttachedDevice(robotAdapter));
        PbcModule module = compile(BlueprintCompiler.compile(robotStartGraph(), BlueprintCompilerFixtures.registry())
                .programOrThrow());
        runtime.installProgram(ComputerProgramReference.forModule(ProgramId.of("blueprint-robot-program"), module), module);
        assertTrue(runtime.start(true).isSuccess(), runtime.diagnostic());
        for (int index = 0; index < 100 && runtime.state() == dev.powerup.runtime.computer.ComputerRuntimeState.RUNNING;
                index++) {
            assertTrue(runtime.tick(true).isSuccess(), runtime.diagnostic());
        }
        assertEquals(RobotExecutionState.RUNNING, program.state(), program.diagnostic());
        assertEquals(ComputerRuntimeState.STOPPED, runtime.state());
        program.stop();
        program.remove();
        runtime.remove();
    }

    private static BlueprintGraph robotFlowGraph() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        return BlueprintCompilerFixtures.graph(List.of(
                BlueprintCompilerFixtures.instance("entry", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.ENTRY)),
                BlueprintCompilerFixtures.constant("robot", BlueprintCompilerFixtures.STRING, ROBOT.value()),
                BlueprintCompilerFixtures.constant("zero", BlueprintCompilerFixtures.INTEGER, "0"),
                BlueprintCompilerFixtures.constant("one", BlueprintCompilerFixtures.INTEGER, "1"),
                BlueprintCompilerFixtures.instance("start", BlueprintCompilerFixtures.definition(registry,
                        "powerup:device/robot/start")),
                BlueprintCompilerFixtures.instance("move", BlueprintCompilerFixtures.definition(registry,
                        "powerup:device/robot/move")),
                BlueprintCompilerFixtures.instance("end", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.END))), List.of(
                BlueprintCompilerFixtures.connection("flow-1", "entry", "exec-out", "start", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-2", "start", "exec-out", "move", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-3", "move", "exec-out", "end", "exec-in"),
                BlueprintCompilerFixtures.connection("data-1", "robot", "value", "start", "robotId"),
                BlueprintCompilerFixtures.connection("data-2", "robot", "value", "move", "robotId"),
                BlueprintCompilerFixtures.connection("data-3", "zero", "value", "move", "dx"),
                BlueprintCompilerFixtures.connection("data-4", "zero", "value", "move", "dy"),
                BlueprintCompilerFixtures.connection("data-5", "one", "value", "move", "dz")));
    }

    private static BlueprintGraph robotStartGraph() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        return BlueprintCompilerFixtures.graph(List.of(
                BlueprintCompilerFixtures.instance("entry", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.ENTRY)),
                BlueprintCompilerFixtures.constant("robot", BlueprintCompilerFixtures.STRING, ROBOT.value()),
                BlueprintCompilerFixtures.instance("start", BlueprintCompilerFixtures.definition(registry,
                        "powerup:device/robot/start")),
                BlueprintCompilerFixtures.instance("end", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.END))), List.of(
                BlueprintCompilerFixtures.connection("flow-1", "entry", "exec-out", "start", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-2", "start", "exec-out", "end", "exec-in"),
                BlueprintCompilerFixtures.connection("data-1", "robot", "value", "start", "robotId")));
    }

    private static PbcModule compile(dev.powerup.language.ast.Ast.Program program) {
        CompilationResult compiled = Compiler.compile(program);
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        return compiled.moduleOrThrow();
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertTrue(!parsed.hasErrors(), parsed.diagnostics().toString());
        return compile(parsed.program());
    }

    private static final class TestWorld implements RobotMovementWorld {
        @Override
        public boolean isLoaded(long dimension, int x, int y, int z) {
            return true;
        }

        @Override
        public boolean isSolid(long dimension, int x, int y, int z) {
            return false;
        }
    }

    private static final class TestSink implements RobotMovementSink {
        @Override
        public boolean move(RobotMovementPose from, RobotMovementPose to) {
            return true;
        }
    }
}
