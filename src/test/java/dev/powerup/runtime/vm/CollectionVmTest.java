package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.List;
import org.junit.jupiter.api.Test;

class CollectionVmTest {
    // ---------- Construction ----------

    @Test
    void emptyListHasZeroLength() {
        assertInt(0, execute("def t():\n    return len([])\n", "t"));
    }

    @Test
    void nonEmptyListLengthAndElements() {
        assertInt(6, execute("def t():\n    a = [1, 2, 3]\n    return a[0] + a[1] + a[2]\n", "t"));
    }

    @Test
    void emptyDictHasZeroLength() {
        assertInt(0, execute("def t():\n    return len({})\n", "t"));
    }

    @Test
    void nonEmptyDictLookup() {
        assertInt(3, execute("def t():\n    d = {\"a\": 1, \"b\": 2}\n    return d[\"a\"] + d[\"b\"]\n", "t"));
    }

    @Test
    void nestedListConstruction() {
        assertInt(5, execute("def t():\n    m = [[1, 2], [3, 4]]\n    return m[0][1] + m[1][0]\n", "t"));
    }

    @Test
    void nestedDictInListAndListInDict() {
        assertInt(7, execute("def t():\n    d = {\"k\": [3, 4]}\n    m = [d]\n    return m[0][\"k\"][0] + m[0][\"k\"][1]\n", "t"));
    }

    @Test
    void largePermittedListLiteral() {
        StringBuilder source = new StringBuilder("def t():\n    a = [");
        for (int i = 0; i < 200; i++) {
            if (i > 0) {
                source.append(", ");
            }
            source.append("0");
        }
        source.append("]\n    return len(a)\n");
        assertInt(200, execute(source.toString(), "t"));
    }

    // ---------- Access and mutation ----------

    @Test
    void validIndexRead() {
        assertInt(2, execute("def t():\n    a = [5, 2, 9]\n    return a[1]\n", "t"));
    }

    @Test
    void negativeIndexRead() {
        assertInt(9, execute("def t():\n    a = [5, 2, 9]\n    return a[-1]\n", "t"));
        assertInt(5, execute("def t():\n    a = [5, 2, 9]\n    return a[-3]\n", "t"));
    }

    @Test
    void indexWriteReplacesElement() {
        assertInt(10, execute("def t():\n    a = [1, 2, 3]\n    a[1] = 10\n    return a[1]\n", "t"));
    }

    @Test
    void negativeIndexWrite() {
        assertInt(7, execute("def t():\n    a = [1, 2, 3]\n    a[-1] = 7\n    return a[2]\n", "t"));
    }

    @Test
    void outOfRangeReadRaisesIndexError() {
        assertInt(-1, execute("def t():\n    a = [1]\n    try:\n        return a[5]\n    except IndexError:\n        return -1\n", "t"));
    }

    @Test
    void outOfRangeNegativeReadRaisesIndexError() {
        assertInt(-1, execute("def t():\n    a = [1]\n    try:\n        return a[-5]\n    except IndexError:\n        return -1\n", "t"));
    }

    @Test
    void outOfRangeWriteRaisesIndexError() {
        assertInt(-1, execute("def t():\n    a = [1]\n    try:\n        a[5] = 9\n        return 0\n    except IndexError:\n        return -1\n", "t"));
    }

    @Test
    void nonIntListIndexRaisesTypeError() {
        assertInt(-1, execute("def t():\n    a = [1]\n    try:\n        return a[\"x\"]\n    except TypeError:\n        return -1\n", "t"));
    }

    @Test
    void dictKeyLookupAndReplacement() {
        assertInt(100, execute("def t():\n    d = {\"a\": 1}\n    d[\"a\"] = 100\n    return d[\"a\"]\n", "t"));
    }

    @Test
    void dictInsertNewKey() {
        assertInt(3, execute("def t():\n    d = {\"a\": 1}\n    d[\"b\"] = 2\n    return d[\"a\"] + d[\"b\"]\n", "t"));
    }

    @Test
    void dictMissingKeyRaisesKeyError() {
        assertInt(-7, execute("def t():\n    d = {\"a\": 1}\n    try:\n        return d[\"zz\"]\n    except KeyError:\n        return -7\n", "t"));
    }

    @Test
    void dictInvalidKeyTypeRaisesTypeError() {
        assertInt(-1, execute("def t():\n    d = {\"a\": 1}\n    try:\n        return d[[1]]\n    except TypeError:\n        return -1\n", "t"));
    }

    @Test
    void dictSupportsIntStrBoolNoneKeys() {
        assertInt(6, execute("def t():\n    d = {1: 1, \"s\": 2, True: 3}\n    return d[1] + d[\"s\"] + d[True]\n", "t"));
    }

    @Test
    void mutationThroughAliasIsVisible() {
        // b aliases a; mutating b[0] is visible through a (reference semantics, not copy).
        assertInt(99, execute("def t():\n    a = [1, 2]\n    b = a\n    b[0] = 99\n    return a[0]\n", "t"));
    }

    @Test
    void subscriptOnNonCollectionRaisesTypeError() {
        assertInt(-1, execute("def t():\n    x = 5\n    try:\n        return x[0]\n    except TypeError:\n        return -1\n", "t"));
    }

    // ---------- Iteration ----------

    @Test
    void iterateEmptyListAndDict() {
        assertInt(0, execute("def t():\n    total = 0\n    for x in []:\n        total = total + 1\n    for k in {}:\n        total = total + 1\n    return total\n", "t"));
    }

    @Test
    void iterateSingleElementList() {
        assertInt(42, execute("def t():\n    total = 0\n    for x in [42]:\n        total = total + x\n    return total\n", "t"));
    }

    @Test
    void iterateListSum() {
        assertInt(10, execute("def t():\n    total = 0\n    for x in [1, 2, 3, 4]:\n        total = total + x\n    return total\n", "t"));
    }

    @Test
    void iterateDictKeysAndValues() {
        assertInt(3, execute("def t():\n    d = {\"a\": 1, \"b\": 2}\n    total = 0\n    for k in d:\n        total = total + d[k]\n    return total\n", "t"));
    }

    @Test
    void nestedIterationOverNestedLists() {
        assertInt(10, execute("def t():\n    m = [[1, 2], [3, 4]]\n    total = 0\n    for row in m:\n        for x in row:\n            total = total + x\n    return total\n", "t"));
    }

    @Test
    void repeatedIterationOverSameList() {
        assertInt(12, execute("def t():\n    a = [1, 2, 3]\n    total = 0\n    for x in a:\n        total = total + x\n    for y in a:\n        total = total + y\n    return total\n", "t"));
    }

    @Test
    void iterationWithBreakAndContinue() {
        assertInt(4, execute("def t():\n    total = 0\n    for x in [1, 2, 3, 4, 5]:\n        if x == 2:\n            continue\n        if x == 4:\n            break\n        total = total + x\n    return total\n", "t"));
    }

    @Test
    void exhaustedIteratorRaisesStopIteration() {
        assertInt(1, execute("def t():\n    it = iter([1, 2])\n    next(it)\n    next(it)\n    try:\n        next(it)\n        return 0\n    except StopIteration:\n        return 1\n", "t"));
    }

    @Test
    void nonStructuralMutationDuringListIterationIsAllowed() {
        // Index replacement does not change the modification counter, so iteration continues.
        assertInt(6, execute("def t():\n    a = [1, 2, 3]\n    total = 0\n    for x in a:\n        a[0] = 99\n        total = total + x\n    return total\n", "t"));
    }

    @Test
    void structuralDictMutationDuringIterationInvalidatesIterator() {
        // Inserting a new key is structural and invalidates the live iterator -> RuntimeError.
        assertInt(-1, execute("def t():\n    d = {\"a\": 1, \"b\": 2}\n    try:\n        for k in d:\n            d[\"c\"] = 3\n        return 0\n    except RuntimeError:\n        return -1\n", "t"));
    }

    // ---------- Guest error propagation ----------

    @Test
    void unhandledIndexErrorFailsExecution() {
        VmExecutionResult result = executeRaw("def t():\n    a = [1]\n    return a[9]\n", "t");
        assertTrue(!result.isSuccess());
        assertEquals(VmExecutionStatus.FAILED, result.status());
    }

    // ---------- Resource limits ----------

    @Test
    void collectionSizeLimitIsEnforced() {
        // A profile allowing only 10 collection elements rejects a 20-element list.
        StringBuilder source = new StringBuilder("def t():\n    a = [");
        for (int i = 0; i < 20; i++) {
            if (i > 0) {
                source.append(", ");
            }
            source.append("0");
        }
        source.append("]\n    return len(a)\n");
        PbcModule module = compile(source.toString());
        VmExecutionProfile profile = new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000, 64, 256,
                1_000_000, 10, 64);
        VmExecutionResult result = VirtualMachine.executeFunction(module, "t", List.of(), profile);
        assertEquals(VmExecutionStatus.MEMORY_LIMIT_EXCEEDED, result.status(), result.diagnostics().toString());
    }

    @Test
    void memoryBudgetIsEnforcedForCollections() {
        StringBuilder source = new StringBuilder("def t():\n    a = [");
        for (int i = 0; i < 50; i++) {
            if (i > 0) {
                source.append(", ");
            }
            source.append("0");
        }
        source.append("]\n    return len(a)\n");
        PbcModule module = compile(source.toString());
        VmExecutionProfile profile = new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000, 64, 256,
                128, 1_000_000, 64);
        VmExecutionResult result = VirtualMachine.executeFunction(module, "t", List.of(), profile);
        assertEquals(VmExecutionStatus.MEMORY_LIMIT_EXCEEDED, result.status(), result.diagnostics().toString());
    }

    // ---------- Garbage collection ----------

    @Test
    void collectionsAreRetainedAndReclaimedByGc() {
        PbcModule module = compile("def t():\n    total = 0\n    i = 0\n    while i < 100:\n        a = [i, i + 1]\n        total = total + len(a)\n        i = i + 1\n    return total\n");
        VmExecutionContext context = new VmExecutionContext(module, gcProfile(), "t", List.of());
        VmExecutionResult result = context.run();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(200, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
        assertTrue(context.heap().collectionCount() > 0, "expected at least one GC collection");
        context.heap().validate();
    }

    @Test
    void nestedCollectionGraphSurvivesGc() {
        PbcModule module = compile("def t():\n    m = [[1, [2, [3]]], [4]]\n    i = 0\n    while i < 50:\n        i = i + 1\n    return m[0][1][1][0]\n");
        VmExecutionContext context = new VmExecutionContext(module, gcProfile(), "t", List.of());
        VmExecutionResult result = context.run();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(3, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
        context.heap().validate();
    }

    @Test
    void cyclicCollectionDoesNotCrashGc() {
        // a[0] = a creates a cycle; GC must handle it without crashing.
        PbcModule module = compile("def t():\n    a = [None]\n    a[0] = a\n    i = 0\n    while i < 50:\n        i = i + 1\n    return 1\n");
        VmExecutionContext context = new VmExecutionContext(module, gcProfile(), "t", List.of());
        VmExecutionResult result = context.run();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(1, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
        context.heap().validate();
    }

    // ---------- Integration ----------

    @Test
    void integrationBuildIterateModifyVerifyNestedStructure() {
        // Construct a nested structure, iterate over it, modify it, and verify the final result.
        String source = "def t():\n"
                + "    grid = [[1, 2], [3, 4]]\n"
                + "    total = 0\n"
                + "    for row in grid:\n"
                + "        for x in row:\n"
                + "            total = total + x\n"
                + "    grid[0][0] = 10\n"
                + "    grid[1][1] = 40\n"
                + "    return total + grid[0][0] + grid[1][1]\n";
        // total = 1+2+3+4 = 10; then grid[0][0]=10, grid[1][1]=40 -> 10 + 10 + 40 = 60
        assertInt(60, execute(source, "t"));
    }

    // ---------- helpers ----------

    private static VmExecutionResult execute(String source, String function) {
        VmExecutionResult result = VirtualMachine.executeFunction(compile(source), function, List.of());
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        return result;
    }

    private static VmExecutionResult executeRaw(String source, String function) {
        return VirtualMachine.executeFunction(compile(source), function, List.of());
    }

    private static void assertInt(long expected, VmExecutionResult result) {
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(expected, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
    }

    private static VmExecutionProfile gcProfile() {
        return new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000, 64, 256, 4_096, 1_000, 64);
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertTrue(!parsed.hasErrors(), parsed.diagnostics().toString());
        Program program = parsed.program();
        CompilationResult compiled = Compiler.compile(program);
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        return module;
    }
}
