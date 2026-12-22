package dev.powerup.runtime.vm;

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
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class VmPrintTest {
    @Test
    void printWritesRequestedExamplesAndEmptyLines() {
        List<String> lines = new ArrayList<>();
        VmExecutionResult result = execute("print(\"Hello\")\nprint(123)\nprint(\"Value:\", 123)\nprint()\n", lines);

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(List.of("Hello", "123", "Value: 123", ""), lines);
    }

    @Test
    void printFormatsSupportedRuntimeValues() {
        List<String> lines = new ArrayList<>();
        VmExecutionResult result = execute("print(True)\nprint(False)\nprint(1.5)\nprint(None)\nprint(range(2))\n",
                lines);

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(List.of("true", "false", "1.5", "none", "RANGE"), lines);
    }

    @Test
    void printWithoutAvailableOutputFailsExplicitly() {
        VmExecutionResult missing = VirtualMachine.execute(compile("print(\"Hello\")\n"));
        assertFailure(missing);

        VmExecutionResult rejected = VirtualMachine.execute(compile("print(\"Hello\")\n"),
                VmExecutionProfile.defaults(), line -> false);
        assertFailure(rejected);
    }

    @Test
    void printBoundsLinesWithoutSplittingUnicode() {
        List<String> lines = new ArrayList<>();
        VmExecutionResult result = execute("print(\"" + "😀".repeat(300) + "\")\n", lines);

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(1, lines.size());
        assertEquals(VmOutput.MAX_LINE_CHARS, lines.getFirst().length());
        assertEquals(VmOutput.MAX_LINE_CHARS / 2, lines.getFirst().codePointCount(0, lines.getFirst().length()));
    }

    @Test
    void printUsesTheExistingCallArgumentLimit() {
        VmExecutionProfile profile = new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000, 64, 256,
                4_194_304, 1_000_000, 1);
        VmExecutionResult result = VirtualMachine.execute(compile("print(\"a\", \"b\")\n"), profile, line -> true);

        assertEquals(VmExecutionStatus.FAILED, result.status(), result.diagnostics().toString());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("ARGUMENT_LIMIT_EXCEEDED")),
                result.diagnostics().toString());
    }

    @Test
    void restoredSessionRetainsTheOutputHandler() {
        PbcModule module = compile("def f():\n    print(\"start\")\n    x = 0\n    while x < 3:\n        x = x + 1\n"
                + "    print(\"end\")\n    return x\n");
        List<String> lines = new ArrayList<>();
        VmOutput output = line -> {
            lines.add(line);
            return true;
        };
        VmExecutionProfile profile = VmExecutionProfile.defaults();
        VmExecutionSession original = VirtualMachine.createSession(module, profile, "f", List.of(), null, output)
                .sessionOrThrow();
        for (int index = 0; index < 32 && !original.isTerminated() && !lines.contains("start"); index++) {
            original.runSlice(1);
        }
        assertTrue(lines.contains("start"), lines.toString());
        assertFalse(original.isTerminated());
        VmCheckpointResult checkpoint = original.checkpoint(VmCheckpointProfile.defaults());
        assertTrue(checkpoint.isSuccess(), checkpoint.diagnostics().toString());

        VmExecutionSession restored = VirtualMachine.restoreSession(module, profile, checkpoint.bytesOrThrow(),
                VmCheckpointProfile.defaults(), null, output).sessionOrThrow();
        while (!restored.isTerminated()) {
            restored.runSlice(100);
        }
        assertTrue(restored.result().orElseThrow().isSuccess(), restored.result().orElseThrow().diagnostics().toString());
        assertTrue(lines.contains("end"), lines.toString());
    }

    private static VmExecutionResult execute(String source, List<String> lines) {
        return VirtualMachine.execute(compile(source), VmExecutionProfile.defaults(), line -> {
            lines.add(line);
            return true;
        });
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

    private static void assertFailure(VmExecutionResult result) {
        assertEquals(VmExecutionStatus.UNSUPPORTED_FEATURE, result.status(), result.diagnostics().toString());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("OUTPUT_UNAVAILABLE")),
                result.diagnostics().toString());
    }
}
