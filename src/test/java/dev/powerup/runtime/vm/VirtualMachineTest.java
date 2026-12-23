package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.List;
import org.junit.jupiter.api.Test;

class VirtualMachineTest {
    @Test
    void emptyProgramCompletesWithNone() {
        VmExecutionResult result = VirtualMachine.execute(compile(""));
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(VmExecutionStatus.COMPLETED, result.status());
        assertInstanceOf(dev.powerup.runtime.NoneValue.class, result.valueOrThrow());
        assertTrue(result.globals().isEmpty());
    }

    @Test
    void literalReturnsAndImplicitNoneAreActualValues() {
        PbcModule module = compile("def answer():\n    return 42\ndef bare():\n    return\ndef implicit():\n    pass\n");
        assertInt(42, VirtualMachine.executeFunction(module, "answer", List.of()));
        assertInstanceOf(dev.powerup.runtime.NoneValue.class,
                VirtualMachine.executeFunction(module, "bare", List.of()).valueOrThrow());
        assertInstanceOf(dev.powerup.runtime.NoneValue.class,
                VirtualMachine.executeFunction(module, "implicit", List.of()).valueOrThrow());
    }

    @Test
    void integerFloatAndMixedArithmeticFollowLanguageRules() {
        PbcModule module = compile("def integer():\n    return 2 + 3 * 4\ndef floating():\n    return 5 / 2\ndef mixed():\n    return 1 + 2.5\ndef floor():\n    return -7 // 3\ndef remainder():\n    return -7 % 3\n");
        assertInt(14, VirtualMachine.executeFunction(module, "integer", List.of()));
        assertFloat(2.5, VirtualMachine.executeFunction(module, "floating", List.of()));
        assertFloat(3.5, VirtualMachine.executeFunction(module, "mixed", List.of()));
        assertInt(-3, VirtualMachine.executeFunction(module, "floor", List.of()));
        assertInt(2, VirtualMachine.executeFunction(module, "remainder", List.of()));
    }

    @Test
    void unaryComparisonsAndShortCircuitValuesExecute() {
        PbcModule module = compile("def negate():\n    return -2\ndef boolNot():\n    return not False\ndef less():\n    return 1 < 2\ndef equal():\n    return 1 == 1.0\ndef andValue():\n    return 2 and 3\ndef orValue():\n    return 0 or 4\ndef shortAnd():\n    return 0 and (1 / 0)\ndef shortOr():\n    return 1 or (1 / 0)\n");
        assertInt(-2, VirtualMachine.executeFunction(module, "negate", List.of()));
        assertBool(true, VirtualMachine.executeFunction(module, "boolNot", List.of()));
        assertBool(true, VirtualMachine.executeFunction(module, "less", List.of()));
        assertBool(true, VirtualMachine.executeFunction(module, "equal", List.of()));
        assertInt(3, VirtualMachine.executeFunction(module, "andValue", List.of()));
        assertInt(4, VirtualMachine.executeFunction(module, "orValue", List.of()));
        assertInt(0, VirtualMachine.executeFunction(module, "shortAnd", List.of()));
        assertInt(1, VirtualMachine.executeFunction(module, "shortOr", List.of()));
    }

    @Test
    void variablesConditionalsAndLoopsExecute() {
        PbcModule module = compile("def choose(x):\n    if x == 1:\n        return 10\n    elif x == 2:\n        return 20\n    else:\n        return 30\ndef whileLoop():\n    x = 0\n    while x < 5:\n        x = x + 1\n        if x == 2:\n            continue\n        if x == 4:\n            break\n    return x\ndef forLoop():\n    total = 0\n    for x in range(5):\n        if x == 1:\n            continue\n        if x == 3:\n            break\n        total = total + x\n    return total\n");
        assertInt(10, VirtualMachine.executeFunction(module, "choose", List.of(runtime().integer(1))));
        assertInt(20, VirtualMachine.executeFunction(module, "choose", List.of(runtime().integer(2))));
        assertInt(30, VirtualMachine.executeFunction(module, "choose", List.of(runtime().integer(8))));
        assertInt(4, VirtualMachine.executeFunction(module, "whileLoop", List.of()));
        assertInt(2, VirtualMachine.executeFunction(module, "forLoop", List.of()));
    }

    @Test
    void recursiveFunctionsUseVmFrames() {
        PbcModule module = compile("def fact(n):\n    if n <= 1:\n        return 1\n    return n * fact(n - 1)\n");
        VmExecutionResult result = VirtualMachine.executeFunction(module, "fact", List.of(runtime().integer(5)));
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertInt(120, result);
    }

    @Test
    void closuresRetainSharedCellsAndForwardCaptures() {
        PbcModule module = compile("def outer():\n    x = 1\n    def middle():\n        def inner():\n            return x\n        return inner\n    x = 2\n    return middle()\nf = outer()\n");
        VmExecutionResult result = VirtualMachine.executeFunction(module, "f", List.of());
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertInt(2, result);
    }

    @Test
    void builtinsCoverConversionLengthIterationAndRanges() {
        PbcModule module = compile("def length():\n    return len(\"Aπ😀\")\ndef converted():\n    return int(-1.9)\ndef first():\n    return next(iter(\"ab\"))\ndef rangeLength():\n    return len(range(3))\n");
        assertInt(3, VirtualMachine.executeFunction(module, "length", List.of()));
        assertInt(-1, VirtualMachine.executeFunction(module, "converted", List.of()));
        assertEquals("a", VirtualMachine.executeFunction(module, "first", List.of()).valueOrThrow().toString());
        assertInt(3, VirtualMachine.executeFunction(module, "rangeLength", List.of()));
    }

    @Test
    void builtinArgumentsAndIteratorExhaustionAreChecked() {
        PbcModule module = compile("def badArity():\n    return len()\ndef badRange():\n    return range(1, 2, 0)\ndef emptyNext():\n    return next(iter(\"\"))\ndef badInt():\n    return int(True)\n");
        assertFailure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                VirtualMachine.executeFunction(module, "badArity", List.of()));
        assertFailure(VmExecutionStatus.FAILED, "VALUE_ERROR",
                VirtualMachine.executeFunction(module, "badRange", List.of()));
        assertFailure(VmExecutionStatus.FAILED, "STOP_ITERATION",
                VirtualMachine.executeFunction(module, "emptyNext", List.of()));
        assertFailure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                VirtualMachine.executeFunction(module, "badInt", List.of()));
    }

    @Test
    void runtimeErrorsHaveStructuredDiagnostics() {
        PbcModule module = compile("def overflow():\n    return 9223372036854775807 + 1\ndef zero():\n    return 1 / 0\ndef typeError():\n    return True + 1\ndef unbound():\n    x = y\n    y = 1\n    return x\ndef missing():\n    return unknown\n");
        assertFailure(VmExecutionStatus.FAILED, "OVERFLOW_ERROR",
                VirtualMachine.executeFunction(module, "overflow", List.of()));
        assertFailure(VmExecutionStatus.FAILED, "ZERO_DIVISION_ERROR",
                VirtualMachine.executeFunction(module, "zero", List.of()));
        assertFailure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                VirtualMachine.executeFunction(module, "typeError", List.of()));
        assertFailure(VmExecutionStatus.FAILED, "UNBOUND_LOCAL_ERROR",
                VirtualMachine.executeFunction(module, "unbound", List.of()));
        assertFailure(VmExecutionStatus.FAILED, "NAME_ERROR",
                VirtualMachine.executeFunction(module, "missing", List.of()));
    }

    @Test
    void instructionCallStackAndMemoryLimitsAreEnforced() {
        PbcModule arithmetic = compile("def f():\n    return 1 + 2\n");
        VmExecutionProfile instructionProfile = profile(2, 64, 256, 4_194_304);
        assertFailure(VmExecutionStatus.INSTRUCTION_LIMIT_EXCEEDED, "INSTRUCTION_LIMIT_EXCEEDED",
                VirtualMachine.executeFunction(arithmetic, "f", List.of(), instructionProfile));
        VmExecutionProfile stackProfile = profile(10_000, 64, 1, 4_194_304);
        assertFailure(VmExecutionStatus.OPERAND_STACK_LIMIT_EXCEEDED, "OPERAND_STACK_LIMIT_EXCEEDED",
                VirtualMachine.executeFunction(arithmetic, "f", List.of(), stackProfile));
        VmExecutionProfile memoryProfile = profile(10_000, 64, 256, 0);
        assertFailure(VmExecutionStatus.MEMORY_LIMIT_EXCEEDED, "MEMORY_LIMIT_EXCEEDED",
                VirtualMachine.executeFunction(arithmetic, "f", List.of(), memoryProfile));
    }

    @Test
    void callDepthLimitStopsGuestRecursion() {
        PbcModule module = compile("def recurse(n):\n    return recurse(n + 1)\n");
        VmExecutionProfile profile = profile(100_000, 2, 256, 4_194_304);
        assertFailure(VmExecutionStatus.CALL_DEPTH_EXCEEDED, "CALL_DEPTH_EXCEEDED",
                VirtualMachine.executeFunction(module, "recurse", List.of(runtime().integer(0)), profile));
    }

    @Test
    void attributesAreExplicitlyDeniedWithoutCapabilities() {
        PbcModule module = compile("x = \"hello\".upper\n");
        VmExecutionResult result = VirtualMachine.execute(module);
        assertFailure(VmExecutionStatus.UNSUPPORTED_FEATURE, "ATTRIBUTE_CAPABILITY_UNAVAILABLE", result);
    }

    @Test
    void repeatedExecutionIsDeterministicAndGlobalsAreSnapshots() {
        PbcModule module = compile("x = 1\ny = x + 2\ndef f():\n    return y\n");
        VmExecutionResult first = VirtualMachine.executeFunction(module, "f", List.of());
        VmExecutionResult second = VirtualMachine.executeFunction(module, "f", List.of());
        assertTrue(first.isSuccess(), first.diagnostics().toString());
        assertTrue(second.isSuccess(), second.diagnostics().toString());
        assertEquals(first.status(), second.status());
        assertEquals(first.valueOrThrow().toString(), second.valueOrThrow().toString());
        assertEquals(first.globals().keySet(), second.globals().keySet());
        assertInt(3, first);
    }

    @Test
    void invalidPbcIsRejectedBeforeExecution() {
        PbcModule invalid = moduleWithCode(new byte[] {0}, 1, 0, 0, 0);
        VmExecutionResult result = VirtualMachine.execute(invalid);
        assertEquals(VmExecutionStatus.VERIFICATION_FAILED, result.status());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("PBC_OPCODE_UNKNOWN")));
        assertTrue(result.globals().isEmpty());
    }

    @Test
    void validButUnsupportedOpcodeFailsExplicitly() {
        // LOAD_NONE, LOAD_NONE, APPEND_LIST, HALT: a verifier-valid module whose APPEND_LIST
        // opcode (0x44) is defined in PBC v1.0 but not yet implemented by the VM.
        byte[] code = new byte[] {0x02, 0x02, 0x44, (byte) 0x91};
        PbcModule module = moduleWithCode(code, 4, 2, 0, 0);
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        assertFailure(VmExecutionStatus.UNSUPPORTED_INSTRUCTION, "UNSUPPORTED_OPCODE",
                VirtualMachine.execute(module));
    }

    @Test
    void schedulerInstructionIsNotExecutedSynchronously() {
        byte[] code = new byte[] {(byte) 0x90, (byte) 0x91};
        PbcModule module = moduleWithCode(code, 2, 0, 8, 8);
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        assertFailure(VmExecutionStatus.UNSUPPORTED_FEATURE, "SCHEDULER_UNAVAILABLE",
                VirtualMachine.execute(module));
    }

    @Test
    void numericBoundariesAndComparisonsAreExact() {
        PbcModule module = compile("def largeEquality():\n    return 9007199254740993 == 9007199254740992.0\ndef nanOrdering():\n    return (1e999 - 1e999) < 1\ndef power():\n    return 2 ** 10\ndef negativePower():\n    return 2 ** -2\ndef floorOverflow():\n    return (-9223372036854775807 - 1) // -1\ndef hugeRemainder():\n    return 1e308 % 3\ndef hugeFloor():\n    return 1e308 // 3\ndef subnormalRemainder():\n    return 5e-324 % 1e308\ndef mixedPower():\n    return 9007199254740993 ** 2.0\ndef mixedNegativePower():\n    return 9007199254740993 ** -2.0\n");
        assertBool(false, VirtualMachine.executeFunction(module, "largeEquality", List.of()));
        assertBool(false, VirtualMachine.executeFunction(module, "nanOrdering", List.of()));
        assertInt(1024, VirtualMachine.executeFunction(module, "power", List.of()));
        assertFloat(0.25, VirtualMachine.executeFunction(module, "negativePower", List.of()));
        assertFailure(VmExecutionStatus.FAILED, "OVERFLOW_ERROR",
                VirtualMachine.executeFunction(module, "floorOverflow", List.of()));
        assertFloat(2.0, VirtualMachine.executeFunction(module, "hugeRemainder", List.of()));
        assertRawFloat(0x7fc7bbef5d3a60d5L, VirtualMachine.executeFunction(module, "hugeFloor", List.of()));
        assertRawFloat(1L, VirtualMachine.executeFunction(module, "subnormalRemainder", List.of()));
        assertRawFloat(0x4690000000000001L, VirtualMachine.executeFunction(module, "mixedPower", List.of()));
        assertRawFloat(0x394ffffffffffffeL, VirtualMachine.executeFunction(module, "mixedNegativePower", List.of()));
    }

    @Test
    void signedZeroAndAllOrderingOperatorsArePreserved() {
        PbcModule module = compile("def negativeZero():\n    return -0.0\ndef mixedZero():\n    return -0.0 * 2\ndef mixedDivision():\n    return -0.0 / 2\ndef zeroNegativeExponent():\n    return 0.0 ** -0.0\ndef lessEqual():\n    return 2 <= 2\ndef greater():\n    return 3 > 2\ndef greaterEqual():\n    return 3 >= 3\n");
        assertRawFloat(Double.doubleToRawLongBits(-0.0), VirtualMachine.executeFunction(module, "negativeZero", List.of()));
        assertRawFloat(Double.doubleToRawLongBits(-0.0), VirtualMachine.executeFunction(module, "mixedZero", List.of()));
        assertRawFloat(Double.doubleToRawLongBits(-0.0), VirtualMachine.executeFunction(module, "mixedDivision", List.of()));
        assertFloat(1.0, VirtualMachine.executeFunction(module, "zeroNegativeExponent", List.of()));
        assertBool(true, VirtualMachine.executeFunction(module, "lessEqual", List.of()));
        assertBool(true, VirtualMachine.executeFunction(module, "greater", List.of()));
        assertBool(true, VirtualMachine.executeFunction(module, "greaterEqual", List.of()));
    }

    @Test
    void collectionBuiltinsAndFailFastIteratorsUseRuntimeValues() {
        PbcModule module = compile("def length(x):\n    return len(x)\ndef first(x):\n    return next(iter(x))\ndef nextValue(x):\n    return next(x)\n");
        ValueRuntime values = runtime();
        ListValue list = values.list(values.integer(4), values.integer(5));
        assertInt(2, VirtualMachine.executeFunction(module, "length", List.of(list)));
        assertInt(4, VirtualMachine.executeFunction(module, "first", List.of(list)));
        dev.powerup.runtime.IteratorValue iterator = values.iterator(list);
        list.add(values.integer(6));
        assertFailure(VmExecutionStatus.FAILED, "RUNTIME_ERROR",
                VirtualMachine.executeFunction(module, "nextValue", List.of(iterator)));
    }

    @Test
    void emptyProgramInstructionBudgetBoundaryIsExact() {
        PbcModule module = compile("");
        assertTrue(VirtualMachine.execute(module, profile(1, 64, 256, 4_194_304)).isSuccess());
        assertFailure(VmExecutionStatus.INSTRUCTION_LIMIT_EXCEEDED, "INSTRUCTION_LIMIT_EXCEEDED",
                VirtualMachine.execute(module, profile(0, 64, 256, 4_194_304)));
    }

    @Test
    void closureEnvironmentRetainsOnlyRequiredCapturedCells() {
        PbcModule module = compile("def outer():\n    x = 1\n    y = 2\n    def getX():\n        return x\n    def getY():\n        return y\n    return getX\nf = outer()\n");
        VmExecutionResult result = VirtualMachine.execute(module);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        VmClosure closure = assertInstanceOf(VmClosure.class, result.globals().get("f"));
        assertEquals(1, closure.environment().cells().size());
        assertTrue(closure.environment().cells().containsKey(0));
        assertFalse(closure.environment().cells().containsKey(1));
        assertInt(1, VirtualMachine.executeFunction(module, "f", List.of()));
    }

    @Test
    void nestedRecursiveClosureUsesItsCapturedBinding() {
        PbcModule module = compile("def outer():\n    def f(n):\n        if n <= 0:\n            return 0\n        return f(n - 1)\n    return f\nf = outer()\n");
        assertInt(0, VirtualMachine.executeFunction(module, "f", List.of(runtime().integer(3))));
    }

    @Test
    void hostCollectionArgumentsRespectExecutionLimits() {
        PbcModule module = compile("def length(x):\n    return len(x)\n");
        ValueRuntime values = runtime();
        ListValue list = values.list(values.integer(1), values.integer(2));
        VmExecutionProfile profile = new VmExecutionProfile(
                dev.powerup.runtime.pbc.PbcVerificationProfile.defaults(), 10_000, 64, 256, 4_194_304, 1, 64);
        assertFailure(VmExecutionStatus.MEMORY_LIMIT_EXCEEDED, "MEMORY_LIMIT_EXCEEDED",
                VirtualMachine.executeFunction(module, "length", List.of(list), profile));
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        Program program = parsed.program();
        CompilationResult compiled = Compiler.compile(program);
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid());
        return module;
    }

    private static PbcModule moduleWithCode(byte[] code, int instructionCount, long maxStack,
                                             long featureFlags, long resourceFlags) {
        long noName = 0xFFFFFFFFL;
        PbcModule.Function function = new PbcModule.Function(1, 0xFFFF, 0, 0, noName, 0, code.length,
                0, 0, 0, 0, 0, maxStack, 0, resourceFlags, noName, 0, 0, List.of(), List.of(), List.of(),
                List.of(), List.of());
        long headerSize = 32 + 20 * 6;
        long functionSize = 60;
        long codeOffset = headerSize + functionSize;
        long fileSize = codeOffset + code.length + 8;
        List<PbcModule.Section> sections = List.of(
                new PbcModule.Section(1, 1, headerSize, 0, 0, 0),
                new PbcModule.Section(2, 1, headerSize, 0, 0, 0),
                new PbcModule.Section(3, 1, headerSize, functionSize, 1, 0),
                new PbcModule.Section(4, 1, codeOffset, 0, 0, 0),
                new PbcModule.Section(5, 1, codeOffset, 0, 0, 0),
                new PbcModule.Section(6, 1, codeOffset, code.length, instructionCount, 0));
        PbcModule.Header header = new PbcModule.Header(0x0100, 0x0100, 0x0100, 0, featureFlags,
                headerSize, 6, 20, 0, 0);
        return new PbcModule(header, fileSize, sections, List.of(), List.of(), List.of(function), List.of(),
                List.of(), code, instructionCount);
    }

    private static ValueRuntime runtime() {
        return new ValueRuntime(new ResourceAccounting(1_000_000));
    }

    private static VmExecutionProfile profile(long instructions, int callDepth, int stack, long memory) {
        return new VmExecutionProfile(dev.powerup.runtime.pbc.PbcVerificationProfile.defaults(), instructions,
                callDepth, stack, memory, 1_000_000, 64);
    }

    private static void assertInt(long expected, VmExecutionResult result) {
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(expected, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
    }

    private static void assertFloat(double expected, VmExecutionResult result) {
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(expected, assertInstanceOf(dev.powerup.runtime.FloatValue.class, result.valueOrThrow()).value());
    }

    private static void assertRawFloat(long expectedBits, VmExecutionResult result) {
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(expectedBits, Double.doubleToRawLongBits(
                assertInstanceOf(dev.powerup.runtime.FloatValue.class, result.valueOrThrow()).value()));
    }

    private static void assertBool(boolean expected, VmExecutionResult result) {
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(expected, assertInstanceOf(dev.powerup.runtime.BooleanValue.class, result.valueOrThrow()).value());
    }

    private static void assertFailure(VmExecutionStatus status, String code, VmExecutionResult result) {
        assertEquals(status, result.status(), result.diagnostics().toString());
        assertFalse(result.isSuccess());
        assertTrue(result.value().isEmpty());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals(code)),
                result.diagnostics().toString());
    }
}
