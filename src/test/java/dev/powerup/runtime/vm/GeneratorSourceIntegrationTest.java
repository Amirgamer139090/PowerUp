package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ParseResult;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.computer.SourceCompiler;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcDiagnosticCodes;
import dev.powerup.runtime.pbc.PbcEncodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcOpcode;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerificationResult;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.List;
import org.junit.jupiter.api.Test;

class GeneratorSourceIntegrationTest {
    @Test
    void sourceGeneratorSupportsNextAndForLoops() {
        VmExecutionResult result = execute("def numbers():\n"
                + "    yield 1\n"
                + "    yield 2\n"
                + "g = numbers()\n"
                + "first = next(g)\n"
                + "total = 0\n"
                + "for value in g:\n"
                + "    total = total + value\n"
                + "result = first + total\n");

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(1, intGlobal(result, "first"));
        assertEquals(2, intGlobal(result, "total"));
        assertEquals(3, intGlobal(result, "result"));
        assertEquals(PbcModule.FORMAT_V2, compile("def numbers():\n    yield 1\n").header().formatVersion());
    }

    @Test
    void sourceGeneratorSupportsBareYieldIterAndClose() {
        VmExecutionResult result = execute("def values():\n"
                + "    yield\n"
                + "    yield 7\n"
                + "g = values()\n"
                + "it = iter(g)\n"
                + "first = next(it)\n"
                + "closed = close(g)\n");

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertInstanceOf(NoneValue.class, result.globals().get("first"));
        assertInstanceOf(NoneValue.class, result.globals().get("closed"));
    }

    @Test
    void sourceGeneratorRetainsClosureAcrossOrdinaryFunctionCall() {
        VmExecutionResult result = execute("def outer():\n"
                + "    x = 5\n"
                + "    def inner():\n"
                + "        yield x\n"
                + "        yield x + 1\n"
                + "    return inner\n"
                + "g = outer()()\n"
                + "a = next(g)\n"
                + "b = next(g)\n");

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(5, intGlobal(result, "a"));
        assertEquals(6, intGlobal(result, "b"));
    }

    @Test
    void ordinaryFunctionConsumesNestedGenerator() {
        VmExecutionResult result = execute("def consume(step):\n"
                + "    def values():\n"
                + "        yield step\n"
                + "        yield step + 1\n"
                + "    g = values()\n"
                + "    first = next(iter(g))\n"
                + "    total = 0\n"
                + "    for value in g:\n"
                + "        total = total + value\n"
                + "    close(g)\n"
                + "    return first + total\n"
                + "result = consume(3)\n");

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(7, intGlobal(result, "result"));
    }

    @Test
    void sourceGeneratorIteratesNestedGenerator() {
        VmExecutionResult result = execute("def inner():\n"
                + "    yield 1\n"
                + "    yield 2\n"
                + "def outer():\n"
                + "    for value in inner():\n"
                + "        yield value\n"
                + "g = outer()\n"
                + "a = next(g)\n"
                + "b = next(g)\n");

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(1, intGlobal(result, "a"));
        assertEquals(2, intGlobal(result, "b"));
    }

    @Test
    void sourceGeneratorPreservesFinallyAcrossSuspension() {
        VmExecutionResult result = execute("def values():\n"
                + "    try:\n"
                + "        yield 1\n"
                + "    finally:\n"
                + "        yield 2\n"
                + "g = values()\n"
                + "a = next(g)\n"
                + "b = next(g)\n");

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(1, intGlobal(result, "a"));
        assertEquals(2, intGlobal(result, "b"));
    }

    @Test
    void sourceGeneratorBindsParametersAtCallTime() {
        VmExecutionResult result = execute("def values(x):\n"
                + "    yield x\n"
                + "g = values(42)\n"
                + "result = next(g)\n");

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
    }

    @Test
    void sourceGeneratorPreservesLocalsAndExceptionHandlers() {
        VmExecutionResult result = execute("def values():\n"
                + "    x = 4\n"
                + "    try:\n"
                + "        yield x\n"
                + "        x = 1 / 0\n"
                + "    except Exception:\n"
                + "        yield 99\n"
                + "    finally:\n"
                + "        yield x\n"
                + "g = values()\n"
                + "a = next(g)\n"
                + "b = next(g)\n"
                + "c = next(g)\n");

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(4, intGlobal(result, "a"));
        assertEquals(99, intGlobal(result, "b"));
        assertEquals(4, intGlobal(result, "c"));
    }

    @Test
    void sourceGeneratorCloseRunsFinally() {
        VmExecutionResult result = execute("def values():\n"
                + "    try:\n"
                + "        yield 1\n"
                + "    finally:\n"
                + "        pass\n"
                + "g = values()\n"
                + "first = next(g)\n"
                + "closed = close(g)\n");

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(1, intGlobal(result, "first"));
        assertInstanceOf(NoneValue.class, result.globals().get("closed"));
    }

    @Test
    void sourceGeneratorSupportsBreakAndContinue() {
        VmExecutionResult result = execute("def values():\n"
                + "    yield 1\n"
                + "    yield 2\n"
                + "    yield 3\n"
                + "g = values()\n"
                + "total = 0\n"
                + "for value in g:\n"
                + "    if value == 2:\n"
                + "        continue\n"
                + "    if value == 3:\n"
                + "        break\n"
                + "    total = total + value\n"
                + "result = total\n");

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(1, intGlobal(result, "result"));
    }

    @Test
    void sourceGeneratorDoesNotEmitSchedulerYield() {
        PbcModule module = compile("def f():\n    yield 1\n");
        boolean foundGeneratorYield = false;
        byte[] code = module.instructionStream();
        for (int functionId = 0; functionId < module.functions().size(); functionId++) {
            PbcModule.Function function = module.functions().get(functionId);
            int offset = Math.toIntExact(function.codeOffset());
            int end = Math.toIntExact(function.codeOffset() + function.codeLength());
            while (offset < end) {
                PbcOpcode opcode = PbcOpcode.byId(code[offset] & 0xFF, module.header().formatVersion());
                assertNotNull(opcode, "Unknown opcode in compiled generator module");
                assertTrue(opcode != PbcOpcode.YIELD, "Generator yield must not emit scheduler YIELD");
                if (functionId > 0 && opcode == PbcOpcode.YIELD_VALUE) {
                    foundGeneratorYield = true;
                }
                offset += 1 + opcode.operandBytes();
            }
        }
        assertTrue(foundGeneratorYield);
    }

    @Test
    void ordinarySourceRemainsV1WithoutV2Metadata() {
        PbcModule module = compile("def f():\n    return 1\n");

        assertEquals(PbcModule.FORMAT_V1, module.header().formatVersion());
        assertEquals(PbcModule.FORMAT_V1, module.header().languageVersion());
        assertEquals(6, module.sections().size());
        assertTrue(module.signatures().isEmpty());
        assertTrue(module.callDescriptors().isEmpty());
    }

    @Test
    void sourceGeneratorWithUnreachableYieldRemainsLazy() {
        VmExecutionResult result = execute("def empty():\n"
                + "    return\n"
                + "    yield 1\n"
                + "g = empty()\n"
                + "count = 0\n"
                + "for value in g:\n"
                + "    count = count + 1\n");

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(0, intGlobal(result, "count"));
    }

    @Test
    void sourceCompilerPipelineExecutesGenerator() {
        SourceCompilationResult compiled = SourceCompiler.compile(
                "def f():\n    yield 42\ng = f()\nresult = next(g)\n", "generator-source",
                VmExecutionProfile.defaults());

        assertTrue(compiled.success(), compiled.diagnostics().toString());
        VmExecutionResult result = VirtualMachine.execute(compiled.module());
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
    }

    @Test
    void failedGeneratorCloseChecksLimitsBeforeAllocation() {
        PbcModule module = compile("def values():\n"
                + "    yield 1\n"
                + "def caller():\n"
                + "    close(g)\n"
                + "g = values()\n"
                + "first = next(g)\n"
                + "caller()\n");
        VmExecutionProfile profile = new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000, 1, 256,
                4_194_304, 1_000_000, 64);
        VmExecutionSession session = VirtualMachine.createSession(module, profile).sessionOrThrow();
        VmExecutionContext context = session.context();
        long objectsBeforeClose = -1;
        VmExecutionSlice slice = null;

        for (int instruction = 0; instruction < 1_000; instruction++) {
            VmFrame frame = context.callStack().peek();
            if (frame != null && frame.function().name().equals("caller")
                    && frame.ip() < frame.function().instructionCount()
                    && frame.function().instruction(frame.ip()).opcode() == PbcOpcode.CALL) {
                objectsBeforeClose = context.heap().managedObjectCount();
            }
            slice = session.runSlice(1);
            if (slice.status() == VmSliceStatus.FAILED || slice.status() == VmSliceStatus.COMPLETED) {
                break;
            }
        }

        assertNotNull(slice);
        assertEquals(VmSliceStatus.FAILED, slice.status());
        assertEquals("CALL_DEPTH_EXCEEDED", slice.result().orElseThrow().diagnostics().get(0).code());
        assertTrue(objectsBeforeClose >= 0);
        assertEquals(objectsBeforeClose, context.heap().managedObjectCount());
        session.release();
        context.heap().validate();
    }

    @Test
    void unreachableYieldInsideExceptionRegionRemainsLazy() {
        VmExecutionResult result = execute("def empty():\n"
                + "    try:\n"
                + "        return\n"
                + "        yield 1\n"
                + "    finally:\n"
                + "        pass\n"
                + "g = empty()\n"
                + "count = 0\n"
                + "for value in g:\n"
                + "    count = count + 1\n");

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(0, intGlobal(result, "count"));
    }

    @Test
    void generatorReturnValueHasPreciseDiagnostic() {
        CompilationResult result = compileResult("def f():\n    yield 1\n    return 2\n");

        assertFalse(result.isSuccess());
        assertTrue(result.module().isEmpty());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().contains("GENERATOR_RETURN_VALUE_UNSUPPORTED")),
                result.diagnostics().toString());
    }

    @Test
    void compiledGeneratorRejectsSchedulerYieldSubstitution() {
        PbcModule module = compile("def values():\n    yield 1\n");
        byte[] code = module.instructionStream();
        int yieldOffset = findOpcode(module, PbcOpcode.YIELD_VALUE);
        assertTrue(yieldOffset >= 0);
        code[yieldOffset] = (byte) PbcOpcode.YIELD.id();

        PbcVerificationResult verification = PbcVerifier.verify(withInstructionStream(module, code));

        assertFalse(verification.isValid());
    }

    @Test
    void compiledBareYieldRejectsStackUnderflow() {
        PbcModule module = compile("def values():\n    yield\n");
        byte[] code = module.instructionStream();
        int yieldOffset = findOpcode(module, PbcOpcode.YIELD_VALUE);
        assertTrue(yieldOffset > 0);
        assertEquals(PbcOpcode.LOAD_NONE.id(), code[yieldOffset - 1] & 0xFF);
        code[yieldOffset - 1] = (byte) PbcOpcode.POP.id();

        PbcVerificationResult verification = PbcVerifier.verify(withInstructionStream(module, code));

        assertFalse(verification.isValid());
        assertTrue(verification.diagnostics().stream()
                .anyMatch(diagnostic -> PbcDiagnosticCodes.STACK_UNDERFLOW.equals(diagnostic.code())),
                verification.diagnostics().toString());
    }

    @Test
    void compiledGeneratorRejectsInvalidExceptionMetadata() {
        PbcModule module = compile("def values():\n"
                + "    try:\n"
                + "        yield 1\n"
                + "    finally:\n"
                + "        pass\n");
        assertFalse(module.exceptionRecords().isEmpty());
        PbcModule.ExceptionRecord record = module.exceptionRecords().getFirst();
        PbcModule.ExceptionRecord invalid = new PbcModule.ExceptionRecord(
                record.functionId(), record.kind(), record.protectedStart(), record.protectedLength(),
                0xFFFFFFFFL, record.cleanupOffset(), record.exceptionNameIndex(), record.reserved());

        PbcVerificationResult verification = PbcVerifier.verify(withExceptionRecords(module, List.of(invalid)));

        assertFalse(verification.isValid());
    }

    private static VmExecutionResult execute(String source) {
        return VirtualMachine.execute(compile(source));
    }

    private static CompilationResult compileResult(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertFalse(lexed.hasErrors(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        return Compiler.compile(parsed.program());
    }

    private static PbcModule compile(String source) {
        CompilationResult result = compileResult(source);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        PbcModule module = result.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        PbcEncodingResult encoded = PbcCodec.encode(module);
        assertTrue(encoded.isSuccess(), encoded.diagnostics().toString());
        PbcDecodingResult decoded = PbcCodec.decode(encoded.bytesOrThrow());
        assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
        return decoded.moduleOrThrow();
    }

    private static int findOpcode(PbcModule module, PbcOpcode target) {
        byte[] code = module.instructionStream();
        for (PbcModule.Function function : module.functions()) {
            int offset = Math.toIntExact(function.codeOffset());
            int end = Math.toIntExact(function.codeOffset() + function.codeLength());
            while (offset < end) {
                PbcOpcode opcode = PbcOpcode.byId(code[offset] & 0xFF, module.header().formatVersion());
                assertNotNull(opcode, "Unknown opcode in compiled module");
                if (opcode == target) {
                    return offset;
                }
                offset += 1 + opcode.operandBytes();
            }
        }
        return -1;
    }

    private static PbcModule withInstructionStream(PbcModule module, byte[] code) {
        return new PbcModule(module.header(), module.fileSize(), module.sections(), module.constants(), module.names(),
                module.functions(), module.moduleRequirements(), module.exceptionRecords(), code,
                module.instructionCount(), module.optionalSectionPayloads(), module.signatures(), module.callDescriptors());
    }

    private static PbcModule withExceptionRecords(PbcModule module, List<PbcModule.ExceptionRecord> records) {
        return new PbcModule(module.header(), module.fileSize(), module.sections(), module.constants(), module.names(),
                module.functions(), module.moduleRequirements(), records, module.instructionStream(),
                module.instructionCount(), module.optionalSectionPayloads(), module.signatures(), module.callDescriptors());
    }

    private static int intGlobal(VmExecutionResult result, String name) {
        return (int) assertInstanceOf(IntValue.class, result.globals().get(name)).value();
    }
}
