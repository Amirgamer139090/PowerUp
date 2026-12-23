package dev.powerup.runtime.pbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.pbc.PbcV2Fixtures.FunctionSpec;
import dev.powerup.runtime.vm.VmExecutionResult;
import dev.powerup.runtime.vm.VmExecutionStatus;
import dev.powerup.runtime.vm.VirtualMachine;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PbcGeneratorVerifierTest {
    @Test
    void opcodeCollisionAuditReservesOnlyV2YieldValue() {
        Set<Integer> ids = new HashSet<>();
        for (PbcOpcode opcode : PbcOpcode.values()) {
            assertTrue(ids.add(opcode.id()), "Duplicate opcode " + opcode);
        }
        assertEquals(0x90, PbcOpcode.YIELD.id());
        assertEquals(0x91, PbcOpcode.HALT.id());
        assertEquals(0x92, PbcOpcode.YIELD_VALUE.id());
        assertSame(PbcOpcode.YIELD_VALUE, PbcOpcode.byId(0x92, PbcModule.FORMAT_V2));
        assertNull(PbcOpcode.byId(0x92, PbcModule.FORMAT_V1));
        assertNull(PbcOpcode.byId(0x92));
        assertNotNull(PbcOpcode.byId(0x90, PbcModule.FORMAT_V1));
    }

    @Test
    void validV2GeneratorMetadataSurvivesCodecRoundTrip() {
        PbcModule module = generatorModule(PbcModule.FORMAT_V2);
        PbcVerificationResult verification = PbcVerifier.verify(module);

        assertTrue(verification.isValid(), verification.diagnostics().toString());
        assertEquals(Set.of(1), verification.generatorFunctions());
        assertTrue(verification.isGeneratorFunction(1));
        assertFalse(verification.isGeneratorFunction(0));

        PbcEncodingResult encoded = PbcCodec.encode(module);
        assertTrue(encoded.isSuccess(), encoded.diagnostics().toString());
        PbcDecodingResult decoded = PbcCodec.decode(encoded.bytesOrThrow());
        assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
        assertEquals(Set.of(1), decoded.verification().orElseThrow().generatorFunctions());
    }

    @Test
    void ordinaryV2FunctionHasNoGeneratorMetadata() {
        PbcVerificationResult verification = PbcVerifier.verify(ordinaryModule(PbcModule.FORMAT_V2));

        assertTrue(verification.isValid(), verification.diagnostics().toString());
        assertTrue(verification.generatorFunctions().isEmpty());
    }

    @Test
    void nestedGeneratorDoesNotClassifyParentFunction() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("outer", "inner");
        int outerName = PbcV2Fixtures.nameIndex(names, "outer");
        FunctionSpec moduleFunction = PbcV2Fixtures.module(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.HALT)),
                List.of(new PbcModule.GlobalSlot(outerName, 1)));
        FunctionSpec outer = PbcV2Fixtures.nested(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 2),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)), 0, 0, outerName, List.of());
        FunctionSpec inner = PbcV2Fixtures.nested(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)), 1, 0,
                PbcV2Fixtures.nameIndex(names, "inner"), List.of());
        PbcModule module = PbcV2Fixtures.build(List.of(), names, List.of(moduleFunction, outer, inner),
                List.of(PbcModule.FunctionSignature.legacy(0), PbcModule.FunctionSignature.legacy(0),
                        PbcModule.FunctionSignature.legacy(0)), List.of(), PbcModule.FORMAT_V2);

        PbcVerificationResult verification = PbcVerifier.verify(module);
        assertTrue(verification.isValid(), verification.diagnostics().toString());
        assertEquals(Set.of(2), verification.generatorFunctions());
    }

    @Test
    void v1LanguageAndV1OpcodeAreRejected() {
        PbcVerificationResult verification = PbcVerifier.verify(generatorModule(PbcModule.FORMAT_V1));

        assertFalse(verification.isValid());
        assertHasCode(verification, PbcDiagnosticCodes.FEATURE_UNSUPPORTED);
        assertNull(PbcOpcode.byId(0x92, PbcModule.FORMAT_V1));
    }

    @Test
    void rawV1GeneratorOpcodeIsRejected() {
        PbcModule valid = v1Module(new byte[] {(byte) PbcOpcode.HALT.id()});
        assertTrue(PbcVerifier.verify(valid).isValid(), PbcVerifier.verify(valid).diagnostics().toString());

        PbcModule malformed = v1Module(new byte[] {(byte) PbcOpcode.YIELD_VALUE.id(),
                (byte) PbcOpcode.HALT.id()});
        PbcVerificationResult verification = PbcVerifier.verify(malformed);
        assertFalse(verification.isValid());
        assertHasCode(verification, PbcDiagnosticCodes.OPCODE_UNKNOWN);
    }

    @Test
    void truncatedGeneratorFunctionStreamIsRejected() {
        PbcModule original = generatorModule(PbcModule.FORMAT_V2);
        byte[] truncated = java.util.Arrays.copyOf(original.instructionStream(),
                original.instructionStream().length - 1);
        PbcVerificationResult verification = PbcVerifier.verify(withInstructionStream(original, truncated));

        assertFalse(verification.isValid());
        assertHasCode(verification, PbcDiagnosticCodes.FUNCTION_RANGE_INVALID);
    }

    @Test
    void moduleFunctionCannotContainGeneratorYield() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f");
        FunctionSpec moduleFunction = PbcV2Fixtures.module(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.HALT)), List.of());
        FunctionSpec function = PbcV2Fixtures.nested(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE), PbcV2Fixtures.ins(PbcOpcode.RETURN)),
                0, 0, 0, List.of());
        PbcModule module = PbcV2Fixtures.build(List.of(), names, List.of(moduleFunction, function),
                List.of(PbcModule.FunctionSignature.legacy(0), PbcModule.FunctionSignature.legacy(0)),
                List.of(), PbcModule.FORMAT_V2);

        PbcVerificationResult verification = PbcVerifier.verify(module);
        assertFalse(verification.isValid());
        assertHasCode(verification, PbcDiagnosticCodes.FUNCTION_METADATA_INVALID);
    }

    @Test
    void generatorYieldRequiresAnInputValue() {
        PbcModule original = generatorModule(PbcModule.FORMAT_V2);
        byte[] code = original.instructionStream();
        int nestedOffset = Math.toIntExact(original.functions().get(0).codeLength());
        code[nestedOffset] = (byte) PbcOpcode.YIELD_VALUE.id();
        code[nestedOffset + 1] = (byte) PbcOpcode.LOAD_NONE.id();
        code[nestedOffset + 2] = (byte) PbcOpcode.RETURN.id();
        code[nestedOffset + 3] = (byte) PbcOpcode.RETURN.id();
        PbcModule malformed = withInstructionStream(original, code);

        PbcVerificationResult verification = PbcVerifier.verify(malformed);
        assertFalse(verification.isValid());
        assertHasCode(verification, PbcDiagnosticCodes.STACK_UNDERFLOW);
    }

    @Test
    void generatorYieldCannotReplaceTerminalControlFlow() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f");
        FunctionSpec moduleFunction = PbcV2Fixtures.module(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.HALT)),
                List.of(new PbcModule.GlobalSlot(0, 1)));
        FunctionSpec function = PbcV2Fixtures.nested(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE), PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE)),
                0, 0, 0, List.of());
        PbcModule module = PbcV2Fixtures.build(List.of(), names, List.of(moduleFunction, function),
                List.of(PbcModule.FunctionSignature.legacy(0), PbcModule.FunctionSignature.legacy(0)),
                List.of(), PbcModule.FORMAT_V2);

        PbcVerificationResult verification = PbcVerifier.verify(module);
        assertFalse(verification.isValid(), verification.diagnostics().toString());
        assertTrue(verification.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.code().equals(PbcDiagnosticCodes.TERMINAL_INVALID)
                        || diagnostic.code().equals(PbcDiagnosticCodes.CFG_INVALID)),
                verification.diagnostics().toString());
    }

    @Test
    void vmRejectsGeneratorExecutionWithoutSuspendingFrames() {
        VmExecutionResult result = VirtualMachine.executeFunction(generatorModule(PbcModule.FORMAT_V2), "f", List.of());

        assertEquals(VmExecutionStatus.UNSUPPORTED_FEATURE, result.status());
        assertTrue(result.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().equals("GENERATOR_EXECUTION_UNAVAILABLE")),
                result.diagnostics().toString());
    }

    private static PbcModule generatorModule(int languageVersion) {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f");
        FunctionSpec moduleFunction = PbcV2Fixtures.module(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.HALT)),
                List.of(new PbcModule.GlobalSlot(0, 1)));
        FunctionSpec function = PbcV2Fixtures.nested(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)), 0, 0, 0, List.of());
        return PbcV2Fixtures.build(List.of(), names, List.of(moduleFunction, function),
                List.of(PbcModule.FunctionSignature.legacy(0), PbcModule.FunctionSignature.legacy(0)),
                List.of(), languageVersion);
    }

    private static PbcModule ordinaryModule(int languageVersion) {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f");
        FunctionSpec moduleFunction = PbcV2Fixtures.module(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.HALT)),
                List.of(new PbcModule.GlobalSlot(0, 1)));
        FunctionSpec function = PbcV2Fixtures.nested(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE), PbcV2Fixtures.ins(PbcOpcode.RETURN)),
                0, 0, 0, List.of());
        return PbcV2Fixtures.build(List.of(), names, List.of(moduleFunction, function),
                List.of(PbcModule.FunctionSignature.legacy(0), PbcModule.FunctionSignature.legacy(0)),
                List.of(), languageVersion);
    }

    private static PbcModule v1Module(byte[] code) {
        long noName = 0xFFFFFFFFL;
        PbcModule.Function function = new PbcModule.Function(1, 0xFFFF, 0, 0, noName, 0, code.length,
                0, 0, 0, 0, 0, 0, 0, 0, noName, 0, 0, List.of(), List.of(), List.of(), List.of(), List.of());
        int sectionCount = 6;
        long headerSize = 32L + 20L * sectionCount;
        long[] lengths = {0, 0, 60, 0, 0, code.length};
        long[] counts = {0, 0, 1, 0, 0, code.length};
        List<PbcModule.Section> sections = new java.util.ArrayList<>();
        long offset = headerSize;
        for (int index = 0; index < sectionCount; index++) {
            sections.add(new PbcModule.Section(index + 1, 1, offset, lengths[index], counts[index], 0));
            offset += lengths[index];
        }
        PbcModule.Header header = new PbcModule.Header(PbcModule.FORMAT_V1, PbcModule.FORMAT_V1,
                0x0100, 0, 0, headerSize, sectionCount, 20, 0, 0);
        return new PbcModule(header, headerSize + 60 + code.length + 8, sections, List.of(), List.of(),
                List.of(function), List.of(), List.of(), code, code.length);
    }

    private static PbcModule withInstructionStream(PbcModule module, byte[] code) {
        return new PbcModule(module.header(), module.fileSize(), module.sections(), module.constants(), module.names(),
                module.functions(), module.moduleRequirements(), module.exceptionRecords(), code,
                module.instructionCount(), module.optionalSectionPayloads(), module.signatures(), module.callDescriptors());
    }

    private static void assertHasCode(PbcVerificationResult result, String code) {
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals(code)),
                result.diagnostics().toString());
    }
}
