package dev.powerup.runtime.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.blueprint.BlueprintCompilationResult;
import dev.powerup.blueprint.BlueprintCompiler;
import dev.powerup.blueprint.BlueprintNodeRegistry;
import dev.powerup.blueprint.editor.BlueprintEditor;
import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceMetadata;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.device.TestDeviceAdapter;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ComputerLifecycleTest {
    private static final DeviceId DEVICE = DeviceId.of("computer-lifecycle-test");

    @Test
    void bootRunsProgramAndPublishesBoundedReturnOutput() {
        ComputerLifecycle lifecycle = lifecycle("def main():\n    return \"hello\"\n", true);
        assertEquals(ComputerLifecycleState.READY, lifecycle.state());
        assertTrue(lifecycle.requestRun(true).isSuccess());
        assertEquals(ComputerLifecycleState.BOOTING, lifecycle.state());
        assertEquals("BOOT_IN_PROGRESS", lifecycle.requestRun(true).code());
        assertTrue(lifecycle.tick(true).isSuccess());
        assertEquals(ComputerLifecycleState.RUNNING, lifecycle.state());
        for (int index = 0; index < 20 && lifecycle.isActive(); index++) {
            lifecycle.tick(true);
        }
        assertEquals(ComputerLifecycleState.READY, lifecycle.state());
        assertTrue(lifecycle.output().entries().contains("return=hello"));
        assertTrue(lifecycle.runtime().scheduler().isEmpty());
    }

    @Test
    void powerLossSuspendsAndRequiresExplicitRestart() {
        ComputerLifecycle lifecycle = lifecycle("def main():\n    x = 0\n    while x < 1000:\n        x = x + 1\n    return x\n",
                true);
        lifecycle.requestRun(true);
        lifecycle.tick(true);
        assertEquals(ComputerLifecycleState.RUNNING, lifecycle.state());
        ComputerRuntimeResult suspended = lifecycle.tick(false);
        assertEquals("INSUFFICIENT_ENERGY", suspended.code());
        assertEquals(ComputerLifecycleState.WAITING, lifecycle.state());
        assertTrue(lifecycle.runtime().scheduler().isEmpty());
        lifecycle.tick(true);
        assertEquals(ComputerLifecycleState.READY, lifecycle.state());
        assertTrue(lifecycle.requestRun(true).isSuccess());
        assertEquals(ComputerLifecycleState.BOOTING, lifecycle.state());
        assertTrue(lifecycle.requestStop(true).isSuccess());
        assertEquals(ComputerLifecycleState.READY, lifecycle.state());
        assertTrue(lifecycle.runtime().scheduler().isEmpty());
    }

    @Test
    void runtimeFailureReachesErrorAndCanBeRestarted() {
        ComputerLifecycle lifecycle = lifecycle("def main():\n    return 1 / 0\n", true);
        lifecycle.requestRun(true);
        lifecycle.tick(true);
        for (int index = 0; index < 20 && lifecycle.state() != ComputerLifecycleState.ERROR; index++) {
            lifecycle.tick(true);
        }
        assertEquals(ComputerLifecycleState.ERROR, lifecycle.state());
        assertTrue(lifecycle.runtime().scheduler().isEmpty());
        assertTrue(lifecycle.output().entries().stream().anyMatch(line -> line.startsWith("ERROR ")));
        assertTrue(lifecycle.requestRestart(true).isSuccess());
        assertEquals(ComputerLifecycleState.BOOTING, lifecycle.state());
        assertTrue(lifecycle.requestStop(true).isSuccess());
    }

    @Test
    void schedulerWaitingMapsToWaitingState() {
        ComputerLifecycle lifecycle = lifecycle("def main():\n    powerup.time.wait(2)\n    return 7\n", true, 1_000);
        lifecycle.requestRun(true);
        lifecycle.tick(true);
        for (int index = 0; index < 20 && lifecycle.state() != ComputerLifecycleState.WAITING; index++) {
            lifecycle.tick(true);
        }
        assertEquals(ComputerLifecycleState.WAITING, lifecycle.state(), lifecycle.output().entries().toString());
        assertTrue(lifecycle.runtime().scheduler().isPresent());
        assertTrue(lifecycle.requestStop(true).isSuccess());
        assertTrue(lifecycle.runtime().scheduler().isEmpty());
    }

    @Test
    void waitingTaskResumesAndPublishesItsResult() {
        ComputerLifecycle lifecycle = lifecycle("def main():\n    powerup.time.wait(2)\n    return 7\n", true, 1_000);
        lifecycle.requestRun(true);
        lifecycle.tick(true);
        for (int index = 0; index < 20 && lifecycle.state() != ComputerLifecycleState.WAITING; index++) {
            lifecycle.tick(true);
        }
        assertEquals(ComputerLifecycleState.WAITING, lifecycle.state());
        for (int index = 0; index < 20 && lifecycle.isActive(); index++) {
            lifecycle.tick(true);
        }
        assertEquals(ComputerLifecycleState.READY, lifecycle.state(), lifecycle.output().entries().toString());
        assertTrue(lifecycle.output().entries().contains("return=7"));
        assertTrue(lifecycle.runtime().scheduler().isEmpty());
    }

    @Test
    void recoveryDoesNotResumeAndOutputIsBounded() {
        ComputerLifecycle lifecycle = lifecycle("def main():\n    return 1\n", true);
        assertTrue(lifecycle.activate(true, "RUNNING"));
        assertEquals(ComputerLifecycleState.READY, lifecycle.state());
        assertTrue(lifecycle.runtime().scheduler().isEmpty());
        assertTrue(lifecycle.output().entries().stream().anyMatch(line -> line.startsWith("INTERRUPTED_EXECUTION")));
        for (int index = 0; index < 200; index++) {
            lifecycle.output().append("line-" + index + "-" + "x".repeat(100));
        }
        assertTrue(lifecycle.output().entries().size() <= ComputerOutputBuffer.MAX_ENTRIES);
        assertTrue(lifecycle.output().entries().stream().mapToInt(String::length).sum()
                <= ComputerOutputBuffer.MAX_TOTAL_CHARS);
        assertEquals(32, lifecycle.output().recent(32).size());
    }

    @Test
    void idlePowerTransitionsAreDeterministic() {
        ComputerLifecycle lifecycle = lifecycle("def main():\n    return 1\n", false);
        assertEquals(ComputerLifecycleState.OFF, lifecycle.state());
        assertTrue(lifecycle.tick(true).isSuccess());
        assertEquals(ComputerLifecycleState.READY, lifecycle.state());
        assertTrue(lifecycle.tick(false).isSuccess());
        assertEquals(ComputerLifecycleState.OFF, lifecycle.state());
        assertTrue(lifecycle.runtime().scheduler().isEmpty());
    }

    @Test
    void idleComputerWithoutPowerStaysOff() {
        ComputerLifecycle lifecycle = lifecycle("def main():\n    return 1\n", false);
        assertEquals(ComputerLifecycleState.OFF, lifecycle.state());
        assertEquals("INSUFFICIENT_ENERGY", lifecycle.requestRun(false).code());
        assertEquals(ComputerLifecycleState.OFF, lifecycle.state());
        assertEquals("NOT_RUNNING", lifecycle.requestStop(true).code());
    }

    @Test
    void blueprintGraphUsesTheSharedCompilerAndVmPipeline() {
        BlueprintNodeRegistry registry = BlueprintNodeRegistry.withBuiltins();
        BlueprintCompilationResult blueprint = BlueprintCompiler.compile(
                BlueprintEditor.createDefault("blueprint-lifecycle", registry).graph(), registry);
        assertTrue(blueprint.isSuccess(), blueprint.diagnostics().toString());
        CompilationResult compiled = Compiler.compile(blueprint.programOrThrow());
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid());
        ComputerLifecycle lifecycle = lifecycle(module, true);
        assertTrue(lifecycle.requestRun(true).isSuccess());
        lifecycle.tick(true);
        for (int index = 0; index < 20 && lifecycle.isActive(); index++) {
            lifecycle.tick(true);
        }
        assertEquals(ComputerLifecycleState.READY, lifecycle.state(), lifecycle.output().entries().toString());
        assertTrue(lifecycle.output().entries().contains("COMPLETED"));
        assertTrue(lifecycle.runtime().scheduler().isEmpty());
    }

    private static ComputerLifecycle lifecycle(String source, boolean powered) {
        return lifecycle(source, powered, 10);
    }

    private static ComputerLifecycle lifecycle(String source, boolean powered, int quantum) {
        return lifecycle(module(source), powered, quantum);
    }

    private static ComputerLifecycle lifecycle(PbcModule module, boolean powered) {
        return lifecycle(module, powered, 10);
    }

    private static ComputerLifecycle lifecycle(PbcModule module, boolean powered, int quantum) {
        ComputerHardwareProfile hardware = new ComputerHardwareProfile(10_000, 1_048_576, 1_048_576, 2, quantum,
                Math.max(100, quantum),
                1_000, 100, Set.of(Capability.SYSTEM, Capability.TIME, Capability.ENERGY, Capability.STORAGE));
        DeviceMetadata metadata = new DeviceMetadata(DEVICE, "test.device", "Test computer",
                hardware.supportedCapabilities(), dev.powerup.runtime.device.DeviceState.AVAILABLE,
                hardware.toDeviceResourceProfile(), ApiVersion.V1_0);
        ComputerRuntime runtime = new ComputerRuntime(DEVICE, hardware, new TestDeviceAdapter(metadata));
        runtime.installProgram(ComputerProgramReference.forModule(ProgramId.of("program-lifecycle"), module), module);
        ComputerLifecycle lifecycle = new ComputerLifecycle(runtime);
        assertTrue(lifecycle.activate(powered));
        return lifecycle;
    }

    private static PbcModule module(String source) {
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
}
