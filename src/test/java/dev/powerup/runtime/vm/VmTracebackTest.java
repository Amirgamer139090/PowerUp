package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilerOptions;
import dev.powerup.language.BuiltinRegistry;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import java.util.List;
import org.junit.jupiter.api.Test;

class VmTracebackTest {
    private static PbcModule compile(String source, boolean sourceMaps) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        CompilerOptions options = sourceMaps
                ? CompilerOptions.defaultsWithSourceMaps("main")
                : new CompilerOptions(BuiltinRegistry.defaults(), PbcVerificationProfile.defaults(), 64);
        CompilationResult result = Compiler.compile(parsed.program(), options);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        return result.moduleOrThrow();
    }

    private static VmExecutionResult executeFunction(String source, boolean sourceMaps,
                                                     String function) {
        return VirtualMachine.executeFunction(compile(source, sourceMaps), function, List.of());
    }

    @Test
    void nestedCallsProduceGuestFramesWithSourceLocations() {
        String source = "def inner():\n"
                + "    raise ValueError(\"bad\")\n"
                + "def outer():\n"
                + "    return inner()\n"
                + "def t():\n"
                + "    return outer()\n";
        VmExecutionResult result = executeFunction(source, true, "t");
        assertEquals(VmExecutionStatus.FAILED, result.status());
        VmTraceback traceback = result.traceback().orElseThrow();
        assertEquals("ValueError", traceback.exceptionType());
        assertEquals("bad", traceback.message());
        List<VmTraceFrame> frames = traceback.frames();
        assertEquals(4, frames.size());
        assertEquals("inner", frames.get(0).functionName());
        assertEquals(2, frames.get(0).line());
        assertEquals("outer", frames.get(1).functionName());
        assertEquals(4, frames.get(1).line());
        assertEquals("t", frames.get(2).functionName());
        assertEquals("<module>", frames.get(3).functionName());
        assertEquals(4, frames.get(0).callSiteLine());
        String formatted = traceback.format();
        assertTrue(formatted.contains("ValueError: bad"));
        assertTrue(formatted.contains("function inner"));
        assertFalse(formatted.contains("VmExecutionContext"));
        assertFalse(formatted.contains("java."));
    }

    @Test
    void recursionIsBoundedAndVisible() {
        String source = "def f(n):\n"
                + "    if n == 0:\n"
                + "        raise ValueError(\"bottom\")\n"
                + "    return f(n - 1)\n"
                + "def t():\n"
                + "    return f(3)\n";
        VmExecutionResult result = executeFunction(source, true, "t");
        assertEquals(VmExecutionStatus.FAILED, result.status());
        VmTraceback traceback = result.traceback().orElseThrow();
        long fFrames = traceback.frames().stream().filter(frame -> frame.functionName().equals("f"))
                .count();
        assertEquals(4, fFrames);
        assertTrue(traceback.depth() <= VmTraceback.MAX_FRAMES);
    }

    @Test
    void missingMetadataFallsBackToBytecodeOffsets() {
        String source = "def inner():\n    raise ValueError(\"bad\")\ndef t():\n    return inner()\n";
        VmExecutionResult result = executeFunction(source, false, "t");
        assertEquals(VmExecutionStatus.FAILED, result.status());
        VmTraceback traceback = result.traceback().orElseThrow();
        assertFalse(traceback.frames().isEmpty());
        assertTrue(traceback.frames().stream().allMatch(frame -> !frame.hasSourceLocation()));
        assertTrue(traceback.format().contains("bytecode offset"));
    }

    @Test
    void exceptionsCrossingFinallyKeepTraceback() {
        String source = "def inner():\n"
                + "    try:\n"
                + "        raise ValueError(\"bad\")\n"
                + "    finally:\n"
                + "        x = 1\n"
                + "def t():\n"
                + "    return inner()\n";
        VmExecutionResult result = executeFunction(source, true, "t");
        assertEquals(VmExecutionStatus.FAILED, result.status());
        VmTraceback traceback = result.traceback().orElseThrow();
        assertEquals("inner", traceback.frames().get(0).functionName());
        assertEquals(3, traceback.frames().get(0).line());
    }

    @Test
    void exceptionContextIsRetainedAsNestedTraceback() {
        // Raising inside finally replaces the pending exception and attaches it as context.
        String source = "def t():\n"
                + "    try:\n"
                + "        raise ValueError(\"first\")\n"
                + "    finally:\n"
                + "        raise TypeError(\"second\")\n";
        VmExecutionResult result = executeFunction(source, true, "t");
        assertEquals(VmExecutionStatus.FAILED, result.status());
        VmTraceback traceback = result.traceback().orElseThrow();
        assertEquals("TypeError", traceback.exceptionType());
        assertTrue(traceback.context().isPresent());
        assertEquals("ValueError", traceback.context().orElseThrow().exceptionType());
        assertTrue(traceback.format().contains("context exception"));
    }

    @Test
    void successfulExecutionHasNoTraceback() {
        VmExecutionResult result = executeFunction("def t():\n    return 42\n", true, "t");
        assertTrue(result.isSuccess());
        assertTrue(result.traceback().isEmpty());
    }

    @Test
    void tracebackModelRejectsUnboundedContextChains() {
        VmTraceback current = VmTraceback.of("ValueError", "leaf", List.of());
        for (int index = 0; index < VmTraceback.MAX_CONTEXT_DEPTH; index++) {
            current = new VmTraceback("RuntimeError", "nested", List.of(), current);
        }
        VmTraceback excessive = current;
        assertThrows(IllegalArgumentException.class,
                () -> new VmTraceback("RuntimeError", "overflow", List.of(), excessive));
    }
}
