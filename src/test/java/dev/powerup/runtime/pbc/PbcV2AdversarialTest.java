package dev.powerup.runtime.pbc;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ParseResult;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.pbc.PbcV2Fixtures.FunctionSpec;
import dev.powerup.runtime.pbc.PbcV2Fixtures.Instruction;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;

class PbcV2AdversarialTest {
    @Test
    void deterministicValidSignatureSweepRoundTrips() {
        Random random = new Random(0x5147L);
        for (int iteration = 0; iteration < 32; iteration++) {
            PbcModule.FunctionSignature signature = randomValidSignature(random);
            PbcModule module = validMetadataModule(signature);
            PbcVerificationResult verification = PbcVerifier.verify(module);
            assertTrue(verification.isValid(), "iteration " + iteration + ": " + verification.diagnostics());
            PbcEncodingResult encoded = PbcCodec.encode(module);
            assertTrue(encoded.isSuccess(), encoded.diagnostics().toString());
            PbcDecodingResult decoded = PbcCodec.decode(encoded.bytesOrThrow());
            assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
            assertEquals(signature, decoded.moduleOrThrow().signatures().get(1));
        }
    }

    @Test
    void malformedMetadataAndInstructionReferencesAreAlwaysRejected() {
        PbcModule base = PbcV2Fixtures.verified(callModule());
        byte[] original = PbcCodec.encode(base).bytesOrThrow();
        int signatures = (int) section(base, PbcModule.SECTION_SIGNATURES).offset();
        int descriptors = (int) section(base, PbcModule.SECTION_CALL_DESCRIPTORS).offset();
        Random random = new Random(0xBAD5EEDL);
        for (int iteration = 0; iteration < 42; iteration++) {
            int action = iteration < 10 ? iteration : random.nextInt(10);
            byte[] bytes = original.clone();
            switch (action) {
                case 0 -> putU16(bytes, signatures + 8, u16(bytes, signatures + 8) | 2);
                case 1 -> putU16(bytes, signatures + 8 + 6, 1);
                case 2 -> putU16(bytes, signatures + 8 + 8, u16(bytes, signatures + 8 + 8) | 0x20);
                case 3 -> putU16(bytes, signatures + 8 + 4, 0);
                case 4 -> putU16(bytes, descriptors, 4);
                case 5 -> putU16(bytes, descriptors + 6, 1);
                case 6 -> putU32(bytes, descriptors + 8, 99);
                case 7 -> putU16(bytes, descriptors + 2, 1);
                case 8 -> putU16(bytes, descriptors + 4, 2);
                case 9 -> putU32(bytes, 3, 99);
                default -> throw new AssertionError();
            }
            repairCrcs(bytes);
            PbcDecodingResult result = PbcCodec.decode(bytes);
            assertFalse(result.isSuccess(), "action " + action + " was accepted");
            assertFalse(result.diagnostics().isEmpty());
        }
    }

    @Test
    void invalidSignatureOrderingAndDuplicateKeywordsAreRejected() {
        PbcModule.FunctionSignature invalidOrder = new PbcModule.FunctionSignature(
                PbcModule.SIGNATURE_EXTENDED, 2, 2, 0,
                List.of(PbcModule.PARAM_HAS_DEFAULT, 0));
        PbcModule orderingModule = validMetadataModule(invalidOrder);
        assertHasCode(PbcVerifier.verify(orderingModule), PbcDiagnosticCodes.SIGNATURE_INVALID);

        List<PbcModule.Text> names = PbcV2Fixtures.names("f");
        PbcModule.CallDescriptor duplicate = new PbcModule.CallDescriptor(0, 0, 2, 0, List.of(0L, 0L));
        PbcModule duplicateModule = metadataModule(
                List.of(PbcModule.FunctionSignature.legacy(0), PbcModule.FunctionSignature.legacy(0)),
                List.of(duplicate), 0, List.of(), names);
        assertHasCode(PbcVerifier.verify(duplicateModule), PbcDiagnosticCodes.CALL_DESCRIPTOR_INVALID);

        PbcModule.CallDescriptor invalidName = new PbcModule.CallDescriptor(0, 0, 1, 0, List.of(99L));
        PbcModule invalidNameModule = metadataModule(
                List.of(PbcModule.FunctionSignature.legacy(0), PbcModule.FunctionSignature.legacy(0)),
                List.of(invalidName), 0, List.of(), names);
        assertHasCode(PbcVerifier.verify(invalidNameModule), PbcDiagnosticCodes.CALL_DESCRIPTOR_INVALID);
    }

    @Test
    void structuralCorruptionAndVersionConfusionFailBeforeExecution() {
        PbcModule base = PbcV2Fixtures.verified(callModule());
        byte[] original = PbcCodec.encode(base).bytesOrThrow();

        byte[] duplicate = original.clone();
        putU16(duplicate, directoryOffset(base, 2), 1);
        repairFooter(duplicate);
        assertHasDecodeCode(duplicate, PbcDiagnosticCodes.SECTION_INVALID);

        byte[] overlap = original.clone();
        putU32(overlap, directoryOffset(base, 3) + 4, section(base, 2).offset());
        repairFooter(overlap);
        assertFalse(PbcCodec.decode(overlap).isSuccess());

        byte[] invalidLength = original.clone();
        putU32(invalidLength, directoryOffset(base, 3) + 8, 0xFFFFFFFFL);
        repairFooter(invalidLength);
        assertFalse(PbcCodec.decode(invalidLength).isSuccess());

        byte[] unsupportedFormat = original.clone();
        unsupportedFormat[4] = 0x7F;
        repairFooter(unsupportedFormat);
        assertHasDecodeCode(unsupportedFormat, PbcDiagnosticCodes.VERSION_UNSUPPORTED);

        byte[] unsupportedLanguage = original.clone();
        unsupportedLanguage[6] = 0x7F;
        repairFooter(unsupportedLanguage);
        assertHasDecodeCode(unsupportedLanguage, PbcDiagnosticCodes.VERSION_UNSUPPORTED);

        assertFalse(PbcCodec.decode(Arrays.copyOf(original, original.length - 1)).isSuccess());
    }

    @Test
    void v1GoldenRoundTripDoesNotAcquireV2Opcode() {
        PbcModule module = compileV1("x = 1\n");
        byte[] encoded = PbcCodec.encode(module).bytesOrThrow();
        PbcDecodingResult decoded = PbcCodec.decode(encoded);
        assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
        assertArrayEquals(encoded, PbcCodec.encode(decoded.moduleOrThrow()).bytesOrThrow());

        byte[] malformed = encoded.clone();
        malformed[(int) section(module, 6).offset()] = 0x63;
        repairCrcs(malformed);
        assertHasDecodeCode(malformed, PbcDiagnosticCodes.OPCODE_UNKNOWN);
    }

    private static PbcModule.FunctionSignature randomValidSignature(Random random) {
        int positional = random.nextInt(5);
        boolean variadicPositional = positional > 0 && random.nextBoolean();
        int declared = positional + random.nextInt(4);
        List<Integer> flags = new ArrayList<>();
        boolean defaultSeen = false;
        for (int index = 0; index < positional; index++) {
            if (variadicPositional && index == positional - 1) {
                flags.add(PbcModule.PARAM_VARIADIC_POSITIONAL);
                continue;
            }
            boolean hasDefault = defaultSeen || random.nextBoolean();
            int flag = hasDefault ? PbcModule.PARAM_HAS_DEFAULT : 0;
            if (random.nextBoolean()) {
                flag |= PbcModule.PARAM_POSITIONAL_ONLY;
            }
            flags.add(flag);
            defaultSeen |= hasDefault;
        }
        for (int index = positional; index < declared; index++) {
            if (index == declared - 1 && random.nextBoolean()) {
                flags.add(PbcModule.PARAM_VARIADIC_KEYWORD);
            } else {
                int flag = PbcModule.PARAM_KEYWORD_ONLY;
                if (random.nextBoolean()) {
                    flag |= PbcModule.PARAM_HAS_DEFAULT;
                }
                flags.add(flag);
            }
        }
        return new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, declared, positional, 0, flags);
    }

    private static PbcModule validMetadataModule(PbcModule.FunctionSignature signature) {
        int declared = signature.declaredParameterCount();
        int positional = signature.positionalParameterCount();
        List<String> nameValues = new ArrayList<>();
        nameValues.add("f");
        List<PbcModule.LocalSlot> locals = new ArrayList<>();
        for (int index = 0; index < declared; index++) {
            nameValues.add("p" + index);
        }
        List<PbcModule.Text> names = PbcV2Fixtures.names(nameValues.toArray(String[]::new));
        for (int index = 0; index < declared; index++) {
            locals.add(new PbcModule.LocalSlot(PbcV2Fixtures.nameIndex(names, "p" + index), index < positional ? 1 : 0));
        }
        return metadataModule(List.of(PbcModule.FunctionSignature.legacy(0), signature), List.of(), positional,
                locals, names);
    }

    private static PbcModule metadataModule(List<PbcModule.FunctionSignature> signatures,
                                             List<PbcModule.CallDescriptor> descriptors, int parameterCount,
                                             List<PbcModule.LocalSlot> locals, List<PbcModule.Text> names) {
        FunctionSpec moduleFunction = PbcV2Fixtures.module(
                PbcV2Fixtures.code(PbcV2Fixtures.ins(PbcOpcode.HALT)), List.of());
        FunctionSpec function = PbcV2Fixtures.nested(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE), PbcV2Fixtures.ins(PbcOpcode.RETURN)),
                0, parameterCount, PbcV2Fixtures.nameIndex(names, "f"), locals);
        return PbcV2Fixtures.build(List.of(), names, List.of(moduleFunction, function), signatures, descriptors,
                PbcModule.FORMAT_V2);
    }

    private static PbcModule callModule() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "p0");
        List<Instruction> moduleCode = List.of(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.CALL_V2, 0),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec moduleFunction = PbcV2Fixtures.module(PbcV2Fixtures.code(moduleCode.toArray(Instruction[]::new)),
                List.of());
        FunctionSpec function = PbcV2Fixtures.nested(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE), PbcV2Fixtures.ins(PbcOpcode.RETURN)),
                0, 1, PbcV2Fixtures.nameIndex(names, "f"),
                List.of(new PbcModule.LocalSlot(PbcV2Fixtures.nameIndex(names, "p0"), 1)));
        return PbcV2Fixtures.build(List.of(), names, List.of(moduleFunction, function),
                List.of(PbcModule.FunctionSignature.legacy(0),
                        new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0, List.of(0))),
                List.of(new PbcModule.CallDescriptor(0, 0, 1, 0,
                        List.of((long) PbcV2Fixtures.nameIndex(names, "f")))), PbcModule.FORMAT_V2);
    }

    private static PbcModule compileV1(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        Program program = parsed.program();
        CompilationResult compiled = Compiler.compile(program);
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        return module;
    }

    private static PbcModule.Section section(PbcModule module, int id) {
        return module.sections().stream().filter(section -> section.id() == id).findFirst().orElseThrow();
    }

    private static int directoryOffset(PbcModule module, int id) {
        for (int index = 0; index < module.sections().size(); index++) {
            if (module.sections().get(index).id() == id) {
                return 32 + index * 20;
            }
        }
        throw new IllegalArgumentException("Unknown section");
    }

    private static int u16(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF) << 8 | bytes[offset + 1] & 0xFF;
    }

    private static long u32(byte[] bytes, int offset) {
        return (long) (bytes[offset] & 0xFF) << 24 | (long) (bytes[offset + 1] & 0xFF) << 16
                | (long) (bytes[offset + 2] & 0xFF) << 8 | bytes[offset + 3] & 0xFF;
    }

    private static void putU16(byte[] bytes, int offset, int value) {
        bytes[offset] = (byte) (value >>> 8);
        bytes[offset + 1] = (byte) value;
    }

    private static void putU32(byte[] bytes, int offset, long value) {
        bytes[offset] = (byte) (value >>> 24);
        bytes[offset + 1] = (byte) (value >>> 16);
        bytes[offset + 2] = (byte) (value >>> 8);
        bytes[offset + 3] = (byte) value;
    }

    private static void repairCrcs(byte[] bytes) {
        int count = u16(bytes, 20);
        for (int index = 0; index < count; index++) {
            int entry = 32 + index * 20;
            long offset = u32(bytes, entry + 4);
            long length = u32(bytes, entry + 8);
            CRC32 crc = new CRC32();
            crc.update(bytes, (int) offset, (int) length);
            putU32(bytes, entry + 16, crc.getValue());
        }
        repairFooter(bytes);
    }

    private static void repairFooter(byte[] bytes) {
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, bytes.length - 4);
        putU32(bytes, bytes.length - 4, crc.getValue());
    }

    private static void assertHasCode(PbcVerificationResult result, String code) {
        assertFalse(result.isValid(), result.diagnostics().toString());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals(code)),
                result.diagnostics().toString());
    }

    private static void assertHasDecodeCode(byte[] bytes, String code) {
        PbcDecodingResult result = PbcCodec.decode(bytes);
        assertFalse(result.isSuccess(), result.diagnostics().toString());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals(code)),
                result.diagnostics().toString());
    }
}
