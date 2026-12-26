package dev.powerup.compiler;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.SourceLocation;
import dev.powerup.language.ast.Ast;
import dev.powerup.language.ast.Ast.*;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.pbc.PbcLimits;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class CompilerTest {
    @Test
    void emptyProgramProducesVerifiedHaltModule() {
        PbcModule module = successful("");
        assertEquals(1, module.functions().size());
        assertEquals(1, module.instructionCount());
        assertArrayEquals(new byte[] {(byte) 0x91}, module.instructionStream());
        assertEquals(0, module.functions().get(0).maxStack());
    }

    @Test
    void arithmeticAssignmentUsesConstantsAndGlobalSlots() {
        PbcModule module = successful("x = 2 + 3 * 4\ny = x\n");
        assertEquals(List.of(2, 3, 4), module.constants().stream()
                .map(constant -> constant.integerValue().intValue()).toList());
        assertEquals(2, module.functions().get(0).globalCount());
        assertEquals(3, module.functions().get(0).maxStack());
        assertTrue(opcodes(module).containsAll(List.of(0x01, 0x22, 0x20, 0x16, 0x15, 0x91)));
    }

    @Test
    void literalsAndBasePrefixedIntegersAreDecoded() {
        PbcModule module = successful("a = 0x10\nb = 0b11\nc = 1_000\nd = 2.5\ne = True\nf = False\ng = None\n");
        assertTrue(module.constants().stream().anyMatch(constant -> constant.kind() == 2
                && constant.integerValue() == 16));
        assertTrue(module.constants().stream().anyMatch(constant -> constant.kind() == 2
                && constant.integerValue() == 3));
        assertTrue(module.constants().stream().anyMatch(constant -> constant.kind() == 2
                && constant.integerValue() == 1000));
        assertTrue(module.constants().stream().anyMatch(constant -> constant.kind() == 3
                && constant.floatBits() == Double.doubleToRawLongBits(2.5)));
        assertTrue(module.constants().stream().anyMatch(constant -> constant.kind() == 1
                && constant.booleanValue()));
        assertTrue(module.constants().stream().anyMatch(constant -> constant.kind() == 1
                && !constant.booleanValue()));
        assertTrue(module.constants().stream().noneMatch(constant -> constant.kind() == 0));
    }

    @Test
    void stringEscapesBecomeUnicodeConstants() {
        PbcModule module = successful("x = \"A\\n\\u03C0\\U0001F600\"\n");
        PbcModule.Constant constant = module.constants().stream()
                .filter(candidate -> candidate.kind() == 4).findFirst().orElseThrow();
        assertEquals("A\nπ😀", new String(constant.stringValue().utf8(), java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    void shortCircuitExpressionsAndConditionalsVerify() {
        successful("x = 1 and 2\ny = 0 or 3\nif x > 1:\n    y = 4\nelif y == 3:\n    y = 5\nelse:\n    y = 6\n");
    }

    @Test
    void whileAndForLoopsWithBreakAndContinueVerify() {
        successful("while 1:\n    x = 1\n    if x:\n        continue\n    break\nfor x in y:\n    if x:\n        continue\n    break\n");
    }

    @Test
    void functionsCallsParametersAndImplicitReturnVerify() {
        PbcModule module = successful("def add(a, b):\n    return a + b\nx = add(1, 2)\ndef empty():\n    pass\n");
        assertEquals(3, module.functions().size());
        PbcModule.Function add = module.functions().get(1);
        assertEquals(2, add.parameterCount());
        assertEquals(2, add.localCount());
        assertEquals(1, add.localSlots().get(0).flags() & 1);
        assertEquals(1, add.localSlots().get(1).flags() & 1);
        assertTrue(opcodes(module).contains(0x61));
        assertTrue(opcodes(module).contains(0x62));
    }

    @Test
    void nestedAndMultiLevelClosuresVerifyWithForwarding() {
        PbcModule module = successful("def outer():\n    x = 1\n    def middle():\n        def inner():\n            return x\n        return inner\n    return middle\n");
        assertEquals(4, module.functions().size());
        PbcModule.Function outer = module.functions().get(1);
        PbcModule.Function middle = module.functions().get(2);
        PbcModule.Function inner = module.functions().get(3);
        assertEquals(1, outer.cellCount());
        assertEquals(1, middle.freeCount());
        assertEquals(1, inner.freeCount());
        assertEquals(1, middle.freeVariables().get(0).depth());
        assertEquals(2, inner.freeVariables().get(0).depth());
        assertEquals(outer.cellSlots().get(0).localSlot(), 0);
        assertEquals(middle.freeVariables().get(0).cellSlot(), inner.freeVariables().get(0).cellSlot());
    }

    @Test
    void globalsBuiltinsAndAttributesVerify() {
        PbcModule module = successful("def f():\n    return len + unknown\nx = f\ny = powerup.robot.move\n");
        PbcModule.Function moduleFunction = module.functions().get(0);
        assertTrue(moduleFunction.builtinCount() >= 1);
        assertTrue(moduleFunction.globalSlots().stream().anyMatch(slot -> slot.flags() == 0));
        assertTrue((module.header().featureFlags() & 2) != 0);
        assertTrue(opcodes(module).contains(0x17));
        assertTrue(opcodes(module).contains(0x81));
    }

    @Test
    void readBeforeAssignmentRemainsLocal() {
        PbcModule module = successful("def f():\n    x = y\n    y = 1\n    return x\n");
        assertEquals(0, module.functions().get(0).globalSlots().stream()
                .filter(slot -> slot.nameIndex() == nameIndex(module, "y")).count());
        assertEquals(2, module.functions().get(1).localCount());
    }

    @Test
    void validationAndLiteralFailuresDoNotPublishModules() {
        CompilationResult returnResult = compile("return 1\n");
        assertFalse(returnResult.isSuccess());
        assertTrue(returnResult.module().isEmpty());
        assertEquals(CompilationDiagnosticCodes.VALIDATION_FAILED, returnResult.diagnostics().get(0).code());
        CompilationResult literalResult = compile("x = 9223372036854775808\n");
        assertFalse(literalResult.isSuccess());
        assertEquals(CompilationDiagnosticCodes.INVALID_LITERAL, literalResult.diagnostics().get(0).code());
        CompilationResult plusResult = compile("x = +1\n");
        assertFalse(plusResult.isSuccess());
        assertEquals(CompilationDiagnosticCodes.UNSUPPORTED_AST, plusResult.diagnostics().get(0).code());
    }

    @Test
    void deterministicCompilationAndResourceLimits() {
        CompilationResult first = compile("x = 2 + 3 * 4\n");
        CompilationResult second = compile("x = 2 + 3 * 4\n");
        assertTrue(first.isSuccess(), first.diagnostics().toString());
        assertTrue(second.isSuccess(), second.diagnostics().toString());
        assertArrayEquals(first.moduleOrThrow().instructionStream(), second.moduleOrThrow().instructionStream());
        PbcVerificationProfile profile = PbcVerificationProfile.defaults().withLimits(
                PbcLimits.builder().maxStack(1).build());
        CompilationResult limited = Compiler.compile(program("x = 2 + 3 * 4\n"),
                new CompilerOptions(dev.powerup.language.BuiltinRegistry.defaults(), profile, 64));
        assertFalse(limited.isSuccess());
        assertTrue(limited.module().isEmpty());
    }

    @Test
    void unaryMinusNotAndEveryComparisonVerify() {
        PbcModule module = successful("a = -1\nb = not False\nc = 1 == 1\nd = 1 != 2\ne = 1 < 2\nf = 1 <= 2\ng = 2 > 1\nh = 2 >= 1\n");
        assertTrue(opcodes(module).containsAll(List.of(0x27, 0x30, 0x28, 0x29, 0x2A, 0x2B, 0x2C, 0x2D)));
        assertTrue(module.functions().get(0).maxStack() > 0);
    }

    @Test
    void nestedBlocksShadowingAndSiblingScopesVerify() {
        successful("def first():\n    x = 1\n    if x:\n        while x:\n            x = 2\n            break\n    return x\ndef second():\n    x = 3\n    return x\ny = first() + second()\n");
    }

    @Test
    void functionInsideLoopDoesNotCaptureLoopContext() {
        CompilationResult result = compile("while 1:\n    def f():\n        break\n");
        assertFalse(result.isSuccess());
        assertEquals(CompilationDiagnosticCodes.VALIDATION_FAILED, result.diagnostics().get(0).code());
        successful("while 1:\n    def f():\n        return 1\n    break\n");
    }

    @Test
    void callArgumentsAndAttributeChainsRetainEvaluationOrder() {
        PbcModule module = successful("result = factory(1, 2).next(3)\n");
        List<Integer> opcodes = opcodes(module);
        int call = opcodes.lastIndexOf(0x61);
        assertTrue(call > 0);
        assertTrue(module.functions().get(0).globalCount() >= 1);
        assertTrue(opcodes.contains(0x81));
    }

    @Test
    void jumpRelocationsTargetInstructionBoundariesInsideTheirFunction() {
        PbcModule module = successful("x = 0\nwhile x < 3:\n    if x == 1:\n        x = x + 1\n        continue\n    x = x + 1\nfor y in x:\n    if y:\n        break\n");
        List<DecodedInstruction> decoded = decoded(module);
        for (DecodedInstruction instruction : decoded) {
            if (instruction.opcode() != 0x31 && instruction.opcode() != 0x32
                    && instruction.opcode() != 0x33 && instruction.opcode() != 0x52) {
                continue;
            }
            long target = instruction.offset() + instruction.length() + instruction.operand();
            PbcModule.Function owner = module.functions().stream()
                    .filter(function -> target >= function.codeOffset()
                            && target < function.codeOffset() + function.codeLength())
                    .findFirst().orElseThrow();
            assertTrue(decoded.stream().anyMatch(candidate -> candidate.offset() == target));
            assertTrue(target >= owner.codeOffset() && target < owner.codeOffset() + owner.codeLength());
        }
    }

    @Test
    void canonicalNamesFunctionsAndDeterministicMetadata() {
        CompilationResult first = compile("def outer():\n    x = 1\n    def inner():\n        return x\n    return inner\n");
        CompilationResult second = compile("def outer():\n    x = 1\n    def inner():\n        return x\n    return inner\n");
        assertTrue(first.isSuccess(), first.diagnostics().toString());
        assertTrue(second.isSuccess(), second.diagnostics().toString());
        PbcModule left = first.moduleOrThrow();
        PbcModule right = second.moduleOrThrow();
        assertArrayEquals(left.instructionStream(), right.instructionStream());
        assertEquals(left.functions(), right.functions());
        assertEquals(names(left), names(right));
        List<String> sorted = new ArrayList<>(names(left));
        sorted.sort(CompilerTest::compareUtf8);
        assertEquals(sorted, names(left));
        assertEquals(3, left.functions().size());
        assertEquals("outer", name(left.functions().get(1).nameIndex(), left));
        assertEquals("inner", name(left.functions().get(2).nameIndex(), left));
    }

    @Test
    void diagnosticsHaveExactLocationsAndDeterministicOrdering() {
        CompilationResult first = compile("x = 1\nreturn 2\n");
        CompilationResult second = compile("x = 1\nreturn 2\n");
        assertFalse(first.isSuccess());
        assertEquals(first.diagnostics(), second.diagnostics());
        assertEquals(2, first.diagnostics().get(0).location().line());
        assertEquals(1, first.diagnostics().get(0).location().column());
        CompilationResult literal = compile("x = 9223372036854775808\n");
        assertEquals(1, literal.diagnostics().get(0).location().line());
        assertEquals(5, literal.diagnostics().get(0).location().column());
    }

    @Test
    void duplicateParametersProduceResolutionDiagnostics() {
        SourceLocation location = new SourceLocation(0, 1, 1);
        FunctionDefinition function = new FunctionDefinition(new Name("f", location),
                List.of(new Name("a", location), new Name("a", location)),
                List.of(new ReturnStatement(java.util.Optional.empty(), location)), location);
        CompilationResult result = Compiler.compile(new Program(List.of(function), location));
        assertFalse(result.isSuccess());
        assertEquals(CompilationDiagnosticCodes.RESOLUTION_FAILED, result.diagnostics().get(0).code());
        assertTrue(result.module().isEmpty());
    }

    @Test
    void invalidStringEscapeAndUnknownGlobalAreDistinguished() {
        CompilationResult invalid = compile("x = \"\\q\"\n");
        assertFalse(invalid.isSuccess());
        assertEquals(CompilationDiagnosticCodes.INVALID_LITERAL, invalid.diagnostics().get(0).code());
        PbcModule module = successful("x = missing\n");
        assertTrue(module.functions().get(0).globalSlots().stream().anyMatch(slot -> slot.flags() == 0));
    }

    @Test
    void successfulResultsAreDefensivelyImmutable() {
        CompilationResult result = compile("x = 1\n");
        assertTrue(result.isSuccess());
        PbcModule module = result.moduleOrThrow();
        byte[] original = module.instructionStream();
        byte[] copy = module.instructionStream();
        copy[0] = 0;
        assertArrayEquals(original, module.instructionStream());
        assertThrows(UnsupportedOperationException.class,
                () -> result.diagnostics().add(new CompilationDiagnostic(new SourceLocation(0, 1, 1),
                        CompilationDiagnosticCodes.INTERNAL_COMPILATION_ERROR, "x")));
    }

    @Test
    void deepNestedProgramsAndUnreachableCodeVerify() {
        successful("def outer(a):\n    x = a\n    def inner(b):\n        y = x + b\n        def deepest():\n            return y\n        return deepest\n    return inner\nresult = outer(1)(2)()\n");
        successful("def a():\n    x = 1\n    def b():\n        x = 2\n        def c():\n            return x\n        return c\n    return b\n");
        successful("for x in y:\n    for z in x:\n        if z:\n            break\n        continue\n");
        successful("if 1:\n    if 0:\n        x = 1\n    else:\n        x = 2\nelif 2:\n    x = 3\nelse:\n    x = 4\n");
        successful("def f():\n    return 1\n    x = 2\ndef g():\n    if 1:\n        return 1\n    else:\n        return 2\n");
        successful("x = 1 and 0 or 2\ny = (1 + 2) * (3 - 4)\n");
    }

    @Test
    void returnsInsideNestedForLoopsDiscardIteratorValues() {
        PbcModule module = successful("def first():\n    for x in y:\n        return x\ndef second():\n    for x in y:\n        for z in x:\n            return z\ndef third():\n    for x in y:\n        while 1:\n            return\n");
        assertEquals(4, module.functions().size());
        assertTrue(opcodes(module).contains(0x05));
    }

    private static PbcModule successful(String source) {
        CompilationResult result = compile(source);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        PbcModule module = result.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        return module;
    }

    private static CompilationResult compile(String source) {
        return Compiler.compile(program(source));
    }

    private static Program program(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        return parsed.program();
    }

    private static List<Integer> opcodes(PbcModule module) {
        return decoded(module).stream().map(DecodedInstruction::opcode).toList();
    }

    private static List<DecodedInstruction> decoded(PbcModule module) {
        List<DecodedInstruction> result = new ArrayList<>();
        byte[] code = module.instructionStream();
        int offset = 0;
        while (offset < code.length) {
            int opcode = code[offset] & 0xFF;
            int operands = operandBytes(opcode);
            assertTrue(offset + 1 + operands <= code.length);
            long operand = 0;
            for (int index = 0; index < operands; index++) {
                operand = (operand << 8) | (code[offset + 1 + index] & 0xFFL);
            }
            if (opcode == 0x31 || opcode == 0x32 || opcode == 0x33 || opcode == 0x52) {
                operand = (int) operand;
            }
            result.add(new DecodedInstruction(opcode, operand, offset, 1 + operands));
            offset += 1 + operands;
        }
        assertEquals(code.length, offset);
        return result;
    }

    private static int operandBytes(int opcode) {
        return switch (opcode) {
            case 0x05, 0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17, 0x40, 0x41, 0x60, 0x61, 0x80 -> 2;
            case 0x01, 0x31, 0x32, 0x33, 0x48, 0x52, 0x70, 0x71, 0x81 -> 4;
            default -> 0;
        };
    }

    private static List<String> names(PbcModule module) {
        return module.names().stream()
                .map(text -> new String(text.utf8(), java.nio.charset.StandardCharsets.UTF_8)).toList();
    }

    private static String name(long index, PbcModule module) {
        return new String(module.names().get((int) index).utf8(), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static int compareUtf8(String left, String right) {
        byte[] leftBytes = left.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] rightBytes = right.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        int common = Math.min(leftBytes.length, rightBytes.length);
        for (int index = 0; index < common; index++) {
            int comparison = Integer.compare(leftBytes[index] & 0xFF, rightBytes[index] & 0xFF);
            if (comparison != 0) {
                return comparison;
            }
        }
        return Integer.compare(leftBytes.length, rightBytes.length);
    }

    private record DecodedInstruction(int opcode, long operand, int offset, int length) {
    }

    private static long nameIndex(PbcModule module, String name) {
        for (int index = 0; index < module.names().size(); index++) {
            if (new String(module.names().get(index).utf8(), java.nio.charset.StandardCharsets.UTF_8).equals(name)) {
                return index;
            }
        }
        return -1;
    }
}
