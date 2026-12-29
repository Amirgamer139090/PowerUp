package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.FloatValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.pbc.PbcModule;
import org.junit.jupiter.api.Test;

/**
 * Comprehensive tests for the Stage 7 standard library modules:
 * math, string, json, random, statistics, itertools, collections.
 *
 * All tests exercise the real compiler -> resolver -> PBC -> VM ->
 * module loader -> native invocation path using the production
 * default registry (NativeRegistries.createDefault()).
 */
class StandardLibraryTest {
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

    private static double floatGlobal(VmExecutionResult result, String name) {
        Value v = result.globals().get(name);
        if (v instanceof IntValue i) return (double) i.value();
        return ((FloatValue) v).value();
    }

    private static String stringGlobal(VmExecutionResult result, String name) {
        return ((StringValue) result.globals().get(name)).value();
    }

    private static boolean boolGlobal(VmExecutionResult result, String name) {
        return ((dev.powerup.runtime.BooleanValue) result.globals().get(name)).value();
    }

    private static ListValue listGlobal(VmExecutionResult result, String name) {
        return (ListValue) result.globals().get(name);
    }

    private static DictValue dictGlobal(VmExecutionResult result, String name) {
        return (DictValue) result.globals().get(name);
    }

    // ============ math module ============

    @Test
    void mathPiConstant() {
        VmExecutionResult r = execute("import math\nresult = math.pi\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(Math.PI, floatGlobal(r, "result"), 1e-10);
    }

    @Test
    void mathSqrt() {
        VmExecutionResult r = execute("import math\nresult = math.sqrt(81)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(9.0, floatGlobal(r, "result"), 1e-10);
    }

    @Test
    void mathFloorNegative() {
        VmExecutionResult r = execute("import math\nresult = math.floor(-1.2)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(-2L, intGlobal(r, "result"));
    }

    @Test
    void mathCeil() {
        VmExecutionResult r = execute("import math\nresult = math.ceil(1.2)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(2L, intGlobal(r, "result"));
    }

    @Test
    void mathTruncNegative() {
        VmExecutionResult r = execute("import math\nresult = math.trunc(-1.2)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(-1L, intGlobal(r, "result"));
    }

    @Test
    void mathGcd() {
        VmExecutionResult r = execute("import math\nresult = math.gcd(48, 18)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(6L, intGlobal(r, "result"));
    }

    @Test
    void mathLcm() {
        VmExecutionResult r = execute("import math\nresult = math.lcm(4, 6)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(12L, intGlobal(r, "result"));
    }

    @Test
    void mathFactorial() {
        VmExecutionResult r = execute("import math\nresult = math.factorial(5)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(120L, intGlobal(r, "result"));
    }

    @Test
    void mathFactorialNegativeFails() {
        VmExecutionResult r = execute("import math\nresult = math.factorial(-1)\n");
        assertFalse(r.isSuccess(), "Expected failure for negative factorial");
    }

    @Test
    void mathPow() {
        VmExecutionResult r = execute("import math\nresult = math.pow(2, 10)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(1024.0, floatGlobal(r, "result"), 1e-10);
    }

    @Test
    void mathIsnan() {
        VmExecutionResult r = execute("import math\nresult = math.isnan(1.0)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertFalse(boolGlobal(r, "result"));
    }

    @Test
    void mathIsinf() {
        VmExecutionResult r = execute("import math\nresult = math.isinf(1.0)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertFalse(boolGlobal(r, "result"));
    }

    @Test
    void mathIsfinite() {
        VmExecutionResult r = execute("import math\nresult = math.isfinite(1.0)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertTrue(boolGlobal(r, "result"));
    }

    // ============ string module ============

    @Test
    void stringUpper() {
        VmExecutionResult r = execute("import string\nresult = string.upper('hello')\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals("HELLO", stringGlobal(r, "result"));
    }

    @Test
    void stringLower() {
        VmExecutionResult r = execute("import string\nresult = string.lower('HELLO')\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals("hello", stringGlobal(r, "result"));
    }

    @Test
    void stringSplit() {
        VmExecutionResult r = execute("import string\nresult = string.split('a,b,c', ',')\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        ListValue list = listGlobal(r, "result");
        assertEquals(3, list.size());
        assertEquals("a", ((StringValue) list.get(0)).value());
        assertEquals("b", ((StringValue) list.get(1)).value());
        assertEquals("c", ((StringValue) list.get(2)).value());
    }

    @Test
    void stringJoin() {
        VmExecutionResult r = execute("import string\nresult = string.join('-', ['a', 'b', 'c'])\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals("a-b-c", stringGlobal(r, "result"));
    }

    @Test
    void stringStrip() {
        VmExecutionResult r = execute("import string\nresult = string.strip('  hello  ')\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals("hello", stringGlobal(r, "result"));
    }

    @Test
    void stringStartsWith() {
        VmExecutionResult r = execute("import string\nresult = string.startswith('hello', 'he')\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertTrue(boolGlobal(r, "result"));
    }

    @Test
    void stringFind() {
        VmExecutionResult r = execute("import string\nresult = string.find('hello', 'll')\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(2L, intGlobal(r, "result"));
    }

    @Test
    void stringReplace() {
        VmExecutionResult r = execute("import string\nresult = string.replace('hello', 'l', 'L')\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals("heLLo", stringGlobal(r, "result"));
    }

    @Test
    void stringIsalpha() {
        VmExecutionResult r = execute("import string\nresult = string.isalpha('hello')\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertTrue(boolGlobal(r, "result"));
    }

    // ============ json module ============

    @Test
    void jsonLoadsObject() {
        VmExecutionResult r = execute("import json\nresult = json.loads('{\"name\": \"test\", \"value\": 42}')\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        DictValue dict = dictGlobal(r, "result");
        assertEquals(2, dict.size());
    }

    @Test
    void jsonLoadsArray() {
        VmExecutionResult r = execute("import json\nresult = json.loads('[1, 2, 3]')\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        ListValue list = listGlobal(r, "result");
        assertEquals(3, list.size());
        assertEquals(1L, ((IntValue) list.get(0)).value());
    }

    @Test
    void jsonDumpsObject() {
        VmExecutionResult r = execute("import json\nresult = json.dumps({'a': 1, 'b': 2})\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        String s = stringGlobal(r, "result");
        assertTrue(s.contains("\"a\""));
        assertTrue(s.contains("1"));
    }

    @Test
    void jsonRoundTrip() {
        VmExecutionResult r = execute(
                "import json\n" +
                "data = json.loads('{\"x\": [1, 2, 3], \"y\": true}')\n" +
                "result = json.dumps(data)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        String s = stringGlobal(r, "result");
        assertTrue(s.contains("x"));
    }

    @Test
    void jsonMalformedFails() {
        VmExecutionResult r = execute("import json\nresult = json.loads('{invalid')\n");
        assertFalse(r.isSuccess(), "Expected failure for malformed JSON");
    }

    // ============ random module ============

    @Test
    void randomSeedDeterministic() {
        VmExecutionResult r1 = execute("import random\nrandom.seed(42)\nresult = random.random()\n");
        VmExecutionResult r2 = execute("import random\nrandom.seed(42)\nresult = random.random()\n");
        assertTrue(r1.isSuccess(), r1.diagnostics().toString());
        assertTrue(r2.isSuccess(), r2.diagnostics().toString());
        assertEquals(floatGlobal(r1, "result"), floatGlobal(r2, "result"), 1e-15);
    }

    @Test
    void randomRandintInclusive() {
        VmExecutionResult r = execute("import random\nrandom.seed(42)\nresult = random.randint(1, 6)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        long v = intGlobal(r, "result");
        assertTrue(v >= 1 && v <= 6, "randint result out of range: " + v);
    }

    @Test
    void randomChoice() {
        VmExecutionResult r = execute("import random\nrandom.seed(42)\nresult = random.choice(['a', 'b', 'c'])\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        String s = stringGlobal(r, "result");
        assertTrue(s.equals("a") || s.equals("b") || s.equals("c"));
    }

    @Test
    void randomUniform() {
        VmExecutionResult r = execute("import random\nrandom.seed(42)\nresult = random.uniform(0, 10)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        double v = floatGlobal(r, "result");
        assertTrue(v >= 0.0 && v <= 10.0, "uniform result out of range: " + v);
    }

    // ============ statistics module ============

    @Test
    void statisticsMean() {
        VmExecutionResult r = execute("import statistics\nresult = statistics.mean([10, 20, 30])\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(20.0, floatGlobal(r, "result"), 1e-10);
    }

    @Test
    void statisticsMedian() {
        VmExecutionResult r = execute("import statistics\nresult = statistics.median([1, 3, 2])\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(2.0, floatGlobal(r, "result"), 1e-10);
    }

    @Test
    void statisticsVariance() {
        VmExecutionResult r = execute("import statistics\nresult = statistics.variance([1, 2, 3, 4, 5])\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(2.5, floatGlobal(r, "result"), 1e-10);
    }

    @Test
    void statisticsPvariance() {
        VmExecutionResult r = execute("import statistics\nresult = statistics.pvariance([1, 2, 3, 4, 5])\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(2.0, floatGlobal(r, "result"), 1e-10);
    }

    @Test
    void statisticsMode() {
        VmExecutionResult r = execute("import statistics\nresult = statistics.mode([1, 2, 2, 3])\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(2.0, floatGlobal(r, "result"), 1e-10);
    }

    @Test
    void statisticsEmptyFails() {
        VmExecutionResult r = execute("import statistics\nresult = statistics.mean([])\n");
        assertFalse(r.isSuccess(), "Expected failure for empty dataset");
    }

    // ============ itertools module ============

    @Test
    void itertoolsCount() {
        VmExecutionResult r = execute(
                "import itertools\n" +
                "result = 0\n" +
                "count = 0\n" +
                "for i in itertools.count(1, 2):\n" +
                "    result = result + i\n" +
                "    count = count + 1\n" +
                "    if count >= 5:\n" +
                "        break\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(25L, intGlobal(r, "result")); // 1+3+5+7+9 = 25
    }

    @Test
    void itertoolsCountWithIslice() {
        VmExecutionResult r = execute(
                "import itertools\n" +
                "result = 0\n" +
                "for i in itertools.islice(itertools.count(1), 5):\n" +
                "    result = result + i\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(15L, intGlobal(r, "result")); // 1+2+3+4+5
    }

    @Test
    void itertoolsRepeat() {
        VmExecutionResult r = execute(
                "import itertools\n" +
                "result = 0\n" +
                "for i in itertools.repeat(7, 3):\n" +
                "    result = result + i\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(21L, intGlobal(r, "result")); // 7+7+7
    }

    @Test
    void itertoolsChain() {
        VmExecutionResult r = execute(
                "import itertools\n" +
                "result = 0\n" +
                "for i in itertools.chain([1, 2], [3, 4]):\n" +
                "    result = result + i\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(10L, intGlobal(r, "result")); // 1+2+3+4
    }

    @Test
    void itertoolsEnumerate() {
        VmExecutionResult r = execute(
                "import itertools\n" +
                "result = 0\n" +
                "for pair in itertools.enumerate(['a', 'b', 'c']):\n" +
                "    result = result + pair[0]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(3L, intGlobal(r, "result")); // 0+1+2
    }

    @Test
    void itertoolsCycle() {
        VmExecutionResult r = execute(
                "import itertools\n" +
                "result = 0\n" +
                "count = 0\n" +
                "for i in itertools.cycle([1, 2, 3]):\n" +
                "    result = result + i\n" +
                "    count = count + 1\n" +
                "    if count >= 7:\n" +
                "        break\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(13L, intGlobal(r, "result")); // 1+2+3+1+2+3+1 = 13 (7 items from cycle([1,2,3]))
    }

    // ============ collections module ============

    @Test
    void collectionsCounter() {
        VmExecutionResult r = execute(
                "import collections\n" +
                "c = collections.counter(['a', 'b', 'a', 'c', 'b', 'a'])\n" +
                "result = c['a']\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(3L, intGlobal(r, "result"));
    }

    @Test
    void collectionsCounterUpdate() {
        VmExecutionResult r = execute(
                "import collections\n" +
                "c = collections.counter(['a', 'b'])\n" +
                "collections.counter_update(c, ['a', 'a'])\n" +
                "result = c['a']\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(3L, intGlobal(r, "result")); // 1 + 2
    }

    @Test
    void collectionsDequeAppendPop() {
        VmExecutionResult r = execute(
                "import collections\n" +
                "d = collections.deque()\n" +
                "collections.deque_append(d, 1)\n" +
                "collections.deque_append(d, 2)\n" +
                "collections.deque_append(d, 3)\n" +
                "result = collections.deque_pop(d)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(3L, intGlobal(r, "result"));
    }

    @Test
    void collectionsDequeAppendLeftPopLeft() {
        VmExecutionResult r = execute(
                "import collections\n" +
                "d = collections.deque()\n" +
                "collections.deque_appendleft(d, 1)\n" +
                "collections.deque_appendleft(d, 2)\n" +
                "result = collections.deque_popleft(d)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(2L, intGlobal(r, "result"));
    }

    @Test
    void collectionsDequePopEmptyFails() {
        VmExecutionResult r = execute(
                "import collections\n" +
                "d = collections.deque()\n" +
                "result = collections.deque_pop(d)\n");
        assertFalse(r.isSuccess(), "Expected failure for pop from empty deque");
    }

    @Test
    void collectionsDequeLen() {
        VmExecutionResult r = execute(
                "import collections\n" +
                "d = collections.deque([1, 2, 3])\n" +
                "result = len(d)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(3L, intGlobal(r, "result"));
    }

    @Test
    void mathAbsInt() {
        VmExecutionResult r = execute("import math\nresult = math.abs(-42)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(42L, intGlobal(r, "result"));
    }

    @Test
    void mathAbsFloat() {
        VmExecutionResult r = execute("import math\nresult = math.abs(-3.5)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(3.5, floatGlobal(r, "result"), 1e-10);
    }

    @Test
    void mathAbsPositive() {
        VmExecutionResult r = execute("import math\nresult = math.abs(42)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(42L, intGlobal(r, "result"));
    }

    @Test
    void mathAbsZero() {
        VmExecutionResult r = execute("import math\nresult = math.abs(0)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(0L, intGlobal(r, "result"));
    }

    @Test
    void randomShuffleMutatesInPlace() {
        VmExecutionResult r = execute(
                "import random\n" +
                "random.seed(42)\n" +
                "items = [1, 2, 3, 4, 5]\n" +
                "random.shuffle(items)\n" +
                "result = len(items)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(5L, intGlobal(r, "result"));
        // The list should still have 5 elements (same identity, mutated in place)
        ListValue list = listGlobal(r, "items");
        assertEquals(5, list.size());
    }

    @Test
    void randomShuffleReturnsNone() {
        VmExecutionResult r = execute(
                "import random\n" +
                "random.seed(42)\n" +
                "items = [1, 2, 3]\n" +
                "result = random.shuffle(items)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertTrue(resultIsNone(r, "result"));
    }

    @Test
    void randomRandintLargeRange() {
        VmExecutionResult r = execute(
                "import random\n" +
                "random.seed(42)\n" +
                "result = random.randint(-1000000, 1000000)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        long v = intGlobal(r, "result");
        assertTrue(v >= -1000000 && v <= 1000000, "randint out of range: " + v);
    }

    @Test
    void randomRandintNegativeRange() {
        VmExecutionResult r = execute(
                "import random\n" +
                "random.seed(42)\n" +
                "result = random.randint(-10, -5)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        long v = intGlobal(r, "result");
        assertTrue(v >= -10 && v <= -5, "randint out of range: " + v);
    }

    @Test
    void randomRandrangeWithStep() {
        VmExecutionResult r = execute(
                "import random\n" +
                "random.seed(42)\n" +
                "result = random.randrange(0, 100, 10)\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        long v = intGlobal(r, "result");
        assertTrue(v >= 0 && v < 100 && v % 10 == 0, "randrange out of range: " + v);
    }

    @Test
    void randomRandrangeEmptyFails() {
        VmExecutionResult r = execute("import random\nresult = random.randrange(10, 5)\n");
        assertFalse(r.isSuccess(), "Expected failure for empty randrange");
    }

    @Test
    void randomRandrangeZeroStepFails() {
        VmExecutionResult r = execute("import random\nresult = random.randrange(0, 10, 0)\n");
        assertFalse(r.isSuccess(), "Expected failure for zero step");
    }

    private static boolean resultIsNone(VmExecutionResult result, String name) {
        return result.globals().get(name) instanceof dev.powerup.runtime.NoneValue;
    }

    @Test
    void collectionsCounterGetMissingReturnsZero() {
        VmExecutionResult r = execute(
                "import collections\n" +
                "c = collections.counter(['a', 'b', 'a'])\n" +
                "result = collections.counter_get(c, 'missing')\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(0L, intGlobal(r, "result"));
    }

    @Test
    void collectionsCounterGetExisting() {
        VmExecutionResult r = execute(
                "import collections\n" +
                "c = collections.counter(['a', 'b', 'a'])\n" +
                "result = collections.counter_get(c, 'a')\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(2L, intGlobal(r, "result"));
    }

    @Test
    void itertoolsZipLongestDefaultFill() {
        VmExecutionResult r = execute(
                "import itertools\n" +
                "result = 0\n" +
                "for row in itertools.zip_longest([1, 2], [3]):\n" +
                "    result = result + row[0]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(3L, intGlobal(r, "result")); // 1 + 2
    }

    @Test
    void itertoolsZipLongestCustomFill() {
        VmExecutionResult r = execute(
                "import itertools\n" +
                "result = 0\n" +
                "for row in itertools.zip_longest([1, 2, 3], [10], 0):\n" +
                "    result = result + row[1]\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        // row[1] values: 10, 0, 0 → sum = 10
        assertEquals(10L, intGlobal(r, "result"));
    }

    @Test
    void itertoolsZipLongestUnequalLengths() {
        VmExecutionResult r = execute(
                "import itertools\n" +
                "count = 0\n" +
                "for row in itertools.zip_longest([1], [2, 3, 4]):\n" +
                "    count = count + 1\n");
        assertTrue(r.isSuccess(), r.diagnostics().toString());
        assertEquals(3L, intGlobal(r, "count")); // stops when all exhausted
    }

    @Test
    void allStdlibModulesImportable() {
        String[] modules = {"math", "string", "json", "random", "statistics", "itertools", "collections"};
        for (String mod : modules) {
            VmExecutionResult r = execute("import " + mod + "\nresult = 1\n");
            assertTrue(r.isSuccess(), "Failed to import " + mod + ": " + r.diagnostics());
        }
    }

    @Test
    void nativeTestNotInProduction() {
        VmExecutionResult r = execute("import native_test\nresult = 1\n");
        assertFalse(r.isSuccess(), "native_test should not be importable in production");
    }
}
