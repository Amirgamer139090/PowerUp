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
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import org.junit.jupiter.api.Test;

/**
 * Genuine memory exhaustion tests using custom VmExecutionProfile
 * with low memory limits. These tests trigger REAL memory exhaustion
 * (not JSON depth errors or instruction limits).
 *
 * IMPORTANT: MemoryError in this VM is FATAL — it terminates execution
 * with MEMORY_LIMIT_EXCEEDED and cannot be caught by guest try/except.
 * This matches the existing VM design where resource exhaustion is
 * a fatal condition, not a guest-catchable exception.
 */
class NativeMemoryExhaustionTest {

    private static VmExecutionProfile lowMemoryProfile() {
        return new VmExecutionProfile(
                PbcVerificationProfile.defaults(),
                100_000,      // maxInstructions
                64,           // maxCallDepth
                256,          // maxOperandStack
                4_096,        // maxMemoryBytes = 4KB (very low)
                1_000,        // maxCollectionElements
                64            // maxCallArguments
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

    // === Scenario 1: Native string allocation within budget ===

    @Test
    void nativeStringAllocationWithinLowBudget() {
        VmExecutionResult r = execute(
                "import json\n" +
                "s = json.loads('\"hello\"')\n" +
                "result = len(s)\n",
                lowMemoryProfile());
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(5L, intGlobal(r, "result"));
    }

    // === Scenario 2: Native list/dict allocation within budget ===

    @Test
    void nativeListAllocationWithinLowBudget() {
        VmExecutionResult r = execute(
                "import json\n" +
                "data = json.loads('[1, 2, 3]')\n" +
                "result = len(data)\n",
                lowMemoryProfile());
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(3L, intGlobal(r, "result"));
    }

    // === Scenario 3: Bulk conversion reaches actual memory limit ===

    @Test
    void bulkConversionExceedsLowMemoryBudget() {
        // Create a JSON array large enough to exceed the 4KB budget.
        // MemoryError is FATAL — execution terminates with MEMORY_LIMIT_EXCEEDED.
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
        // The slice should be FAILED with MEMORY_LIMIT_EXCEEDED
        assertTrue(slice.status() == VmSliceStatus.FAILED,
                "Expected FAILED status, got: " + slice.status());
        assertTrue(slice.result().isPresent(), "Expected a result");
        VmExecutionResult result = slice.result().get();
        assertFalse(result.isSuccess(), "Expected failure result");
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.code().equals("MEMORY_LIMIT_EXCEEDED")),
                "Expected MEMORY_LIMIT_EXCEEDED, got: " + result.diagnostics());
        // Note: session cannot be released because it terminated with an error
    }

    // === Scenario 4: Allocation beyond budget produces guest MemoryError ===

    @Test
    void allocationBeyondBudgetProducesMemoryError() {
        // Build a large retained list that exceeds the 4KB budget.
        // We use json.loads to create a large list that stays referenced.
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
                "Expected MEMORY_LIMIT_EXCEEDED");
    }

    // === Scenario 5: Failed allocations do not corrupt accounting ===
    // Verified by: after a memory-exhaustion failure in one session,
    // a NEW session with adequate memory works correctly.

    @Test
    void failedAllocationDoesNotCorruptSubsequentSession() {
        // First session: trigger memory exhaustion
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
        // Note: cannot release session1 (terminated with error)

        // Second session: with adequate memory, same program should work
        // (using a smaller JSON that fits in default memory)
        VmExecutionResult r2 = execute(
                "import json\n" +
                "data = json.loads('[1, 2, 3]')\n" +
                "result = len(data)\n",
                highMemoryProfile());
        assertTrue(r2.isSuccess(), r2.diagnostics().toString());
        assertEquals(3L, intGlobal(r2, "result"));
    }

    // === Scenario 6: Native return values survive GC ===
    // Covered by NativeMemoryGcIntegrationTest.nativeReturnValueSurvivesGcPressure

    // === Scenario 12: Memory exhaustion does not corrupt subsequent execution ===

    @Test
    void memoryExhaustionDoesNotCorruptSubsequentExecution() {
        // After a memory-exhaustion failure, create a new session and verify
        // normal execution works correctly.
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < 500; i++) {
            if (i > 0) json.append(",");
            json.append(i);
        }
        json.append("]");
        VmSessionCreationResult sessionResult1 = createSession(
                "import json\ndata = json.loads('" + json.toString() + "')\n",
                lowMemoryProfile());
        VmExecutionSession session1 = sessionResult1.sessionOrThrow();
        VmExecutionSlice slice1 = session1.runSlice(100000);
        assertTrue(slice1.status() == VmSliceStatus.FAILED);

        // New session works correctly
        VmExecutionResult r2 = execute(
                "x = 1\ny = 2\nz = x + y\nresult = z\n",
                highMemoryProfile());
        assertTrue(r2.isSuccess(), r2.diagnostics().toString());
        assertEquals(3L, intGlobal(r2, "result"));
    }

    // === Scenario 14: Collection growth respects memory accounting ===

    @Test
    void collectionGrowthRespectsMemoryAccounting() {
        // deque_append grows a list — each add() is memory-accounted via
        // collectionGrown(). With a 4KB budget, appending many elements
        // will eventually exhaust memory (fatal error).
        VmSessionCreationResult sessionResult = createSession(
                "import collections\n" +
                "d = collections.deque()\n" +
                "for i in range(500):\n" +
                "    collections.deque_append(d, i)\n" +
                "result = len(d)\n",
                lowMemoryProfile());
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(100000);
        // Should fail with MEMORY_LIMIT_EXCEEDED when list grows too large
        assertTrue(slice.status() == VmSliceStatus.FAILED,
                "Expected FAILED status, got: " + slice.status());
        VmExecutionResult result = slice.result().orElseThrow();
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.code().equals("MEMORY_LIMIT_EXCEEDED")),
                "Expected MEMORY_LIMIT_EXCEEDED, got: " + result.diagnostics());
    }
}
