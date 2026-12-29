package dev.powerup.runtime.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceMetadata;
import dev.powerup.runtime.device.DeviceState;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.device.TestDeviceAdapter;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ComputerPrintTest {
    private static final DeviceId DEVICE = DeviceId.of("computer-print-test");

    @Test
    void printReachesTheExistingComputerOutputBuffer() {
        ComputerLifecycle lifecycle = lifecycle("def main():\n    print(\"Hello\")\n    print(\"Value:\", 123)\n"
                + "    print()\n    return 7\n");

        assertTrue(lifecycle.requestRun(true).isSuccess());
        lifecycle.tick(true);
        for (int index = 0; index < 100 && lifecycle.isActive(); index++) {
            lifecycle.tick(true);
        }

        assertEquals(ComputerLifecycleState.READY, lifecycle.state(), lifecycle.output().entries().toString());
        assertTrue(lifecycle.output().entries().contains("Hello"), lifecycle.output().entries().toString());
        assertTrue(lifecycle.output().entries().contains("Value: 123"), lifecycle.output().entries().toString());
        assertTrue(lifecycle.output().entries().contains(""), lifecycle.output().entries().toString());
        assertTrue(lifecycle.output().entries().contains("return=7"), lifecycle.output().entries().toString());
    }

    @Test
    void outputLinesPreserveEmptyEntriesAndEnforceBufferLimits() {
        ComputerOutputBuffer buffer = new ComputerOutputBuffer();
        buffer.append("");
        assertTrue(buffer.entries().isEmpty());
        buffer.appendLine("");
        buffer.appendLine(null);
        assertEquals(List.of(""), buffer.entries());

        for (int index = 0; index < 100; index++) {
            buffer.appendLine("line-" + index + "-" + "x".repeat(100));
        }
        buffer.appendLine("z".repeat(ComputerOutputBuffer.MAX_ENTRY_CHARS + 100));

        assertTrue(buffer.entries().size() <= ComputerOutputBuffer.MAX_ENTRIES);
        assertTrue(buffer.entries().stream().mapToInt(String::length).sum() <= ComputerOutputBuffer.MAX_TOTAL_CHARS);
        assertTrue(buffer.entries().stream().allMatch(line -> line.length() <= ComputerOutputBuffer.MAX_ENTRY_CHARS));
        assertFalse(buffer.entries().isEmpty());
    }

    private static ComputerLifecycle lifecycle(String source) {
        ComputerHardwareProfile hardware = new ComputerHardwareProfile(10_000, 1_048_576, 1_048_576, 2, 10,
                1_000, 1_000, 100, Set.of(Capability.SYSTEM, Capability.TIME, Capability.ENERGY, Capability.STORAGE));
        DeviceMetadata metadata = new DeviceMetadata(DEVICE, "test.device", "Test computer",
                hardware.supportedCapabilities(), DeviceState.AVAILABLE, hardware.toDeviceResourceProfile(), ApiVersion.V1_0);
        ComputerRuntime runtime = new ComputerRuntime(DEVICE, hardware, new TestDeviceAdapter(metadata));
        PbcModule module = module(source);
        runtime.installProgram(ComputerProgramReference.forModule(ProgramId.of("program-print"), module), module);
        ComputerLifecycle lifecycle = new ComputerLifecycle(runtime);
        assertTrue(lifecycle.activate(true));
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
