package dev.powerup.runtime.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceExecutionContext;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceMetadata;
import dev.powerup.runtime.device.DeviceOperationResult;
import dev.powerup.runtime.device.DeviceState;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.device.TestDeviceAdapter;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.vm.VmCheckpointProfile;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ComputerRuntimeTest {
    private static final DeviceId DEVICE = DeviceId.of("computer-test");

    @Test
    void hardwareProfileUsesExistingLimitsAndValidatesBounds() {
        ComputerHardwareProfile profile = ComputerHardwareProfile.defaults();
        assertEquals(profile.cpuInstructionBudget(), profile.toVmExecutionProfile().maxInstructions());
        assertEquals(profile.ramCapacityBytes(), profile.toVmExecutionProfile().maxMemoryBytes());
        assertEquals(profile.maxActiveTasks(), profile.toSchedulerProfile().maxTasks());
        assertEquals(profile.storageCapacityBytes(), profile.toDeviceQuota().maxStorageBytes());
        assertEquals(profile.storageCapacityBytes(), profile.toStorageProfile().quotaBytes());
        assertThrows(IllegalArgumentException.class, () -> new ComputerHardwareProfile(-1, 1, 1, 1, 1, 2,
                0, 0, Set.of()));
        assertThrows(IllegalArgumentException.class, () -> new ComputerHardwareProfile(10, 1, 1, 1, 1, 20,
                0, 0, Set.of()));
        assertThrows(IllegalArgumentException.class, () -> new ComputerHardwareProfile(100, 1, 1, 1, 1, 10,
                1, 2, Set.of()));
        assertThrows(IllegalArgumentException.class, () -> new ComputerHardwareProfile(100, 1, 1, 1, 1, 10,
                1, 1, Set.of(Capability.ROBOT)));
    }

    @Test
    void hardwareCodecRoundTripsAndRejectsCorruption() {
        ComputerHardwareProfile profile = ComputerHardwareProfile.defaults();
        byte[] encoded = ComputerHardwareProfileCodec.encode(profile);
        assertEquals(profile, ComputerHardwareProfileCodec.decode(encoded));
        encoded[encoded.length - 1] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> ComputerHardwareProfileCodec.decode(encoded));
    }

    @Test
    void runtimeStartsStopsAndRejectsStaleContexts() {
        ComputerHardwareProfile hardware = hardware(1_000, 10, 2);
        ComputerRuntime runtime = runtime(hardware);
        assertTrue(runtime.activate());
        runtime.installProgram(ComputerProgramReference.main(ProgramId.of("program-a")), module("main", 20));
        assertTrue(runtime.start(true).isSuccess());
        DeviceExecutionContext context = runtime.deviceContext(runtime.taskId());
        for (int index = 0; index < 100 && runtime.state() == ComputerRuntimeState.RUNNING; index++) {
            assertTrue(runtime.tick(true).isSuccess());
            assertTrue(runtime.lastCycle().orElseThrow().instructionsExecuted() <= hardware.maxInstructionsPerTick());
        }
        assertEquals(ComputerRuntimeState.STOPPED, runtime.state());
        assertEquals("INSUFFICIENT_ENERGY", runtime.start(false).code());
        assertTrue(runtime.start(true).isSuccess());
        runtime.deactivate();
        DeviceOperationResult stale = context.invoke("powerup.system", "info", List.of());
        assertEquals(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, stale.status());
        runtime.remove();
        assertFalse(runtime.activate());
    }

    @Test
    void runtimeCheckpointRestoreResumesOnlyCompatibleTask() {
        ComputerHardwareProfile hardware = hardware(1_000, 10, 2);
        ComputerRuntime runtime = runtime(hardware);
        assertTrue(runtime.activate());
        PbcModule module = module("main", 20);
        runtime.installProgram(ComputerProgramReference.main(ProgramId.of("program-a")), module);
        assertTrue(runtime.start(true).isSuccess());
        assertTrue(runtime.tick(true).isSuccess());
        var checkpoint = runtime.checkpoint(VmCheckpointProfile.defaults());
        assertTrue(checkpoint.isSuccess(), checkpoint.errors().toString());
        assertTrue(runtime.stop().isSuccess());
        assertTrue(runtime.restore(checkpoint.bytesOrThrow(), module, hardware.toVmExecutionProfile(),
                VmCheckpointProfile.defaults()).isSuccess());
        assertEquals(ComputerRuntimeState.RUNNING, runtime.state());
        for (int index = 0; index < 100 && runtime.state() == ComputerRuntimeState.RUNNING; index++) {
            runtime.tick(true);
        }
        assertEquals(ComputerRuntimeState.STOPPED, runtime.state());
    }

    private static ComputerRuntime runtime(ComputerHardwareProfile hardware) {
        DeviceMetadata metadata = new DeviceMetadata(DEVICE, "test.device", "Test computer",
                hardware.supportedCapabilities(), DeviceState.AVAILABLE, hardware.toDeviceResourceProfile(), ApiVersion.V1_0);
        return new ComputerRuntime(DEVICE, hardware, new TestDeviceAdapter(metadata));
    }

    private static ComputerHardwareProfile hardware(long cpu, long tick, int quantum) {
        return new ComputerHardwareProfile(cpu, 1_048_576, 1_048_576, 2, quantum, tick,
                1_000, 100, Set.of(Capability.SYSTEM, Capability.TIME, Capability.ENERGY, Capability.STORAGE));
    }

    private static PbcModule module(String entrypoint, int iterations) {
        String source = "def " + entrypoint + "():\n    x = 0\n    while x < " + iterations
                + ":\n        x = x + 1\n    return x\n";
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
