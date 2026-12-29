package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import org.junit.jupiter.api.Test;

class ComprehensionTest {
    private static VmExecutionResult execute(String source) {
        return execute(source, VmExecutionProfile.defaults());
    }

    private static VmExecutionResult execute(String source, VmExecutionProfile profile) {
        return executeModule(compileModule(source), profile);
    }

    private static PbcModule compileModule(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertFalse(lexed.hasErrors(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult compiled = Compiler.compile(parsed.program());
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        return module;
    }

    private static VmExecutionResult executeModule(PbcModule module, VmExecutionProfile profile) {
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(module, profile,
                null, null, null, null, null);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(100000);
        VmExecutionResult result = slice.result().orElseThrow();
        session.release();
        return result;
    }

    private static VmExecutionProfile profile(long instructions, long memory, long collections) {
        return new VmExecutionProfile(PbcVerificationProfile.defaults(), instructions, 64, 256,
                memory, collections, 64);
    }

    private static boolean parseHasErrors(String source) {
        LexerResult lexed = Lexer.lex(source);
        return lexed.hasErrors() || Parser.parse(lexed.tokens()).hasErrors();
    }

    private static ListValue listGlobal(VmExecutionResult result, String name) {
        return (ListValue) result.globals().get(name);
    }

    private static DictValue dictGlobal(VmExecutionResult result, String name) {
        return (DictValue) result.globals().get(name);
    }

    private static long intGlobal(VmExecutionResult result, String name) {
        return ((IntValue) result.globals().get(name)).value();
    }

    private static long intElement(ListValue list, int index) {
        return ((IntValue) list.get(index)).value();
    }

    private static long intDictValue(DictValue dict, long key) {
        for (var entry : dict.entries()) {
            if (((IntValue) entry.key()).value() == key) {
                return ((IntValue) entry.value()).value();
            }
        }
        throw new AssertionError("Missing dictionary key " + key);
    }

    private static void assertIntList(ListValue list, long... expected) {
        assertEquals(expected.length, list.size());
        for (int index = 0; index < expected.length; index++) {
            assertEquals(expected[index], intElement(list, index));
        }
    }

    @Test
    void basicListComprehension() {
        VmExecutionResult r = execute("squares = [x * x for x in range(5)]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        ListValue values = listGlobal(r, "squares");
        assertEquals(5, values.size());
        for (int index = 0; index < values.size(); index++) {
            assertEquals(index * index, intElement(values, index));
        }
    }

    @Test
    void filtersAndMultipleClausesPreserveOrder() {
        VmExecutionResult r = execute(
                "values = [x * 10 + y for x in range(2) for y in range(2)]\n" +
                "filtered = [x for x in range(8) if x % 2 == 0 if x > 2]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        ListValue values = listGlobal(r, "values");
        assertEquals(4, values.size());
        assertEquals(0, intElement(values, 0));
        assertEquals(1, intElement(values, 1));
        assertEquals(10, intElement(values, 2));
        assertEquals(11, intElement(values, 3));
        ListValue filtered = listGlobal(r, "filtered");
        assertEquals(2, filtered.size());
        assertEquals(4, intElement(filtered, 0));
        assertEquals(6, intElement(filtered, 1));
    }

    @Test
    void basicDictionaryComprehension() {
        VmExecutionResult r = execute("mapping = {x: x * x for x in range(4)}\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        DictValue mapping = dictGlobal(r, "mapping");
        assertEquals(4, mapping.size());
        for (int index = 0; index < 4; index++) {
            assertEquals(index * index, intDictValue(mapping, index));
        }
    }

    @Test
    void dictionaryClausesDestructureTargets() {
        VmExecutionResult r = execute(
                "pairs = [[1, 10], [2, 20]]\n" +
                "mapping = {key: value for key, value in pairs}\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        DictValue mapping = dictGlobal(r, "mapping");
        assertEquals(2, mapping.size());
        assertEquals(10, intDictValue(mapping, 1));
        assertEquals(20, intDictValue(mapping, 2));
    }

    @Test
    void comprehensionVariablesDoNotLeak() {
        VmExecutionResult r = execute(
                "x = 99\n" +
                "values = [x for x in range(3)]\n" +
                "after = x\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(3, listGlobal(r, "values").size());
        assertEquals(99, intGlobal(r, "after"));
    }

    @Test
    void outermostIterableUsesEnclosingScope() {
        VmExecutionResult r = execute(
                "x = [3, 4]\n" +
                "values = [x for x in x]\n" +
                "after = x\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        ListValue values = listGlobal(r, "values");
        assertEquals(2, values.size());
        assertEquals(3, intElement(values, 0));
        assertEquals(4, intElement(values, 1));
        assertEquals(2, listGlobal(r, "after").size());
    }

    @Test
    void nestedComprehensions() {
        VmExecutionResult r = execute("values = [[y for y in range(2)] for x in range(2)]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        ListValue outer = listGlobal(r, "values");
        assertEquals(2, outer.size());
        for (int index = 0; index < 2; index++) {
            ListValue inner = (ListValue) outer.get(index);
            assertEquals(2, inner.size());
            assertEquals(0, intElement(inner, 0));
            assertEquals(1, intElement(inner, 1));
        }
    }

    @Test
    void emptyInputAndInvalidIterable() {
        VmExecutionResult empty = execute("values = [x for x in []]\n");
        assertTrue(empty.isSuccess(), empty.diagnostics().toString());
        assertEquals(0, listGlobal(empty, "values").size());
        VmExecutionResult invalid = execute("values = [x for x in 1]\n");
        assertFalse(invalid.isSuccess(), "Expected non-iterable input to fail");
        assertTrue(invalid.diagnostics().stream().anyMatch(d -> d.code().equals("TYPE_ERROR")),
                invalid.diagnostics().toString());
    }

    @Test
    void elementErrorsPropagate() {
        VmExecutionResult r = execute("values = [1 / x for x in [0]]\n");
        assertFalse(r.isSuccess(), "Expected element evaluation to fail");
        assertTrue(r.diagnostics().stream().anyMatch(d -> d.code().equals("ZERO_DIVISION_ERROR")),
                r.diagnostics().toString());
    }

    @Test
    void capturedVariablesSurviveNestedComprehensionScopes() {
        VmExecutionResult r = execute(
                "def outer():\n" +
                "    factor = 3\n" +
                "    def inner():\n" +
                "        return [x * factor + y for x in range(2) for y in range(2)]\n" +
                "    return inner\n" +
                "f = outer()\n" +
                "values = f()\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertIntList(listGlobal(r, "values"), 0, 1, 3, 4);
    }

    @Test
    void nestedComprehensionsCaptureOuterIterationVariable() {
        VmExecutionResult r = execute("values = [[x + y for y in range(2)] for x in range(2)]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        ListValue outer = listGlobal(r, "values");
        assertEquals(2, outer.size());
        assertIntList((ListValue) outer.get(0), 0, 1);
        assertIntList((ListValue) outer.get(1), 1, 2);
    }

    @Test
    void missingOuterBindingIsNotReplacedByComprehensionVariable() {
        VmExecutionResult r = execute("values = [x for x in range(2)]\nafter = x\n");
        assertFalse(r.isSuccess(), "Expected the enclosing x lookup to fail");
        assertTrue(r.diagnostics().stream().anyMatch(d -> d.code().equals("NAME_ERROR")),
                r.diagnostics().toString());
    }

    @Test
    void dictionaryExpressionsAndDuplicateKeysUseInsertionSemantics() {
        VmExecutionResult r = execute(
                "def key(x):\n" +
                "    return x % 2\n" +
                "def value(x):\n" +
                "    return x * 10\n" +
                "mapping = {key(x): value(x) for x in range(5)}\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        DictValue mapping = dictGlobal(r, "mapping");
        assertEquals(2, mapping.size());
        assertEquals(40, intDictValue(mapping, 0));
        assertEquals(30, intDictValue(mapping, 1));
    }

    @Test
    void dictionaryRejectsInvalidKeys() {
        VmExecutionResult r = execute("mapping = {[]: x for x in [1]}\n");
        assertFalse(r.isSuccess(), "Expected an invalid dictionary key to fail");
        assertTrue(r.diagnostics().stream().anyMatch(d -> d.code().equals("TYPE_ERROR")),
                r.diagnostics().toString());
    }

    @Test
    void iterationErrorsPropagate() {
        VmExecutionResult r = execute(
                "def values():\n" +
                "    yield 1\n" +
                "    yield 1 / 0\n" +
                "result = [x for x in values()]\n");
        assertFalse(r.isSuccess(), "Expected iteration to fail");
        assertTrue(r.diagnostics().stream().anyMatch(d -> d.code().equals("ZERO_DIVISION_ERROR")),
                r.diagnostics().toString());
    }

    @Test
    void invalidComprehensionSyntaxIsRejected() {
        assertTrue(parseHasErrors("values = [x for x in]\n"));
        assertTrue(parseHasErrors("values = [x for in range(3)]\n"));
        assertTrue(parseHasErrors("mapping = {x: x for x in range(3)]\n"));
        assertTrue(parseHasErrors("values = [x for x in range(3) if]\n"));
    }

    @Test
    void instructionBudgetStopsNestedIteration() {
        VmExecutionResult r = execute("values = [x + y for x in range(100) for y in range(100)]\n",
                profile(100, 1_000_000, 10_000));
        assertEquals(VmExecutionStatus.INSTRUCTION_LIMIT_EXCEEDED, r.status(), r.diagnostics().toString());
        assertTrue(r.diagnostics().stream().anyMatch(d -> d.code().equals("INSTRUCTION_LIMIT_EXCEEDED")),
                r.diagnostics().toString());
    }

    @Test
    void collectionLimitStopsListResultGrowth() {
        VmExecutionResult r = execute("values = [x for x in \"abcdef\"]\n",
                profile(100_000, 1_000_000, 3));
        assertEquals(VmExecutionStatus.MEMORY_LIMIT_EXCEEDED, r.status(), r.diagnostics().toString());
    }

    @Test
    void collectionLimitStopsDictionaryResultGrowth() {
        VmExecutionResult r = execute("mapping = {x: x for x in \"abcdef\"}\n",
                profile(100_000, 1_000_000, 3));
        assertEquals(VmExecutionStatus.MEMORY_LIMIT_EXCEEDED, r.status(), r.diagnostics().toString());
    }

    @Test
    void garbageCollectionTracesComprehensionResults() {
        PbcModule module = compileModule(
                "def f():\n" +
                "    total = 0\n" +
                "    i = 0\n" +
                "    while i < 100:\n" +
                "        values = [y * y for y in range(10)]\n" +
                "        total = total + len(values)\n" +
                "        i = i + 1\n" +
                "    return total\n" +
                "result = f()\n");
        VmExecutionContext context = new VmExecutionContext(module,
                profile(100_000, 4_096, 1_000), null, null);
        VmExecutionResult r = context.run();
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(1_000, assertInstanceOf(IntValue.class, r.globals().get("result")).value());
        assertTrue(context.heap().collectionCount() > 0, "expected comprehension allocations to trigger GC");
        context.heap().validate();
        context.release();
    }

    @Test
    void pbcRoundTripPreservesComprehensionModules() {
        PbcModule module = compileModule(
                "squares = [x * x for x in range(4)]\n" +
                "mapping = {x: x * 2 for x in range(3)}\n");
        var encoded = PbcCodec.encode(module);
        assertTrue(encoded.isSuccess(), encoded.diagnostics().toString());
        byte[] bytes = encoded.bytesOrThrow();
        PbcDecodingResult decoded = PbcCodec.decode(bytes);
        assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
        assertArrayEquals(bytes, PbcCodec.encode(decoded.moduleOrThrow()).bytesOrThrow());
        VmExecutionResult r = executeModule(decoded.moduleOrThrow(), VmExecutionProfile.defaults());
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertIntList(listGlobal(r, "squares"), 0, 1, 4, 9);
        assertEquals(4, intDictValue(dictGlobal(r, "mapping"), 2));
    }

    @Test
    void parenthesizedAndNestedTargetsUseRecursiveUnpacking() {
        VmExecutionResult r = execute(
                "flat = [a + b for (a, b) in [[1, 2], [3, 4]]]\n" +
                "nested = [a + b + c for a, (b, c) in [[1, [2, 3]], [4, [5, 6]]]]\n" +
                "bracketed = [a for [a] in [[1], [2]]]\n" +
                "tupleSingle = [a for (a,) in [[3], [4]]]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertIntList(listGlobal(r, "flat"), 3, 7);
        assertIntList(listGlobal(r, "nested"), 6, 15);
        assertIntList(listGlobal(r, "bracketed"), 1, 2);
        assertIntList(listGlobal(r, "tupleSingle"), 3, 4);
    }

    @Test
    void starredComprehensionTargetsRemainBounded() {
        VmExecutionResult r = execute(
                "values = [first + last for first, *rest, last in [[1, 2, 3], [4, 5, 6]]]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertIntList(listGlobal(r, "values"), 4, 10);
    }

    @Test
    void dictionaryMultipleClausesAndFiltersPreserveEvaluationOrder() {
        VmExecutionResult r = execute(
                "mapping = {x + y: x * 10 + y for x in range(2) for y in range(2)}\n" +
                "filtered = {x: x * 2 for x in range(6) if x % 2 == 0 if x > 1}\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        DictValue mapping = dictGlobal(r, "mapping");
        assertEquals(3, mapping.size());
        assertEquals(0, intDictValue(mapping, 0));
        assertEquals(10, intDictValue(mapping, 1));
        assertEquals(11, intDictValue(mapping, 2));
        DictValue filtered = dictGlobal(r, "filtered");
        assertEquals(2, filtered.size());
        assertEquals(4, intDictValue(filtered, 2));
        assertEquals(8, intDictValue(filtered, 4));
    }

    @Test
    void laterIterablesUseEarlierComprehensionTargets() {
        VmExecutionResult r = execute("values = [y for x in range(3) for y in range(x)]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertIntList(listGlobal(r, "values"), 0, 0, 1);
    }

    @Test
    void lambdasInsideComprehensionsUseCurrentAndCapturedBindings() {
        VmExecutionResult immediate = execute("values = [(lambda: x)() for x in range(3)]\n");
        assertTrue(immediate.isSuccess(), immediate.diagnostics().toString());
        assertIntList(listGlobal(immediate, "values"), 0, 1, 2);
        VmExecutionResult escaped = execute(
                "functions = [(lambda: x) for x in range(3)]\n" +
                "values = [f() for f in functions]\n");
        assertTrue(escaped.isSuccess(), escaped.diagnostics().toString());
        assertIntList(listGlobal(escaped, "values"), 2, 2, 2);
    }

    @Test
    void comprehensionsInsideMethodsCaptureSelf() {
        VmExecutionResult r = execute(
                "class Box:\n" +
                "    field value\n" +
                "    def __init__(self, value):\n" +
                "        self.value = value\n" +
                "    def values(self):\n" +
                "        return [self.value + x for x in range(3)]\n" +
                "b = Box(10)\n" +
                "result = b.values()\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertIntList(listGlobal(r, "result"), 10, 11, 12);
    }

    @Test
    void destructuringAndOrdinaryLoopsStillComposeWithComprehensions() {
        VmExecutionResult r = execute(
                "pairs = [[1, 2], [3, 4]]\n" +
                "sums = [a + b for a, b in pairs]\n" +
                "a, b = pairs[0]\n" +
                "total = 0\n" +
                "for value in sums:\n" +
                "    total = total + value\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertIntList(listGlobal(r, "sums"), 3, 7);
        assertEquals(1, intGlobal(r, "a"));
        assertEquals(2, intGlobal(r, "b"));
        assertEquals(10, intGlobal(r, "total"));
    }
}
