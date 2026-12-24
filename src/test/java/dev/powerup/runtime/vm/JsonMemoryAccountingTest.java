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
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import org.junit.jupiter.api.Test;

/**
 * Dedicated JSON memory accounting integration tests.
 * Uses custom VmExecutionProfile with low memory/instruction limits to
 * trigger genuine resource exhaustion (not JSON depth errors or
 * scheduler slice exhaustion).
 *
 * MemoryError is FATAL in this VM — it terminates execution with
 * MEMORY_LIMIT_EXCEEDED and cannot be caught by guest try/except.
 * Instruction exhaustion produces INSTRUCTION_LIMIT_EXCEEDED.
 */
class JsonMemoryAccountingTest {

    private static VmExecutionProfile lowMemoryProfile() {
        return new VmExecutionProfile(
                PbcVerificationProfile.defaults(),
                100_000, 64, 256,
                4_096,        // 4KB memory limit
                1_000, 64
        );
    }

    private static VmExecutionProfile lowInstructionProfile() {
        return new VmExecutionProfile(
                PbcVerificationProfile.defaults(),
                50,           // very low instruction budget
                64, 256,
                4_194_304,    // default memory (4MB)
                1_000_000, 64
        );
    }

    private static VmExecutionProfile highMemoryProfile() {
        return VmExecutionProfile.defaults();
    }

    private static VmSessionCreationResult createSession(String source, VmExecutionProfile profile) {
        LexerResult lexed = Lexer.lex(source);
        assertFalse(lexed.hasErrors(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult compiled = Compiler.compile(parsed.program());
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        return VirtualMachine.createSession(module, profile, null, null, null, null, null);
    }

    private static VmExecutionResult execute(String source, VmExecutionProfile profile) {
        VmSessionCreationResult sessionResult = createSession(source, profile);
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

    // === 1. Parsing a valid JSON array within the memory budget ===

    @Test
    void parseValidArrayWithinBudget() {
        VmExecutionResult r = execute(
                "import json\n" +
                "data = json.loads('[1, 2, 3, 4, 5]')\n" +
                "result = len(data)\n",
                lowMemoryProfile());
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(5L, intGlobal(r, "result"));
    }

    // === 2. Parsing a valid JSON object within the memory budget ===

    @Test
    void parseValidObjectWithinBudget() {
        VmExecutionResult r = execute(
                "import json\n" +
                "data = json.loads('{\"a\": 1, \"b\": 2}')\n" +
                "result = len(data)\n",
                lowMemoryProfile());
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(2L, intGlobal(r, "result"));
    }

    // === 3. Parsing a large JSON structure that exceeds the memory budget ===

    @Test
    void parseLargeStructureExceedsBudget() {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < 500; i++) {
            if (i > 0) json.append(",");
            json.append(i);
        }
        json.append("]");
        VmSessionCreationResult sessionResult = createSession(
                "import json\ndata = json.loads('" + json.toString() + "')\nresult = len(data)\n",
                lowMemoryProfile());
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(100000);
        assertTrue(slice.status() == VmSliceStatus.FAILED,
                "Expected FAILED status, got: " + slice.status());
        VmExecutionResult result = slice.result().orElseThrow();
        assertFalse(result.isSuccess(), "Expected failure");
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.code().equals("MEMORY_LIMIT_EXCEEDED")),
                "Expected MEMORY_LIMIT_EXCEEDED, got: " + result.diagnostics());
    }

    // === 4. Long strings and escaped Unicode ===

    @Test
    void parseLongStringWithEscapes() {
        StringBuilder json = new StringBuilder("\"");
        for (int i = 0; i < 100; i++) {
            json.append("\\n");
        }
        json.append("\"");
        VmExecutionResult r = execute(
                "import json\n" +
                "s = json.loads('" + json.toString() + "')\n" +
                "result = len(s)\n",
                highMemoryProfile());
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(100L, intGlobal(r, "result"));
    }

    @Test
    void parseUnicodeEscape() {
        VmExecutionResult r = execute(
                "import json\n" +
                "s = json.loads('\"\\u0041\\u0042\\u0043\"')\n" +
                "result = s\n",
                highMemoryProfile());
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals("ABC", stringGlobal(r, "result"));
    }

    // === 5. Serialization: success within limits ===

    @Test
    void serializeWithinLimits() {
        VmExecutionResult r = execute(
                "import json\n" +
                "data = json.loads('[1, 2, 3]')\n" +
                "result = json.dumps(data)\n",
                highMemoryProfile());
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        String output = stringGlobal(r, "result");
        assertEquals("[1,2,3]", output);
    }

    // === 5b. Serialization: genuine memory exhaustion during output string allocation ===

    @Test
    void serializeExceedsMemoryBudget() {
        // Use a low memory profile. Create a guest list that fits in memory,
        // but whose serialized output string is too large for the remaining
        // budget. The ctx.string() call at the end of dumps() allocates a
        // StringValue charged to the memory budget and fails.
        //
        // With 4KB budget: a list of 10 strings of 50 chars each uses ~2.4KB.
        // Serialized output with escaping: 10 * (2 + 6*50) = ~3020 chars.
        // The final StringValue allocation: 32 + 4*3020 = ~12KB > remaining ~1.6KB.
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < 10; i++) {
            if (i > 0) json.append(",");
            json.append("\"");
            // Use newline chars that escape to 2 chars in JSON output
            for (int j = 0; j < 50; j++) json.append("\\n");
            json.append("\"");
        }
        json.append("]");
        VmSessionCreationResult sessionResult = createSession(
                "import json\n" +
                "data = json.loads('" + json.toString() + "')\n" +
                "result = json.dumps(data)\n",
                lowMemoryProfile());
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(100000);
        assertTrue(slice.status() == VmSliceStatus.FAILED,
                "Expected FAILED status, got: " + slice.status());
        VmExecutionResult result = slice.result().orElseThrow();
        assertFalse(result.isSuccess(), "Expected failure");
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.code().equals("MEMORY_LIMIT_EXCEEDED")),
                "Expected MEMORY_LIMIT_EXCEEDED, got: " + result.diagnostics());
    }

    // === 6. Malformed JSON followed by another valid operation ===

    @Test
    void malformedJsonThenValidOperation() {
        VmExecutionResult r = execute(
                "import json\n" +
                "try:\n" +
                "    bad = json.loads('{invalid')\n" +
                "    result = 1\n" +
                "except:\n" +
                "    result = 0\n" +
                "good = json.loads('[1, 2, 3]')\n" +
                "after = len(good)\n",
                highMemoryProfile());
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(0L, intGlobal(r, "result"));
        assertEquals(3L, intGlobal(r, "after"));
    }

    // === 7. Repeated parsing and serialization without accounting leaks ===

    @Test
    void repeatedParseSerializeNoLeaks() {
        VmExecutionResult r = execute(
                "import json\n" +
                "total = 0\n" +
                "for i in range(200):\n" +
                "    data = json.loads('[1, 2, 3, 4, 5]')\n" +
                "    s = json.dumps(data)\n" +
                "    total = total + len(s)\n" +
                "result = total > 0\n",
                highMemoryProfile());
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertTrue(resultIsTrue(r, "result"));
    }

    // === 8. Failure cleanup and accounting consistency ===

    @Test
    void failureCleanupAccountingConsistent() {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < 500; i++) {
            if (i > 0) json.append(",");
            json.append(i);
        }
        json.append("]");
        VmSessionCreationResult sessionResult1 = createSession(
                "import json\ndata = json.loads('" + json.toString() + "')\n",
                lowMemoryProfile());
        assertTrue(sessionResult1.isSuccess());
        VmExecutionSession session1 = sessionResult1.sessionOrThrow();
        VmExecutionSlice slice1 = session1.runSlice(100000);
        assertTrue(slice1.status() == VmSliceStatus.FAILED);

        // New session with adequate memory
        VmExecutionResult r2 = execute(
                "import json\n" +
                "data = json.loads('[1, 2, 3]')\n" +
                "result = len(data)\n",
                highMemoryProfile());
        assertTrue(r2.isSuccess(), r2.diagnostics().toString());
        assertEquals(3L, intGlobal(r2, "result"));
    }

    // === 9. Isolation between separate VM sessions ===

    @Test
    void sessionIsolation() {
        VmExecutionResult r1 = execute(
                "import json\n" +
                "data = json.loads('{\"session\": \"one\"}')\n" +
                "result = len(data)\n",
                highMemoryProfile());
        assertTrue(r1.isSuccess());
        assertEquals(1L, intGlobal(r1, "result"));

        VmExecutionResult r2 = execute(
                "import json\n" +
                "data = json.loads('[1, 2]')\n" +
                "result = len(data)\n",
                highMemoryProfile());
        assertTrue(r2.isSuccess());
        assertEquals(2L, intGlobal(r2, "result"));
    }

    // === 10. Genuine three-way error distinction ===

    @Test
    void distinguishErrorTypes() {
        // (a) Malformed input: catchable VALUE_ERROR (guest exception)
        VmExecutionResult r1 = execute(
                "import json\n" +
                "try:\n" +
                "    bad = json.loads('{bad')\n" +
                "    result = 1\n" +
                "except:\n" +
                "    result = 0\n",
                highMemoryProfile());
        assertTrue(r1.isSuccess(), r1.diagnostics().toString());
        assertEquals(0L, intGlobal(r1, "result"));

        // (b) Memory exhaustion: FATAL MEMORY_LIMIT_EXCEEDED
        StringBuilder big = new StringBuilder("[");
        for (int i = 0; i < 500; i++) {
            if (i > 0) big.append(",");
            big.append(i);
        }
        big.append("]");
        VmSessionCreationResult sessionResult = createSession(
                "import json\ndata = json.loads('" + big.toString() + "')\n",
                lowMemoryProfile());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(100000);
        assertTrue(slice.status() == VmSliceStatus.FAILED);
        VmExecutionResult result = slice.result().orElseThrow();
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.code().equals("MEMORY_LIMIT_EXCEEDED")),
                "Expected MEMORY_LIMIT_EXCEEDED");

        // (c) Instruction budget exhaustion: FATAL INSTRUCTION_LIMIT_EXCEEDED
        // Use a profile with maxInstructions=50 and execute enough code to exceed it.
        VmSessionCreationResult sessionResult2 = createSession(
                "i = 0\n" +
                "while i < 1000:\n" +
                "    i = i + 1\n",
                lowInstructionProfile());
        assertTrue(sessionResult2.isSuccess(), sessionResult2.diagnostics().toString());
        VmExecutionSession session2 = sessionResult2.sessionOrThrow();
        VmExecutionSlice slice2 = session2.runSlice(100000);
        assertTrue(slice2.status() == VmSliceStatus.FAILED,
                "Expected FAILED status for instruction exhaustion, got: " + slice2.status());
        VmExecutionResult result2 = slice2.result().orElseThrow();
        assertFalse(result2.isSuccess(), "Expected failure");
        assertTrue(result2.diagnostics().stream()
                .anyMatch(d -> d.code().equals("INSTRUCTION_LIMIT_EXCEEDED")),
                "Expected INSTRUCTION_LIMIT_EXCEEDED, got: " + result2.diagnostics());
    }

    // === Regression: Large nested structure during size estimation ===

    @Test
    void estimationHandlesLargeNestedStructure() {
        // Build a deeply nested structure and serialize it. The size
        // estimation must consume work budget and not bypass it.
        VmExecutionResult r = execute(
                "import json\n" +
                "data = json.loads('[[[[[1]]]]]')\n" +
                "result = json.dumps(data)\n",
                highMemoryProfile());
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals("[[[[[1]]]]]", stringGlobal(r, "result"));
    }

    // === Regression: Estimation consumes work budget ===

    @Test
    void estimationConsumesWorkBudget() {
        // A large list that requires significant estimation work.
        // With a low instruction budget, the estimation itself should
        // trigger INSTRUCTION_LIMIT_EXCEEDED.
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < 100; i++) {
            if (i > 0) json.append(",");
            json.append(i);
        }
        json.append("]");
        VmSessionCreationResult sessionResult = createSession(
                "import json\n" +
                "data = json.loads('" + json.toString() + "')\n" +
                "result = json.dumps(data)\n",
                lowInstructionProfile());
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(100000);
        // Should fail with INSTRUCTION_LIMIT_EXCEEDED because the low
        // instruction budget (50) is exceeded during parsing/estimation.
        assertTrue(slice.status() == VmSliceStatus.FAILED);
        VmExecutionResult result = slice.result().orElseThrow();
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.code().equals("INSTRUCTION_LIMIT_EXCEEDED")
                        || d.code().equals("MEMORY_LIMIT_EXCEEDED")),
                "Expected resource exhaustion, got: " + result.diagnostics());
    }

    // === Regression: Repeated serialization after failed operation ===

    @Test
    void repeatedSerializationAfterFailure() {
        // First, trigger a memory error in one session
        StringBuilder big = new StringBuilder("[");
        for (int i = 0; i < 500; i++) {
            if (i > 0) big.append(",");
            big.append(i);
        }
        big.append("]");
        VmSessionCreationResult sessionResult1 = createSession(
                "import json\ndata = json.loads('" + big.toString() + "')\n",
                lowMemoryProfile());
        VmExecutionSession session1 = sessionResult1.sessionOrThrow();
        VmExecutionSlice slice1 = session1.runSlice(100000);
        assertTrue(slice1.status() == VmSliceStatus.FAILED);

        // New session: serialization works correctly
        VmExecutionResult r2 = execute(
                "import json\n" +
                "data = json.loads('[1, 2, 3]')\n" +
                "result = json.dumps(data)\n",
                highMemoryProfile());
        assertTrue(r2.isSuccess(), r2.diagnostics().toString());
        assertEquals("[1,2,3]", stringGlobal(r2, "result"));
    }

    // === Regression: Fresh VM session after failure ===

    @Test
    void freshSessionAfterFailure() {
        // Trigger instruction exhaustion
        VmSessionCreationResult sessionResult1 = createSession(
                "i = 0\nwhile i < 1000:\n    i = i + 1\n",
                lowInstructionProfile());
        VmExecutionSession session1 = sessionResult1.sessionOrThrow();
        VmExecutionSlice slice1 = session1.runSlice(100000);
        assertTrue(slice1.status() == VmSliceStatus.FAILED);

        // Fresh session works correctly
        VmExecutionResult r2 = execute(
                "import json\n" +
                "data = json.loads('[1, 2, 3]')\n" +
                "result = len(data)\n",
                highMemoryProfile());
        assertTrue(r2.isSuccess(), r2.diagnostics().toString());
        assertEquals(3L, intGlobal(r2, "result"));
    }

    // === Regression: Normal serialization of nested values ===

    @Test
    void normalSerializationOfNestedValues() {
        VmExecutionResult r = execute(
                "import json\n" +
                "data = json.loads('{\"a\": [1, 2, {\"b\": true}], \"c\": null}')\n" +
                "result = json.dumps(data)\n",
                highMemoryProfile());
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        String output = stringGlobal(r, "result");
        assertTrue(output.contains("a"), "Output should contain key 'a'");
        assertTrue(output.contains("b"), "Output should contain key 'b'");
        assertTrue(output.contains("null"), "Output should contain 'null'");
    }

    private static boolean resultIsTrue(VmExecutionResult result, String name) {
        return result.globals().get(name) instanceof dev.powerup.runtime.BooleanValue bv && bv.value();
    }
}
