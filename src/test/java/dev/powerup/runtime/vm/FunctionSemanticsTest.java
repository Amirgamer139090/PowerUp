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

class FunctionSemanticsTest {
    // ---------- First-class functions (E) ----------

    @Test
    void functionAssignedToVariableAndCalled() {
        assertInt(25, execute("def square(x):\n    return x * x\noperation = square\ndef t():\n    return operation(5)\n", "t"));
    }

    @Test
    void functionStoredInListAndCalled() {
        assertInt(11, execute("def inc(x):\n    return x + 1\ndef t():\n    fs = [inc]\n    return fs[0](10)\n", "t"));
    }

    @Test
    void functionStoredInDictAndCalled() {
        assertInt(8, execute("def double(x):\n    return x * 2\ndef t():\n    d = {\"op\": double}\n    return d[\"op\"](4)\n", "t"));
    }

    @Test
    void functionReturnedFromFunction() {
        assertInt(6, execute("def makeAdder():\n    def addThree(x):\n        return x + 3\n    return addThree\ndef t():\n    f = makeAdder()\n    return f(3)\n", "t"));
    }

    @Test
    void firstClassFunctionInHigherOrderCall() {
        assertInt(20, execute("def apply(op, v):\n    return op(v)\ndef double(x):\n    return x * 2\ndef t():\n    return apply(double, 10)\n", "t"));
    }

    // ---------- Higher-order functions (F) ----------

    @Test
    void higherOrderAcceptsAndReturnsFunction() {
        // compose(double, inc)(5) = double(inc(5)) = double(6) = 12
        assertInt(12, execute("def compose(f, g):\n    def h(x):\n        return f(g(x))\n    return h\ndef double(x):\n    return x * 2\ndef inc(x):\n    return x + 1\ndef t():\n    h = compose(double, inc)\n    return h(5)\n", "t"));
    }

    @Test
    void functionCompositionViaHigherOrder() {
        // Composition (I) expressed through first-class + higher-order functions; no special opcode.
        assertInt(12, execute("def compose(f, g):\n    return lambda x: f(g(x))\ndef double(x):\n    return x * 2\ndef inc(x):\n    return x + 1\ndef t():\n    h = compose(double, inc)\n    return h(5)\n", "t"));
    }

    // ---------- Lambdas (G) ----------

    @Test
    void lambdaBasic() {
        assertInt(10, execute("def t():\n    double = lambda x: x * 2\n    return double(5)\n", "t"));
    }

    @Test
    void lambdaNoParameters() {
        assertInt(42, execute("def t():\n    f = lambda: 42\n    return f()\n", "t"));
    }

    @Test
    void lambdaMultipleParameters() {
        assertInt(7, execute("def t():\n    add = lambda a, b: a + b\n    return add(3, 4)\n", "t"));
    }

    @Test
    void lambdaCapturesEnclosingVariable() {
        assertInt(15, execute("def t():\n    x = 10\n    f = lambda y: x + y\n    return f(5)\n", "t"));
    }

    @Test
    void nestedLambdaCurry() {
        assertInt(7, execute("def t():\n    f = lambda x: lambda y: x + y\n    return f(3)(4)\n", "t"));
    }

    @Test
    void lambdaInCollectionAndAsArgument() {
        assertInt(23, execute("def t():\n    fs = [lambda x: x + 1, lambda x: x + 2]\n    return fs[0](10) + fs[1](10)\n", "t"));
        assertInt(21, execute("def apply(op, v):\n    return op(v)\ndef t():\n    return apply(lambda x: x * 3, 7)\n", "t"));
    }

    // ---------- Closures and scope correctness (H) ----------

    @Test
    void closureSurvivesOuterFunctionReturn() {
        assertInt(5, execute("def outer():\n    x = 5\n    def inner():\n        return x\n    return inner\ndef t():\n    f = outer()\n    return f()\n", "t"));
    }

    @Test
    void capturedVariableMutationVisibleToClosure() {
        assertInt(42, execute("def outer():\n    x = 1\n    def inner():\n        return x\n    x = 42\n    return inner\ndef t():\n    f = outer()\n    return f()\n", "t"));
        assertInt(99, execute("def t():\n    x = 1\n    f = lambda: x\n    x = 99\n    return f()\n", "t"));
    }

    @Test
    void multipleClosuresShareCapturedCell() {
        // Two closures capture the same enclosing cell; the enclosing function mutates it,
        // and both closures observe the updated value (shared cell, not a copy).
        assertInt(20, execute("def outer():\n    x = 1\n    def getA():\n        return x\n    def getB():\n        return x\n    x = 10\n    return [getA, getB]\ndef t():\n    fs = outer()\n    return fs[0]() + fs[1]()\n", "t"));
    }

    @Test
    void nestedAssignmentHooksLocalAndShadowsEnclosing() {
        // Assignment inside a nested function hoists a local that shadows the enclosing
        // variable; reading it before assignment raises UnboundLocalError (no `nonlocal`).
        assertInt(-1, execute("def outer():\n    x = 1\n    def inc():\n        x = x + 1\n        return x\n    return inc\ndef t():\n    f = outer()\n    try:\n        return f()\n    except UnboundLocalError:\n        return -1\n", "t"));
    }

    @Test
    void recursiveFunction() {
        assertInt(120, execute("def fact(n):\n    if n <= 1:\n        return 1\n    return n * fact(n - 1)\ndef t():\n    return fact(5)\n", "t"));
    }

    @Test
    void recursiveClosureViaLambda() {
        // A lambda referencing itself through an enclosing binding (short-circuit base case).
        assertInt(120, execute("def t():\n    fact = lambda n: n <= 1 and 1 or n * fact(n - 1)\n    return fact(5)\n", "t"));
    }

    @Test
    void independentCellsPerCall() {
        // Each call to the enclosing function gets a fresh captured cell.
        assertInt(1100, execute("def makeCounter(start):\n    x = start\n    def get():\n        return x\n    return get\ndef t():\n    a = makeCounter(1)\n    b = makeCounter(100)\n    return a() * 1000 + b()\n", "t"));
    }

    // ---------- Error cases ----------

    @Test
    void callingNonFunctionRaisesTypeError() {
        assertInt(-1, execute("def t():\n    x = 5\n    try:\n        return x(1)\n    except TypeError:\n        return -1\n", "t"));
    }

    @Test
    void wrongArgumentCountRaisesTypeError() {
        assertInt(-1, execute("def f(a, b):\n    return a + b\ndef t():\n    try:\n        return f(1)\n    except TypeError:\n        return -1\n", "t"));
    }

    // ---------- GC correctness ----------

    @Test
    void closuresAndCapturedCellsSurviveGc() {
        PbcModule module = compile("def outer():\n    x = 5\n    def inner():\n        return x\n    return inner\ndef t():\n    f = outer()\n    i = 0\n    total = 0\n    while i < 100:\n        total = total + f()\n        i = i + 1\n    return total\n");
        VmExecutionContext context = new VmExecutionContext(module, gcProfile(), "t", List.of());
        VmExecutionResult result = context.run();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(500, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
        assertTrue(context.heap().collectionCount() > 0, "expected GC activity");
        context.heap().validate();
    }

    @Test
    void lambdaClosuresRetainedAndReclaimedByGc() {
        PbcModule module = compile("def t():\n    total = 0\n    i = 0\n    while i < 100:\n        x = i\n        f = lambda y: x + y\n        total = total + f(1)\n        i = i + 1\n    return total\n");
        VmExecutionContext context = new VmExecutionContext(module, gcProfile(), "t", List.of());
        VmExecutionResult result = context.run();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        // sum over i in 0..99 of (i + 1) = 4950 + 100 = 5050
        assertEquals(5050, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
        assertTrue(context.heap().collectionCount() > 0, "expected GC activity");
        context.heap().validate();
    }

    @Test
    void failedNestedCaptureConstructionReleasesPartialEnvironments() {
        PbcModule module = compile("def outer():\n    x = 1\n    def middle():\n        def inner():\n            return x\n        return inner\n    return middle\nf = outer()\ndef t():\n    return f()\n");
        VmExecutionProfile profile = new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000, 64, 256,
                840, 1_000, 64);
        VmExecutionSession session = VirtualMachine.createSession(module, profile, "t", List.of()).sessionOrThrow();
        for (int index = 0; index < 16; index++) {
            session.runSlice(1);
        }
        session.context().heap().collect();
        long beforeUsed = session.context().accounting().usedBytes();
        int beforeTracked = session.context().heap().trackedAllocationCount();
        VmExecutionSlice failure = session.runSlice(1);
        assertTrue(failure.isTerminal());
        assertTrue(failure.result().orElseThrow().diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().equals("MEMORY_LIMIT_EXCEEDED")));
        assertEquals(beforeUsed, session.context().accounting().usedBytes());
        assertEquals(beforeTracked, session.context().heap().trackedAllocationCount());
        session.context().heap().validate();
        assertEquals(0, session.context().heap().collect().reclaimedAllocations());
        session.release();
    }

    @Test
    void failedDeepCaptureConstructionReleasesEntireEnvironmentChain() {
        PbcModule module = compile("def outer():\n    x = 1\n    def middle():\n        y = 2\n        def inner():\n            z = 3\n            def deepest():\n                return x + y + z\n            return deepest\n        return inner\n    return middle\nf = outer()\ndef t():\n    return f()()\n");
        VmExecutionProfile profile = new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000, 64, 256,
                1_000, 1_000, 64);
        VmExecutionSession session = VirtualMachine.createSession(module, profile, "t", List.of()).sessionOrThrow();
        for (int index = 0; index < 16; index++) {
            session.runSlice(1);
        }
        session.context().heap().collect();
        long beforeUsed = session.context().accounting().usedBytes();
        int beforeTracked = session.context().heap().trackedAllocationCount();
        VmExecutionSlice failure = null;
        for (int index = 0; index < 100 && !session.isTerminated(); index++) {
            beforeUsed = session.context().accounting().usedBytes();
            beforeTracked = session.context().heap().trackedAllocationCount();
            failure = session.runSlice(1);
            if (failure.isTerminal()) {
                break;
            }
        }
        assertTrue(failure != null && failure.isTerminal());
        assertTrue(failure.result().orElseThrow().diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().equals("MEMORY_LIMIT_EXCEEDED")));
        assertEquals(beforeUsed, session.context().accounting().usedBytes());
        assertEquals(beforeTracked, session.context().heap().trackedAllocationCount());
        session.context().heap().validate();
        assertEquals(0, session.context().heap().collect().reclaimedAllocations());
        session.release();
    }

    // ---------- helpers ----------

    private static VmExecutionResult execute(String source, String function) {
        VmExecutionResult result = VirtualMachine.executeFunction(compile(source), function, List.of());
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        return result;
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
