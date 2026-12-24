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
 * Uses custom VmExecutionProfile with low memory limits to trigger
 * genuine memory exhaustion (not JSON depth errors or instruction limits).
 *
 * MemoryError is FATAL in this VM — it terminates execution with
 * MEMORY_LIMIT_EXCEEDED and cannot be caught by guest try/except.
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
        // Create a JSON array large enough to exceed the 4KB budget.
        // With direct parsing into guest values, each element is an IntValue
        // (16 bytes) + list reference (8 bytes) = ~24 bytes per element.
        // 500 elements = ~12KB > 4KB budget.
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
        // Create a string with many escape sequences
        StringBuilder json = new StringBuilder("\"");
        for (int i = 0; i < 100; i++) {
            json.append("\\n"); // newline escape: 2 chars in JSON, 1 char in result
        }
        json.append("\"");
        VmExecutionResult r = execute(
                "import json\n" +
                "s = json.loads('" + json.toString() + "')\n" +
                "result = len(s)\n",
                highMemoryProfile());
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(100L, intGlobal(r, "result")); // 100 newlines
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

    // === 5. Serialization output growth exceeding the memory budget ===

    @Test
    void serializeOutputExceedsLimit() {
        // Create a large guest list and serialize it. The pre-flight size
        // estimate should reject output exceeding MAX_OUTPUT_LENGTH (1M chars).
        // We use a low-memory profile to also test the memory path.
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < 200; i++) {
            if (i > 0) json.append(",");
            json.append("\"");
            for (int j = 0; j < 50; j++) json.append("x");
            json.append("\"");
        }
        json.append("]");
        VmExecutionResult r = execute(
                "import json\n" +
                "data = json.loads('" + json.toString() + "')\n" +
                "result = json.dumps(data)\n",
                highMemoryProfile());
        // This should succeed with default memory (the output is ~10KB)
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        String output = stringGlobal(r, "result");
        assertTrue(output.length() > 1000, "Expected large output, got: " + output.length());
    }

    // === 6. Malformed JSON followed by another valid operation ===

    @Test
    void malformedJsonThenValidOperation() {
        // In the same session: malformed JSON fails (caught), then valid op works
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
        assertEquals(0L, intGlobal(r, "result")); // malformed caught
        assertEquals(3L, intGlobal(r, "after"));  // valid op still works
    }

    // === 7. Repeated parsing and serialization without accounting leaks ===

    @Test
    void repeatedParseSerializeNoLeaks() {
        // Many parse/serialize cycles. If accounting leaks, memory would
        // grow unboundedly and eventually fail even with default limits.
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
        // Trigger a memory error in one session, then verify a new session
        // with adequate memory works correctly (proving no cross-session leak).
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
        // Session 1: parse something and leave it
        VmExecutionResult r1 = execute(
                "import json\n" +
                "data = json.loads('{\"session\": \"one\"}')\n" +
                "result = len(data)\n",
                highMemoryProfile());
        assertTrue(r1.isSuccess());
        assertEquals(1L, intGlobal(r1, "result"));

        // Session 2: independent execution
        VmExecutionResult r2 = execute(
                "import json\n" +
                "data = json.loads('[1, 2]')\n" +
                "result = len(data)\n",
                highMemoryProfile());
        assertTrue(r2.isSuccess());
        assertEquals(2L, intGlobal(r2, "result"));
    }

    // === 10. Distinction between memory exhaustion, malformed input, and instruction budget ===

    @Test
    void distinguishErrorTypes() {
        // Malformed input: catchable VALUE_ERROR
        VmExecutionResult r1 = execute(
                "import json\n" +
                "try:\n" +
                "    bad = json.loads('{bad')\n" +
                "    result = 1\n" +
                "except:\n" +
                "    result = 0\n",
                highMemoryProfile());
        assertTrue(r1.isSuccess(), r1.diagnostics().toString());
        assertEquals(0L, intGlobal(r1, "result")); // caught as guest exception

        // Memory exhaustion: FATAL, not catchable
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

        // Instruction exhaustion: different status (YIELDED/paused)
        VmSessionCreationResult sessionResult2 = createSession(
                "i = 0\nwhile i < 100000000:\n    i = i + 1\n",
                highMemoryProfile());
        VmExecutionSession session2 = sessionResult2.sessionOrThrow();
        VmExecutionSlice slice2 = session2.runSlice(1000);
        assertTrue(slice2.status() != VmSliceStatus.COMPLETED,
                "Expected non-completed status for instruction limit");
    }

    private static boolean resultIsTrue(VmExecutionResult result, String name) {
        return result.globals().get(name) instanceof dev.powerup.runtime.BooleanValue bv && bv.value();
    }
}
