package dev.powerup.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationResult;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class CollectionCompilerTest {
    // Opcode IDs (PBC v1.0)
    private static final int LOAD_CONST = 0x01;
    private static final int LOAD_NONE = 0x02;
    private static final int POP = 0x03;
    private static final int STORE_GLOBAL = 0x16;
    private static final int LOAD_GLOBAL = 0x15;
    private static final int BUILD_LIST = 0x40;
    private static final int BUILD_DICT = 0x41;
    private static final int GET_ITEM = 0x42;
    private static final int SET_ITEM = 0x43;
    private static final int HALT = 0x91;

    @Test
    void listLiteralEmitsBuildListWithElementCount() {
        PbcModule module = successful("a = [1, 2, 3]\n");
        List<DecodedInstruction> code = decoded(module);
        DecodedInstruction build = find(code, BUILD_LIST);
        assertEquals(3, build.operand(), "BUILD_LIST operand must be the element count");
    }

    @Test
    void emptyListLiteralEmitsBuildListZero() {
        PbcModule module = successful("a = []\n");
        DecodedInstruction build = find(decoded(module), BUILD_LIST);
        assertEquals(0, build.operand());
    }

    @Test
    void dictLiteralEmitsBuildDictWithPairCount() {
        PbcModule module = successful("d = {\"a\": 1, \"b\": 2}\n");
        DecodedInstruction build = find(decoded(module), BUILD_DICT);
        assertEquals(2, build.operand(), "BUILD_DICT operand must be the pair count");
    }

    @Test
    void emptyDictLiteralEmitsBuildDictZero() {
        PbcModule module = successful("d = {}\n");
        DecodedInstruction build = find(decoded(module), BUILD_DICT);
        assertEquals(0, build.operand());
    }

    @Test
    void subscriptReadEmitsGetItem() {
        PbcModule module = successful("b = a[0]\n");
        List<DecodedInstruction> code = decoded(module);
        assertTrue(code.stream().anyMatch(i -> i.opcode() == GET_ITEM));
    }

    @Test
    void subscriptWriteEmitsSetItem() {
        PbcModule module = successful("a[1] = 9\n");
        List<DecodedInstruction> code = decoded(module);
        assertTrue(code.stream().anyMatch(i -> i.opcode() == SET_ITEM));
    }

    @Test
    void nestedListLiteralEmitsNestedBuildList() {
        PbcModule module = successful("m = [[1], [2, 3]]\n");
        long buildCount = decoded(module).stream().filter(i -> i.opcode() == BUILD_LIST).count();
        assertEquals(3, buildCount, "expected two inner BUILD_LIST plus one outer");
    }

    @Test
    void collectionProgramPassesVerifier() {
        PbcModule module = successful("a = [1, 2, 3]\na[0] = 9\nb = a[1]\nd = {\"k\": a}\n");
        assertTrue(PbcVerifier.verify(module).isValid());
    }

    @Test
    void maxStackAccountsForCollectionOperands() {
        // [1, 2, 3] pushes three values then BUILD_LIST collapses them to one.
        PbcModule module = successful("a = [1, 2, 3]\n");
        long maxStack = module.functions().get(0).maxStack();
        assertTrue(maxStack >= 3, "maxStack must reach the three pushed elements, was " + maxStack);
    }

    @Test
    void subscriptAssignmentStackEffectIsBalanced() {
        // object, index, value pushed (3) then SET_ITEM pops all three -> net zero for the statement.
        PbcModule module = successful("a = [1]\na[0] = 2\n");
        assertTrue(PbcVerifier.verify(module).isValid());
    }

    @Test
    void verifierRejectsListBuildStackUnderflow() {
        // BUILD_LIST 3 with only one value on the stack must be rejected.
        byte[] code = instructions(instruction(LOAD_NONE), instruction(BUILD_LIST, 3), instruction(HALT));
        PbcVerificationResult result = PbcVerifier.verify(minimalModule(code, 3));
        assertFalse(result.isValid(), "expected stack underflow rejection");
        assertTrue(hasDiagnostic(result, "STACK_UNDERFLOW"), result.diagnostics().toString());
    }

    @Test
    void verifierRejectsDictBuildStackUnderflow() {
        // BUILD_DICT 2 needs four stack values; provide only two.
        byte[] code = instructions(instruction(LOAD_NONE), instruction(LOAD_NONE),
                instruction(BUILD_DICT, 2), instruction(HALT));
        PbcVerificationResult result = PbcVerifier.verify(minimalModule(code, 4));
        assertFalse(result.isValid(), "expected stack underflow rejection");
        assertTrue(hasDiagnostic(result, "STACK_UNDERFLOW"), result.diagnostics().toString());
    }

    @Test
    void verifierRejectsGetItemStackUnderflow() {
        // GET_ITEM needs two stack values; provide only one.
        byte[] code = instructions(instruction(LOAD_NONE), instruction(GET_ITEM), instruction(HALT));
        PbcVerificationResult result = PbcVerifier.verify(minimalModule(code, 3));
        assertFalse(result.isValid(), "expected stack underflow rejection");
        assertTrue(hasDiagnostic(result, "STACK_UNDERFLOW"), result.diagnostics().toString());
    }

    @Test
    void verifierRejectsSetItemStackUnderflow() {
        // SET_ITEM needs three stack values; provide only two.
        byte[] code = instructions(instruction(LOAD_NONE), instruction(LOAD_NONE),
                instruction(SET_ITEM), instruction(HALT));
        PbcVerificationResult result = PbcVerifier.verify(minimalModule(code, 3));
        assertFalse(result.isValid(), "expected stack underflow rejection");
        assertTrue(hasDiagnostic(result, "STACK_UNDERFLOW"), result.diagnostics().toString());
    }

    @Test
    void verifierRejectsOversizedBuildListOperand() {
        // BUILD_LIST count above the collection item limit must be rejected.
        byte[] code = instructions(instruction(BUILD_LIST, 5000), instruction(HALT));
        PbcVerificationResult result = PbcVerifier.verify(minimalModule(code, 3));
        assertFalse(result.isValid(), "expected resource-limit rejection for oversized BUILD_LIST");
        assertTrue(hasDiagnostic(result, "RESOURCE_LIMIT"), result.diagnostics().toString());
    }

    @Test
    void verifierAcceptsWellFormedListModule() {
        // LOAD_NONE x3, BUILD_LIST 3, POP, HALT is a valid, balanced stack shape (max stack 3).
        byte[] code = instructions(instruction(LOAD_NONE), instruction(LOAD_NONE), instruction(LOAD_NONE),
                instruction(BUILD_LIST, 3), instruction(POP), instruction(HALT));
        PbcModule module = minimalModule(code, 3);
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
    }

    @Test
    void verifierAcceptsWellFormedDictModule() {
        // LOAD_NONE x4, BUILD_DICT 2, POP, HALT is a valid, balanced stack shape (max stack 4).
        byte[] code = instructions(instruction(LOAD_NONE), instruction(LOAD_NONE), instruction(LOAD_NONE),
                instruction(LOAD_NONE), instruction(BUILD_DICT, 2), instruction(POP), instruction(HALT));
        PbcModule module = minimalModule(code, 4);
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
    }

    private static boolean hasDiagnostic(PbcVerificationResult result, String codeFragment) {
        return result.diagnostics().stream().anyMatch(d -> d.code().contains(codeFragment));
    }

    // ---- helpers ----

    private static DecodedInstruction find(List<DecodedInstruction> code, int opcode) {
        return code.stream().filter(i -> i.opcode() == opcode).findFirst()
                .orElseThrow(() -> new AssertionError("opcode 0x" + Integer.toHexString(opcode) + " not found"));
    }

    private static PbcModule successful(String source) {
        CompilationResult result = Compiler.compile(program(source));
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        PbcModule module = result.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        return module;
    }

    private static Program program(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        return parsed.program();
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
            result.add(new DecodedInstruction(opcode, operand, offset, 1 + operands));
            offset += 1 + operands;
        }
        assertEquals(code.length, offset);
        return result;
    }

    private static int operandBytes(int opcode) {
        return switch (opcode) {
            case 0x05, 0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17, BUILD_LIST, BUILD_DICT, 0x60, 0x61, 0x80 -> 2;
            case LOAD_CONST, 0x31, 0x32, 0x33, 0x48, 0x52, 0x70, 0x71, 0x81 -> 4;
            default -> 0;
        };
    }

    private static byte[] instruction(int opcode, long... operands) {
        int operandBytes = operandBytes(opcode);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        output.write(opcode);
        long operand = operands.length == 0 ? 0 : operands[0];
        for (int index = 0; index < operandBytes; index++) {
            int shift = 8 * (operandBytes - 1 - index);
            output.write((int) (operand >>> shift) & 0xFF);
        }
        return output.toByteArray();
    }

    private static byte[] instructions(byte[]... parts) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            output.writeBytes(part);
        }
        return output.toByteArray();
    }

    private static final long NO_NAME = 0xFFFFFFFFL;

    private static PbcModule minimalModule(byte[] code, long maxStack) {
        PbcModule.Function function = new PbcModule.Function(1, 0xFFFF, 0, 0, NO_NAME, 0, code.length,
                0, 0, 0, 0, 0, maxStack, 0, 0, NO_NAME, 0, 0,
                List.of(), List.of(), List.of(), List.of(), List.of());
        List<PbcModule.Function> functions = List.of(function);
        int sectionCount = 6;
        long headerSize = 32L + 20L * sectionCount;
        long functionSize = 60; // single module function with all slot counts zero
        long[] lengths = {0, 0, functionSize, 0, 0, code.length};
        long fileSize = headerSize + functionSize + code.length + 8;
        List<PbcModule.Section> sections = new ArrayList<>();
        long[] counts = {0, 0, 1, 0, 0, 0};
        long payloadOffset = headerSize;
        for (int index = 0; index < sectionCount; index++) {
            long count = index == 5 ? instructionCount(code) : counts[index];
            sections.add(new PbcModule.Section(index + 1, 1, payloadOffset, lengths[index], count, 0));
            payloadOffset += lengths[index];
        }
        PbcModule.Header header = new PbcModule.Header(0x0100, 0x0100, 0x0100, 0, 0, headerSize,
                sectionCount, 20, 0, 0);
        return new PbcModule(header, fileSize, sections, List.of(), List.of(), functions, List.of(), List.of(),
                code, instructionCount(code));
    }

    private static int instructionCount(byte[] code) {
        int count = 0;
        int offset = 0;
        while (offset < code.length) {
            int opcode = code[offset] & 0xFF;
            offset += 1 + operandBytes(opcode);
            count++;
        }
        return offset == code.length ? count : -1;
    }

    private record DecodedInstruction(int opcode, long operand, int offset, int length) {
    }
}
