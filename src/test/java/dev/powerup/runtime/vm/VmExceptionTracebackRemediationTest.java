package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilerOptions;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.GuestExceptionType;
import dev.powerup.runtime.GuestExceptionValue;
import dev.powerup.runtime.pbc.PbcModule;
import java.util.List;
import org.junit.jupiter.api.Test;

class VmExceptionTracebackRemediationTest {
    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult result = Compiler.compile(parsed.program(),
                CompilerOptions.defaultsWithSourceMaps("main"));
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        return result.moduleOrThrow();
    }

    private static VmExecutionResult execute(String source) {
        return VirtualMachine.executeFunction(compile(source), "t", List.of());
    }

    @Test
    void finallyRedispatchKeepsOriginalRaiseFrames() {
        VmExecutionResult result = execute("def t():\n"
                + "    try:\n"
                + "        raise ValueError(\"bad\")\n"
                + "    finally:\n"
                + "        x = 1\n");
        assertEquals(VmExecutionStatus.FAILED, result.status());
        VmTraceFrame frame = result.traceback().orElseThrow().frames().get(0);
        assertEquals(3, frame.line());
        assertEquals("ValueError", result.traceback().orElseThrow().exceptionType());
    }

    @Test
    void nestedFinallyContextsRetainIndependentFrames() {
        VmExecutionResult result = execute("def t():\n"
                + "    try:\n"
                + "        try:\n"
                + "            raise ValueError(\"first\")\n"
                + "        finally:\n"
                + "            raise TypeError(\"second\")\n"
                + "    finally:\n"
                + "        raise KeyError(\"third\")\n");
        assertEquals(VmExecutionStatus.FAILED, result.status());
        VmTraceback traceback = result.traceback().orElseThrow();
        assertEquals("KeyError", traceback.exceptionType());
        assertEquals(8, traceback.frames().get(0).line());
        VmTraceback second = traceback.context().orElseThrow();
        assertEquals("TypeError", second.exceptionType());
        assertEquals(6, second.frames().get(0).line());
        VmTraceback first = second.context().orElseThrow();
        assertEquals("ValueError", first.exceptionType());
        assertEquals(4, first.frames().get(0).line());
    }

    @Test
    void explicitCauseRetainsOriginalContextFrames() {
        PbcModule module = compile("def t():\n"
                + "    try:\n"
                + "        raise ValueError(\"cause\")\n"
                + "    except ValueError as caught:\n"
                + "        return caught\n");
        VmSessionCreationResult created = VirtualMachine.createSession(module,
                VmExecutionProfile.defaults(), "t", List.of());
        assertTrue(created.isSuccess(), created.diagnostics().toString());
        VmExecutionSession session = created.sessionOrThrow();
        VmExecutionResult result = session.runSlice(10_000).result().orElseThrow();
        GuestExceptionValue cause = (GuestExceptionValue) result.valueOrThrow();
        VmExecutionContext context = session.context();
        GuestExceptionValue explicit = context.runtime().guestException(GuestExceptionType.TYPE_ERROR,
                "explicit", cause);
        VmTraceback traceback = context.buildTraceback(explicit, List.of(), 0);
        assertEquals("TypeError", traceback.exceptionType());
        VmTraceback contextTraceback = traceback.context().orElseThrow();
        assertEquals("ValueError", contextTraceback.exceptionType());
        assertEquals("cause", contextTraceback.message());
        assertFalse(contextTraceback.frames().isEmpty());
        assertEquals(3, contextTraceback.frames().get(0).line());
        session.release();
    }

    @Test
    void cyclicContextChainsAreCutOff() {
        VmSessionCreationResult created = VirtualMachine.createSession(compile("def t():\n    return 1\n"),
                VmExecutionProfile.defaults(), "t", List.of());
        assertTrue(created.isSuccess(), created.diagnostics().toString());
        VmExecutionSession session = created.sessionOrThrow();
        VmExecutionContext context = session.context();
        GuestExceptionValue first = context.runtime().guestException(GuestExceptionType.VALUE_ERROR,
                "first");
        GuestExceptionValue second = context.runtime().guestException(GuestExceptionType.TYPE_ERROR,
                "second", first);
        context.runtime().contextualize(first, second);
        VmTraceback traceback = context.buildTraceback(first, List.of(), 0);
        int depth = 0;
        VmTraceback current = traceback;
        while (current.context().isPresent()) {
            depth++;
            current = current.context().orElseThrow();
            assertTrue(depth <= VmTraceback.MAX_CONTEXT_DEPTH);
        }
        session.runSlice(10_000);
        session.release();
    }

    @Test
    void deeplyNestedContextChainsAreBounded() {
        int levels = 12;
        StringBuilder source = new StringBuilder("def t():\n");
        for (int level = 0; level < levels; level++) {
            source.append("    ".repeat(level + 1)).append("try:\n");
        }
        source.append("    ".repeat(levels + 1)).append("raise ValueError(\"e0\")\n");
        for (int level = levels - 1; level >= 0; level--) {
            source.append("    ".repeat(level + 1)).append("finally:\n");
            source.append("    ".repeat(level + 2)).append("raise TypeError(\"e")
                    .append(level + 1).append("\")\n");
        }
        VmExecutionResult result = execute(source.toString());
        assertEquals(VmExecutionStatus.FAILED, result.status());
        VmTraceback traceback = result.traceback().orElseThrow();
        int contextDepth = 0;
        VmTraceback current = traceback;
        while (current.context().isPresent()) {
            contextDepth++;
            current = current.context().orElseThrow();
            assertTrue(contextDepth <= VmTraceback.MAX_CONTEXT_DEPTH);
        }
        assertTrue(traceback.allFrames().size() <= VmTraceback.MAX_FRAMES);
        assertTrue(traceback.depth() <= VmTraceback.MAX_FRAMES);
    }
}
