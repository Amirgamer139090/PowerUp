package dev.powerup.runtime.pbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.pbc.PbcV2Fixtures.FunctionSpec;
import dev.powerup.runtime.pbc.PbcV2Fixtures.Instruction;
import java.util.List;
import org.junit.jupiter.api.Test;

class PbcV2VerifierTest {
    @Test
    void validV2ContainerRoundTripsCanonically() {
        PbcModule module = PbcV2Fixtures.verified(baseModule(PbcModule.FORMAT_V2,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 0, 0, 0, List.of())));
        PbcEncodingResult encoded = PbcCodec.encode(module);
        assertTrue(encoded.isSuccess(), encoded.diagnostics().toString());
        PbcDecodingResult decoded = PbcCodec.decode(encoded.bytesOrThrow());
        assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
        assertEquals(PbcModule.FORMAT_V2, decoded.moduleOrThrow().header().formatVersion());
        assertEquals(0x63, PbcOpcode.CALL_V2.id());
        assertNull(PbcOpcode.byId(0x63, PbcModule.FORMAT_V1));
    }

    @Test
    void reservedSignatureFlagIsRejected() {
        PbcModule module = baseModule(PbcModule.FORMAT_V2,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED | 2, 0, 0, 0, List.of()));
        assertHasCode(PbcVerifier.verify(module), PbcDiagnosticCodes.SIGNATURE_INVALID);
    }

    @Test
    void invalidVariadicDefaultCombinationIsRejected() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "x");
        FunctionSpec moduleFunction = PbcV2Fixtures.module(
                PbcV2Fixtures.code(PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                        PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1), PbcV2Fixtures.ins(PbcOpcode.POP),
                        PbcV2Fixtures.ins(PbcOpcode.HALT)), List.of());
        FunctionSpec function = PbcV2Fixtures.nested(
                PbcV2Fixtures.code(PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 0),
                        PbcV2Fixtures.ins(PbcOpcode.RETURN)),
                0, 1, 0, List.of(new PbcModule.LocalSlot(1, 1)));
        PbcModule module = PbcV2Fixtures.build(List.of(), names, List.of(moduleFunction, function),
                List.of(PbcModule.FunctionSignature.legacy(0),
                        new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0,
                                List.of(PbcModule.PARAM_VARIADIC_POSITIONAL | PbcModule.PARAM_HAS_DEFAULT))),
                List.of(), PbcModule.FORMAT_V2);
        assertHasCode(PbcVerifier.verify(module), PbcDiagnosticCodes.SIGNATURE_INVALID);
    }

    @Test
    void unreferencedInvalidCallDescriptorIsRejected() {
        PbcModule module = baseModule(PbcModule.FORMAT_V2,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 0, 0, 0, List.of()),
                new PbcModule.CallDescriptor(4, 0, 0, 0, List.of()));
        assertHasCode(PbcVerifier.verify(module), PbcDiagnosticCodes.CALL_DESCRIPTOR_INVALID);
    }

    @Test
    void invalidKeywordNameReferenceIsRejected() {
        PbcModule module = baseModule(PbcModule.FORMAT_V2,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 0, 0, 0, List.of()),
                new PbcModule.CallDescriptor(0, 0, 1, 0, List.of(99L)));
        assertHasCode(PbcVerifier.verify(module), PbcDiagnosticCodes.CALL_DESCRIPTOR_INVALID);
    }

    @Test
    void v1LanguageRejectsExtendedV2Signatures() {
        PbcModule module = baseModule(PbcModule.FORMAT_V1,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 0, 0, 0, List.of()));
        assertHasCode(PbcVerifier.verify(module), PbcDiagnosticCodes.FEATURE_UNSUPPORTED);
    }

    @Test
    void unsupportedVersionTruncationAndCrcCorruptionFailSafely() {
        PbcModule module = baseModule(PbcModule.FORMAT_V2,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 0, 0, 0, List.of()));
        byte[] encoded = PbcCodec.encode(module).bytesOrThrow();
        byte[] unsupported = encoded.clone();
        unsupported[4] = 0x7F;
        assertFalse(PbcCodec.decode(unsupported).isSuccess());
        assertFalse(PbcCodec.decode(java.util.Arrays.copyOf(encoded, encoded.length - 1)).isSuccess());
        byte[] corrupted = encoded.clone();
        corrupted[corrupted.length - 9] ^= 1;
        PbcDecodingResult result = PbcCodec.decode(corrupted);
        assertFalse(result.isSuccess());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().contains("CRC")),
                result.diagnostics().toString());
    }

    private static PbcModule baseModule(int languageVersion, PbcModule.FunctionSignature signature,
                                        PbcModule.CallDescriptor... descriptors) {
        List<Instruction> moduleCode = List.of(PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.POP), PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec moduleFunction = PbcV2Fixtures.module(PbcV2Fixtures.code(moduleCode.toArray(Instruction[]::new)),
                List.of());
        FunctionSpec function = PbcV2Fixtures.nested(
                PbcV2Fixtures.code(PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE), PbcV2Fixtures.ins(PbcOpcode.RETURN)),
                0, 0, 0, List.of());
        return PbcV2Fixtures.build(List.of(), PbcV2Fixtures.names("f"), List.of(moduleFunction, function),
                List.of(PbcModule.FunctionSignature.legacy(0), signature), List.of(descriptors), languageVersion);
    }

    private static void assertHasCode(PbcVerificationResult result, String code) {
        assertFalse(result.isValid(), result.diagnostics().toString());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals(code)),
                result.diagnostics().toString());
    }
}
