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
 * Tests for the native function and module bridge, exercised through
 * the real compiler -> resolver -> PBC -> VM -> module loader -> native
 * invocation path.
 *
 * Tests that need native modules explicitly inject the test registry
 * via VirtualMachine.createSession(..., nativeRegistry).
 * Production default sessions have an empty native registry.
 */
class NativeBridgeTest {
    private static VmExecutionResult execute(String source) {
        return execute(source, NativeRegistries.createTestRegistry());
    }

    private static VmExecutionResult execute(String source, NativeModuleRegistry registry) {
        LexerResult lexed = Lexer.lex(source);
        assertFalse(lexed.hasErrors(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult compiled = Compiler.compile(parsed.program());
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(module,
                VmExecutionProfile.defaults(), null, null, null, null, null, registry);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        VmExecutionResult result = slice.result().orElseThrow();
        session.release();
        return result;
    }

    private static int intGlobal(VmExecutionResult result, String name) {
        return (int) ((IntValue) result.globals().get(name)).value();
    }

    // === Native bridge functionality (with test registry) ===

    @Test
    void importNativeModuleAndCallFunction() {
        VmExecutionResult result = execute("import native_test\nresult = native_test.add(20, 22)\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
    }

    @Test
    void fromImportNativeFunction() {
        VmExecutionResult result = execute("from native_test import add\nresult = add(20, 22)\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
    }

    @Test
    void nativeStringFunction() {
        VmExecutionResult result = execute("import native_test\nresult = native_test.upper('hello')\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        StringValue sv = (StringValue) result.globals().get("result");
        assertEquals("HELLO", sv.value());
    }

    @Test
    void nativeConstantExport() {
        VmExecutionResult result = execute("import native_test\nresult = native_test.answer\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
    }

    @Test
    void nativeListConstruction() {
        VmExecutionResult result = execute("import native_test\nresult = native_test.make_list(1, 2, 3)\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        ListValue lv = (ListValue) result.globals().get("result");
        assertEquals(3, lv.size());
    }

    @Test
    void nativeTypeErrorIsGuestCatchable() {
        VmExecutionResult result = execute("import native_test\nnative_test.fail_type()\n");
        assertFalse(result.isSuccess());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("TYPE_ERROR")),
                "Expected TYPE_ERROR, got: " + result.diagnostics());
    }

    @Test
    void nativeWrongArgumentCount() {
        VmExecutionResult result = execute("import native_test\nresult = native_test.add(1)\n");
        assertFalse(result.isSuccess());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("TYPE_ERROR")),
                "Expected TYPE_ERROR, got: " + result.diagnostics());
    }

    @Test
    void nativeWrongArgumentType() {
        VmExecutionResult result = execute("import native_test\nresult = native_test.add('a', 'b')\n");
        assertFalse(result.isSuccess());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("TYPE_ERROR")),
                "Expected TYPE_ERROR, got: " + result.diagnostics());
    }

    @Test
    void repeatedImportsShareExports() {
        VmExecutionResult result = execute(
                "import native_test\nimport native_test as nt2\nr1 = native_test.add(1, 2)\nr2 = nt2.add(3, 4)\nresult = r1 + r2\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(10, intGlobal(result, "result"));
    }

    @Test
    void unknownNativeModuleAttribute() {
        VmExecutionResult result = execute("import native_test\nresult = native_test.nonexistent\n");
        assertFalse(result.isSuccess());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("ATTRIBUTE_ERROR")),
                "Expected ATTRIBUTE_ERROR, got: " + result.diagnostics());
    }

    // === Production isolation ===

    @Test
    void nativeTestNotAvailableInProductionDefault() {
        // Production default registry is empty — native_test should not import
        VmExecutionResult result = execute("import native_test\n",
                NativeModuleRegistry.empty());
        assertFalse(result.isSuccess(), "native_test should not import in production default");
    }

    @Test
    void nativeTestAvailableWithExplicitTestRegistry() {
        VmExecutionResult result = execute("import native_test\nresult = native_test.answer\n",
                NativeRegistries.createTestRegistry());
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
    }

    @Test
    void unknownModuleStillFails() {
        VmExecutionResult result = execute("import nonexistent_module_xyz\n",
                NativeRegistries.createTestRegistry());
        assertFalse(result.isSuccess());
    }

    // === Native work budget ===

    @Test
    void nativeBusyFunctionConsumesBudget() {
        // The busy function consumes work units cooperatively.
        // With a reasonable slice it should succeed.
        VmExecutionResult result = execute("import native_test\nresult = native_test.busy()\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(499500, intGlobal(result, "result")); // sum(0..999)
    }

    @Test
    void nativeBusyOverExceedsBudget() {
        // busy_over consumes 100000 work units, which exceeds the default
        // maxInstructions budget and should fail predictably
        VmExecutionResult result = execute("import native_test\nnative_test.busy_over()\n");
        assertFalse(result.isSuccess(), "busy_over should exceed instruction budget");
        assertTrue(result.diagnostics().stream()
                        .anyMatch(d -> d.code().equals("INSTRUCTION_LIMIT_EXCEEDED")),
                "Expected INSTRUCTION_LIMIT_EXCEEDED, got: " + result.diagnostics());
    }

    // === Raw context access regression ===

    @Test
    void nativeCallContextHasNoRawVmExecutionContext() {
        // Regression test: NativeCallContext must not expose VmExecutionContext.
        // This is a compile-time guarantee — the context() method was removed
        // from the interface. This test documents the intended API surface.
        for (java.lang.reflect.Method m : VmNativeFunction.NativeCallContext.class.getMethods()) {
            assertFalse(m.getName().equals("context"),
                    "NativeCallContext must not expose context()");
            assertFalse(m.getReturnType() == VmExecutionContext.class,
                    "NativeCallContext must not return VmExecutionContext");
        }
    }
}
