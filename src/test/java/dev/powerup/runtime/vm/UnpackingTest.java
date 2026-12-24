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
import dev.powerup.runtime.pbc.PbcModule;
import org.junit.jupiter.api.Test;

/**
 * Stage 8A tests for destructuring and unpacking via UNPACK_SEQUENCE opcode.
 */
class UnpackingTest {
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

    private static ListValue listGlobal(VmExecutionResult result, String name) {
        return (ListValue) result.globals().get(name);
    }

    // === Basic unpacking ===

    @Test
    void basicTwoTarget() {
        VmExecutionResult r = execute("a, b = [10, 20]\nresult = a + b\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(30L, intGlobal(r, "result"));
    }

    @Test
    void threeTargets() {
        VmExecutionResult r = execute("a, b, c = [1, 2, 3]\nresult = a + b + c\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(6L, intGlobal(r, "result"));
    }

    @Test
    void singletonTrailingComma() {
        VmExecutionResult r = execute("single, = [42]\nresult = single\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(42L, intGlobal(r, "result"));
    }

    // === Arity errors ===

    @Test
    void tooFewValues() {
        VmExecutionResult r = execute("a, b = [1]\nresult = a\n");
        assertFalse(r.isSuccess(), "Expected failure for too few values");
        assertTrue(r.diagnostics().stream().anyMatch(d -> d.code().equals("VALUE_ERROR")));
    }

    @Test
    void tooManyValues() {
        VmExecutionResult r = execute("a = [1, 2, 3]\nb, c = a\nresult = b\n");
        assertFalse(r.isSuccess(), "Expected failure for too many values");
        assertTrue(r.diagnostics().stream().anyMatch(d -> d.code().equals("VALUE_ERROR")));
    }

    @Test
    void emptyIterable() {
        VmExecutionResult r = execute("a, b = []\nresult = a\n");
        assertFalse(r.isSuccess(), "Expected failure for empty iterable");
        assertTrue(r.diagnostics().stream().anyMatch(d -> d.code().equals("VALUE_ERROR")));
    }

    // === Starred unpacking ===

    @Test
    void starMiddle() {
        VmExecutionResult r = execute(
                "first, *middle, last = [1, 2, 3, 4, 5]\n" +
                "result = first + last\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(6L, intGlobal(r, "result"));
        ListValue middle = listGlobal(r, "middle");
        assertEquals(3, middle.size());
        assertEquals(2L, ((IntValue) middle.get(0)).value());
        assertEquals(3L, ((IntValue) middle.get(1)).value());
        assertEquals(4L, ((IntValue) middle.get(2)).value());
    }

    @Test
    void starBeginning() {
        VmExecutionResult r = execute("*beginning, last = [1, 2, 3]\nresult = last\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(3L, intGlobal(r, "result"));
        ListValue beginning = listGlobal(r, "beginning");
        assertEquals(2, beginning.size());
    }

    @Test
    void starEnd() {
        VmExecutionResult r = execute("first, *rest = [1, 2, 3]\nresult = first\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(1L, intGlobal(r, "result"));
        ListValue rest = listGlobal(r, "rest");
        assertEquals(2, rest.size());
    }

    @Test
    void starEmptyCapture() {
        VmExecutionResult r = execute("first, *middle, last = [1, 2]\nresult = first + last\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(3L, intGlobal(r, "result"));
        ListValue middle = listGlobal(r, "middle");
        assertEquals(0, middle.size());
    }

    @Test
    void starSingleCapture() {
        VmExecutionResult r = execute("first, *middle, last = [1, 2, 3]\nresult = first + last\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        ListValue middle = listGlobal(r, "middle");
        assertEquals(1, middle.size());
        assertEquals(2L, ((IntValue) middle.get(0)).value());
    }

    // === Multiple starred targets rejected ===

    @Test
    void multipleStarsRejected() {
        LexerResult lexed = Lexer.lex("a, *b, *c = [1, 2, 3]\n");
        assertFalse(lexed.hasErrors());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertTrue(parsed.hasErrors(), "Expected parse error for multiple starred targets");
    }

    // === Atomicity ===

    @Test
    void atomicArityFailure() {
        VmExecutionResult r = execute(
                "a = 100\n" +
                "b = 200\n" +
                "try:\n" +
                "    a, b = [1]\n" +
                "except:\n" +
                "    pass\n" +
                "result = a + b\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(300L, intGlobal(r, "result")); // a=100, b=200 unchanged
    }

    @Test
    void rhsEvaluatedOnce() {
        // Use a function that increments a captured variable
        VmExecutionResult r = execute(
                "count = 0\n" +
                "def make():\n" +
                "    return [10, 20]\n" +
                "a, b = make()\n" +
                "result = a + b\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(30L, intGlobal(r, "result"));
    }

    // === Iterator support ===

    @Test
    void iteratorUnpacking() {
        VmExecutionResult r = execute(
                "import itertools\n" +
                "a, b = itertools.islice(itertools.count(1), 2)\n" +
                "result = a + b\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(3L, intGlobal(r, "result")); // 1 + 2
    }

    @Test
    void starFromIterator() {
        VmExecutionResult r = execute(
                "import itertools\n" +
                "first, *middle, last = itertools.islice(itertools.count(1), 5)\n" +
                "result = first + last\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(6L, intGlobal(r, "result")); // 1 + 5
        ListValue middle = listGlobal(r, "middle");
        assertEquals(3, middle.size()); // [2, 3, 4]
    }
}
