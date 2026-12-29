package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.pbc.PbcModule;
import org.junit.jupiter.api.Test;

/**
 * Stage 8 tests for slicing.
 */
class SlicingTest {
    private static VmExecutionResult execute(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertFalse(lexed.hasErrors(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult compiled = Compiler.compile(parsed.program());
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(module,
                VmExecutionProfile.defaults(), null, null, null, null, null);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(100000);
        VmExecutionResult result = slice.result().orElseThrow();
        session.release();
        return result;
    }

    private static long intGlobal(VmExecutionResult result, String name) {
        return ((IntValue) result.globals().get(name)).value();
    }

    private static String stringGlobal(VmExecutionResult result, String name) {
        return ((StringValue) result.globals().get(name)).value();
    }

    private static ListValue listGlobal(VmExecutionResult result, String name) {
        return (ListValue) result.globals().get(name);
    }

    @Test
    void listSliceOmittedStart() {
        VmExecutionResult r = execute("values = [0, 1, 2, 3, 4, 5]\nresult = values[:3]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        ListValue list = listGlobal(r, "result");
        assertEquals(3, list.size());
        assertEquals(0L, ((IntValue) list.get(0)).value());
        assertEquals(1L, ((IntValue) list.get(1)).value());
        assertEquals(2L, ((IntValue) list.get(2)).value());
    }

    @Test
    void listSliceOmittedStop() {
        VmExecutionResult r = execute("values = [0, 1, 2, 3, 4, 5]\nresult = values[2:]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        ListValue list = listGlobal(r, "result");
        assertEquals(4, list.size());
        assertEquals(2L, ((IntValue) list.get(0)).value());
    }

    @Test
    void listSliceWithStep() {
        VmExecutionResult r = execute("values = [0, 1, 2, 3, 4, 5]\nresult = values[1:5:2]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        ListValue list = listGlobal(r, "result");
        assertEquals(2, list.size());
        assertEquals(1L, ((IntValue) list.get(0)).value());
        assertEquals(3L, ((IntValue) list.get(1)).value());
    }

    @Test
    void listSliceReversed() {
        VmExecutionResult r = execute("values = [0, 1, 2, 3, 4, 5]\nresult = values[::-1]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        ListValue list = listGlobal(r, "result");
        assertEquals(6, list.size());
        assertEquals(5L, ((IntValue) list.get(0)).value());
        assertEquals(0L, ((IntValue) list.get(5)).value());
    }

    @Test
    void listSliceNegativeIndex() {
        VmExecutionResult r = execute("values = [0, 1, 2, 3, 4, 5]\nresult = values[-2:]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        ListValue list = listGlobal(r, "result");
        assertEquals(2, list.size());
        assertEquals(4L, ((IntValue) list.get(0)).value());
        assertEquals(5L, ((IntValue) list.get(1)).value());
    }

    @Test
    void stringSlice() {
        VmExecutionResult r = execute("s = \"hello\"\nresult = s[1:4]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals("ell", stringGlobal(r, "result"));
    }

    @Test
    void stringSliceReversed() {
        VmExecutionResult r = execute("s = \"hello\"\nresult = s[::-1]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals("olleh", stringGlobal(r, "result"));
    }

    @Test
    void sliceZeroStepFails() {
        VmExecutionResult r = execute("values = [1, 2, 3]\nresult = values[::0]\n");
        assertFalse(r.isSuccess(), "Expected failure for zero step");
    }

    @Test
    void sliceEmptyResult() {
        VmExecutionResult r = execute("values = [1, 2, 3]\nresult = values[5:1]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        ListValue list = listGlobal(r, "result");
        assertEquals(0, list.size());
    }

    @Test
    void sliceOutOfRange() {
        VmExecutionResult r = execute("values = [1, 2, 3]\nresult = values[10:20]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        ListValue list = listGlobal(r, "result");
        assertEquals(0, list.size());
    }
}
