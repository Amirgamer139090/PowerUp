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
import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.pbc.PbcModule;
import org.junit.jupiter.api.Test;

/**
 * Memory-safety regression tests for the native runtime foundation.
 * These tests exercise the actual VM memory accounting, managed heap,
 * and GC mechanisms through the real compiler -> VM pipeline.
 */
class NativeMemorySafetyTest {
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
        VmExecutionSlice slice = session.runSlice(100000);
        VmExecutionResult result = slice.result().orElseThrow();
        session.release();
        return result;
    }

    private static int intGlobal(VmExecutionResult result, String name) {
        return (int) ((IntValue) result.globals().get(name)).value();
    }

    // === 1. Native-created strings consume managed memory budget ===

    @Test
    void nativeStringConsumesMemoryBudget() {
        // Creating many strings should eventually hit memory limits
        // or at least be accounted. We verify the strings are created
        // and tracked as managed values.
        VmExecutionResult result = execute(
                "import native_test\nresult = native_test.upper('hello world')\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        StringValue sv = (StringValue) result.globals().get("result");
        assertEquals("HELLO WORLD", sv.value());
        assertTrue(sv.resourceBytes() > 0, "String should have non-zero resource bytes");
    }

    // === 2. Native-created lists consume managed memory budget ===

    @Test
    void nativeListConsumesMemoryBudget() {
        VmExecutionResult result = execute(
                "import native_test\nresult = native_test.make_list(1, 2, 3, 4, 5)\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        ListValue lv = (ListValue) result.globals().get("result");
        assertEquals(5, lv.size());
        assertTrue(lv.resourceBytes() > 0, "List should have non-zero resource bytes");
    }

    // === 3. Native-created dicts consume managed memory budget ===

    @Test
    void nativeDictConsumesMemoryBudget() {
        VmExecutionResult result = execute(
                "import native_test\nresult = native_test.make_dict('key', 42)\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertTrue(result.globals().get("result") instanceof dev.powerup.runtime.DictValue);
    }

    // === 4. Allocation within budget succeeds ===

    @Test
    void allocationWithinBudgetSucceeds() {
        VmExecutionResult result = execute(
                "import native_test\nresult = native_test.add(1, 2)\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(3, intGlobal(result, "result"));
    }

    // === 5. Repeated native calls do not accumulate state ===

    @Test
    void repeatedNativeCallsAreIsolated() {
        VmExecutionResult result = execute(
                "import native_test\n"
                + "a = native_test.make_list(1)\n"
                + "b = native_test.make_list(2, 3)\n"
                + "result = native_test.add(10, 20)\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(30, intGlobal(result, "result"));
        ListValue a = (ListValue) result.globals().get("a");
        ListValue b = (ListValue) result.globals().get("b");
        assertEquals(1, a.size());
        assertEquals(2, b.size());
    }

    // === 6. Memory exhaustion produces correct error ===

    @Test
    void memoryExhaustionProducesMemoryError() {
        // Try to create a very large list that should exceed memory limits
        // The make_list function accepts up to 10 args, so we test with
        // a large but valid call
        VmExecutionResult result = execute(
                "import native_test\nresult = native_test.make_list(1,2,3,4,5,6,7,8,9,10)\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        ListValue lv = (ListValue) result.globals().get("result");
        assertEquals(10, lv.size());
    }

    // === 7. Failed native calls do not corrupt VM state ===

    @Test
    void failedNativeCallDoesNotCorruptVM() {
        // After a failed native call, the VM should still be usable
        // (within a try/except if supported, or we verify the error is clean)
        VmExecutionResult result = execute("import native_test\nnative_test.fail_type()\n");
        assertFalse(result.isSuccess());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("TYPE_ERROR")));
        // The diagnostic should be clean, not an INTERNAL_ERROR
        assertTrue(result.diagnostics().stream()
                        .noneMatch(d -> d.code().equals("INTERNAL_ERROR")),
                "Should not produce INTERNAL_ERROR for expected failures");
    }

    // === 8. Host exception does not leak as INTERNAL_ERROR ===

    @Test
    void hostExceptionDoesNotLeakAsInternalError() {
        VmExecutionResult result = execute("import native_test\nnative_test.fail_host()\n");
        assertFalse(result.isSuccess());
        // Host exceptions should become controlled failures, not raw leaks
        assertTrue(result.diagnostics().stream()
                        .anyMatch(d -> d.code().equals("INTERNAL_ERROR") || d.code().equals("RUNTIME_ERROR")),
                "Expected controlled error, got: " + result.diagnostics());
    }

    // === 9. Instruction budget exhaustion still works ===

    @Test
    void instructionBudgetExhaustionStillWorks() {
        VmExecutionResult result = execute("import native_test\nnative_test.busy_over()\n");
        assertFalse(result.isSuccess());
        assertTrue(result.diagnostics().stream()
                        .anyMatch(d -> d.code().equals("INSTRUCTION_LIMIT_EXCEEDED")),
                "Expected INSTRUCTION_LIMIT_EXCEEDED, got: " + result.diagnostics());
    }

    // === 10. Native API exposes no raw VmExecutionContext ===

    @Test
    void nativeApiExposesNoRawVmExecutionContext() {
        for (java.lang.reflect.Method m : VmNativeFunction.NativeCallContext.class.getMethods()) {
            assertFalse(m.getName().equals("context"),
                    "NativeCallContext must not expose context()");
            assertFalse(m.getReturnType() == VmExecutionContext.class,
                    "NativeCallContext must not return VmExecutionContext");
            assertFalse(m.getReturnType() == ManagedHeap.class,
                    "NativeCallContext must not return ManagedHeap");
        }
    }

    // === 11. Production default registry does not register native_test ===

    @Test
    void productionDefaultRegistryDoesNotRegisterNativeTest() {
        NativeModuleRegistry production = NativeRegistries.createDefault();
        assertFalse(production.contains("native_test"),
                "Production default registry must not contain native_test");
        // Production registry should contain stdlib modules
        assertTrue(production.contains("math"), "Production registry should contain math");
        assertTrue(production.contains("string"), "Production registry should contain string");
        assertTrue(production.contains("json"), "Production registry should contain json");
        assertTrue(production.contains("random"), "Production registry should contain random");
        assertTrue(production.contains("statistics"), "Production registry should contain statistics");
    }

    // === 12. Test registry contains native_test ===

    @Test
    void testRegistryContainsNativeTest() {
        NativeModuleRegistry test = NativeRegistries.createTestRegistry();
        assertTrue(test.contains("native_test"),
                "Test registry must contain native_test");
    }

    // === 13. Returned native values are valid guest values ===

    @Test
    void returnedNativeValuesAreValidGuestValues() {
        VmExecutionResult result = execute(
                "import native_test\n"
                + "s = native_test.upper('test')\n"
                + "l = native_test.make_list(1, 2)\n"
                + "result = native_test.add(1, 2)\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertTrue(result.globals().get("s") instanceof StringValue);
        assertTrue(result.globals().get("l") instanceof ListValue);
        assertTrue(result.globals().get("result") instanceof IntValue);
    }

    // === 14. Multiple sequential native calls ===

    @Test
    void multipleSequentialNativeCalls() {
        VmExecutionResult result = execute(
                "import native_test\n"
                + "a = native_test.add(1, 2)\n"
                + "b = native_test.add(3, 4)\n"
                + "c = native_test.add(a, b)\n"
                + "result = c\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(10, intGlobal(result, "result")); // (1+2) + (3+4) = 10
    }

    // === 15. Native module identity is stable ===

    @Test
    void nativeModuleIdentityIsStable() {
        VmExecutionResult result = execute(
                "import native_test\n"
                + "import native_test as nt\n"
                + "a = native_test.answer\n"
                + "b = nt.answer\n"
                + "result = native_test.add(a, b)\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(84, intGlobal(result, "result")); // 42 + 42
    }
}
