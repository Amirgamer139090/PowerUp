package dev.powerup.runtime.robot;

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
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.computer.ComputerRuntimeState;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class RobotProgramControllerTest {
    @Test
    void assignmentCodecRoundTripsAndRejectsCorruption() {
        RobotHardware hardware = hardware("robot-assignment", 2_000);
        RobotHardwareDeviceAdapter adapter = new RobotHardwareDeviceAdapter(hardware);
        RobotProgramAssignment assignment = RobotProgramAssignment.create(
                ComputerProgramReference.main(ProgramId.of("robot-program")), module("def main():\n    return 42\n"),
                adapter.metadata().supportedCapabilities());
        byte[] encoded = RobotProgramAssignmentCodec.encode(assignment);
        RobotProgramAssignment restored = RobotProgramAssignmentCodec.decode(encoded,
                adapter.metadata().supportedCapabilities());
        assertEquals(assignment.programId(), restored.programId());
        assertEquals(assignment.fingerprint(), restored.fingerprint());
        assertTrue(Arrays.equals(assignment.encodedModule(), restored.encodedModule()));
        byte[] corrupted = encoded.clone();
        corrupted[10] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> RobotProgramAssignmentCodec.decode(corrupted,
                adapter.metadata().supportedCapabilities()));
    }

    @Test
    void programRunsThroughExistingVmAndPauseResumePreservesTask() {
        RobotHardware hardware = hardware("robot-runtime", 2_000);
        RobotHardwareDeviceAdapter adapter = new RobotHardwareDeviceAdapter(hardware);
        RobotProgramController controller = new RobotProgramController(hardware, adapter, null);
        RobotProgramAssignment assignment = RobotProgramAssignment.create(
                ComputerProgramReference.main(ProgramId.of("robot-loop")),
                module("def main():\n    powerup.time.wait(5)\n    x = 0\n    while x < 100:\n        x = x + 1\n    return x\n"),
                adapter.metadata().supportedCapabilities());
        assertTrue(controller.assign(assignment).success());
        assertTrue(controller.start().success(), controller.diagnostic());
        assertTrue(controller.tick().success());
        assertTrue(controller.pause().success());
        long instructions = controller.lastTask().orElseThrow().instructionsExecuted();
        for (int index = 0; index < 4; index++) {
            assertTrue(controller.tick().success());
            assertEquals(instructions, controller.lastTask().orElseThrow().instructionsExecuted());
        }
        assertTrue(controller.resume().success());
        for (int index = 0; index < 1_000 && controller.state() == RobotExecutionState.RUNNING; index++) {
            assertTrue(controller.tick().success(), controller.diagnostic());
        }
        assertEquals(RobotExecutionState.STOPPED, controller.state(), controller.diagnostic());
        assertEquals(100, ((IntValue) controller.lastTask().orElseThrow().result().orElseThrow().valueOrThrow()).value());
        assertTrue(hardware.energy().stored() < 2_000);
        controller.remove();
    }

    @Test
    void robotsHaveIndependentExecutionAndEnergyFailureIsSafe() {
        RobotHardware firstHardware = hardware("robot-first", 2_000);
        RobotHardware secondHardware = hardware("robot-second", 2_000);
        RobotProgramController first = new RobotProgramController(firstHardware,
                new RobotHardwareDeviceAdapter(firstHardware), null);
        RobotProgramController second = new RobotProgramController(secondHardware,
                new RobotHardwareDeviceAdapter(secondHardware), null);
        var capabilities = first.adapter().metadata().supportedCapabilities();
        first.assign(RobotProgramAssignment.create(ComputerProgramReference.main(ProgramId.of("first")),
                module("def main():\n    x = 0\n    while x < 100:\n        x = x + 1\n    return x\n"), capabilities));
        second.assign(RobotProgramAssignment.create(ComputerProgramReference.main(ProgramId.of("second")),
                module("def main():\n    return 2\n"), capabilities));
        assertTrue(first.start().success());
        assertTrue(second.start().success());
        assertTrue(first.tick().success());
        assertEquals(0, second.lastTask().orElseThrow().instructionsExecuted());
        secondHardware.energy().setStored(0);
        assertEquals("INSUFFICIENT_ENERGY", second.tick().code());
        assertEquals(RobotExecutionState.STOPPED, second.state());
        first.remove();
        second.remove();
    }

    @Test
    void invalidAssignmentAndMissingEnergyAreRejected() {
        RobotHardware hardware = hardware("robot-invalid", 0);
        RobotHardwareDeviceAdapter adapter = new RobotHardwareDeviceAdapter(hardware);
        RobotProgramController controller = new RobotProgramController(hardware, adapter, null);
        assertEquals("NO_PROGRAM", controller.start().code());
        RobotProgramAssignment assignment = RobotProgramAssignment.create(
                ComputerProgramReference.main(ProgramId.of("robot-invalid")), module("def main():\n    return 1\n"),
                adapter.metadata().supportedCapabilities());
        assertTrue(controller.assign(assignment).success());
        assertEquals("INSUFFICIENT_ENERGY", controller.start().code());
        assertThrows(IllegalArgumentException.class, () -> RobotProgramAssignment.create(
                ComputerProgramReference.main(ProgramId.of("missing")), module("def other():\n    return 1\n"),
                adapter.metadata().supportedCapabilities()));
        controller.remove();
    }

    @Test
    void replacementAndDuplicateStartAreSafe() {
        RobotHardware hardware = hardware("robot-replacement", 2_000);
        RobotHardwareDeviceAdapter adapter = new RobotHardwareDeviceAdapter(hardware);
        RobotProgramController controller = new RobotProgramController(hardware, adapter, null);
        RobotProgramAssignment first = RobotProgramAssignment.create(
                ComputerProgramReference.main(ProgramId.of("first")),
                module("def main():\n    powerup.time.wait(5)\n    return 1\n"),
                adapter.metadata().supportedCapabilities());
        RobotProgramAssignment second = RobotProgramAssignment.create(
                ComputerProgramReference.main(ProgramId.of("second")), module("def main():\n    return 7\n"),
                adapter.metadata().supportedCapabilities());
        assertTrue(controller.assign(first).success());
        assertTrue(controller.start().success(), controller.diagnostic());
        assertEquals("ALREADY_RUNNING", controller.start().code());
        assertTrue(controller.tick().success(), controller.diagnostic());
        assertTrue(controller.assign(second).success(), controller.diagnostic());
        assertEquals(RobotExecutionState.STOPPED, controller.state());
        assertEquals("second", controller.assignment().orElseThrow().programId().value());
        assertTrue(controller.start().success(), controller.diagnostic());
        for (int index = 0; index < 100 && controller.state() == RobotExecutionState.RUNNING; index++) {
            assertTrue(controller.tick().success(), controller.diagnostic());
        }
        assertEquals(RobotExecutionState.STOPPED, controller.state(), controller.diagnostic());
        assertEquals(7, ((IntValue) controller.lastTask().orElseThrow().result().orElseThrow().valueOrThrow()).value());
        controller.deactivate();
        assertEquals(RobotExecutionState.UNAVAILABLE, controller.state());
        assertEquals("ROBOT_UNAVAILABLE", controller.start().code());
        controller.activate();
        assertEquals(RobotExecutionState.STOPPED, controller.state());
        controller.remove();
    }

    private static RobotHardware hardware(String id, long energy) {
        return RobotHardware.create(id, "basic_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor"), RobotModuleRegistry.withDefaults(), energy);
    }

    private static PbcModule module(String source) {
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
}
