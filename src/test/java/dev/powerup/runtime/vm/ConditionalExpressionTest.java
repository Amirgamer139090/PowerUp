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
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.pbc.PbcModule;
import org.junit.jupiter.api.Test;

/**
 * Stage 8 tests for conditional expressions (ternary operator).
 */
class ConditionalExpressionTest {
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

    @Test
    void conditionalTrueBranch() {
        VmExecutionResult r = execute("result = 10 if 1 < 2 else 20\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(10L, intGlobal(r, "result"));
    }

    @Test
    void conditionalFalseBranch() {
        VmExecutionResult r = execute("result = 10 if 1 > 2 else 20\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(20L, intGlobal(r, "result"));
    }

    @Test
    void conditionalStringBranches() {
        VmExecutionResult r = execute("result = \"yes\" if True else \"no\"\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals("yes", stringGlobal(r, "result"));
    }

    @Test
    void conditionalLazyEvaluation() {
        // The unselected branch should not be evaluated.
        // We use a division by zero in the unselected branch.
        VmExecutionResult r = execute(
                "result = 42 if True else (1 / 0)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(42L, intGlobal(r, "result"));
    }

    @Test
    void conditionalNested() {
        VmExecutionResult r = execute("result = 1 if True else (2 if False else 3)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(1L, intGlobal(r, "result"));
    }

    @Test
    void conditionalInFunction() {
        VmExecutionResult r = execute(
                "def f(x):\n" +
                "    return x * 2 if x > 0 else -x\n" +
                "result = f(5)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(10L, intGlobal(r, "result"));
    }

    @Test
    void conditionalWithVariableCondition() {
        VmExecutionResult r = execute(
                "x = 5\n" +
                "result = \"big\" if x > 3 else \"small\"\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals("big", stringGlobal(r, "result"));
    }
}
