package dev.powerup.runtime.pbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class PbcVerifierTest {
    private static final long NO_NAME = 0xFFFFFFFFL;

    @Test
    void validMinimalModule() {
        PbcVerificationResult result = PbcVerifier.verify(module(instructions(instruction(0x91)), 0, 0,
                List.of(), List.of(), List.of(), List.of(), List.of()));
        assertTrue(result.isValid(), result.diagnostics().toString());
    }

    @Test
    void validArithmeticAndAssignment() {
        byte[] code = instructions(
                instruction(0x01, 0), instruction(0x01, 1), instruction(0x01, 2), instruction(0x22),
                instruction(0x20), instruction(0x16, 0), instruction(0x91));
        PbcModule module = module(code, 3, 0,
                List.of(PbcModule.Constant.integer(2), PbcModule.Constant.integer(3), PbcModule.Constant.integer(4)),
                List.of(PbcModule.Text.of("x")), List.of(), List.of(), List.of(globalFunction(code.length, 3, 0, 1)));
        assertTrue(PbcVerifier.verify(module).isValid());
    }

    @Test
    void validConditionalControlFlow() {
        byte[] code = instructions(
                instruction(0x01, 0), instruction(0x31, 10), instruction(0x01, 1), instruction(0x33, 5),
                instruction(0x01, 2), instruction(0x16, 0), instruction(0x91));
        PbcModule module = module(code, 1, 0,
                List.of(PbcModule.Constant.bool(true), PbcModule.Constant.integer(1), PbcModule.Constant.integer(2)),
                List.of(PbcModule.Text.of("x")), List.of(), List.of(), List.of(globalFunction(code.length, 1, 0, 1)));
        PbcVerificationResult result = PbcVerifier.verify(module);
        assertTrue(result.isValid(), result.diagnostics().toString());
    }

    @Test
    void validNestedClosureCapture() {
        byte[] moduleCode = instructions(instruction(0x60, 1), instruction(0x16, 0), instruction(0x91));
        byte[] outerCode = instructions(instruction(0x02), instruction(0x13, 0), instruction(0x60, 2),
                instruction(0x62));
        byte[] innerCode = instructions(instruction(0x14, 0), instruction(0x62));
        byte[] code = instructions(moduleCode, outerCode, innerCode);
        List<PbcModule.Text> names = List.of(PbcModule.Text.of("inner"), PbcModule.Text.of("outer"),
                PbcModule.Text.of("x"));
        PbcModule.Function moduleFunction = new PbcModule.Function(1, 0xFFFF, 0, 0, NO_NAME, 0, moduleCode.length,
                0, 0, 0, 1, 0, 1, 0, 4, NO_NAME, 0, 0, List.of(), List.of(), List.of(),
                List.of(new PbcModule.GlobalSlot(2, 1)), List.of());
        PbcModule.Function outer = nestedFunction(moduleCode.length, outerCode.length, 0, 1, 1, 4,
                List.of(new PbcModule.LocalSlot(2, 2)), List.of(new PbcModule.CellSlot(0, 0)), List.of());
        PbcModule.Function inner = nestedFunction(moduleCode.length + outerCode.length, innerCode.length, 1, 0, 1, 4,
                List.of(), List.of(), List.of(new PbcModule.FreeVariable(2, 1, 0)));
        PbcModule module = module(code, 1, 4, List.of(), names, List.of(), List.of(),
                List.of(moduleFunction, outer, inner));
        PbcVerificationResult result = PbcVerifier.verify(module);
        assertTrue(result.isValid(), result.diagnostics().toString());
    }

    @Test
    void validMultiLevelClosureForwarding() {
        byte[] moduleCode = instructions(instruction(0x60, 1), instruction(0x16, 0), instruction(0x91));
        byte[] outerCode = instructions(instruction(0x02), instruction(0x13, 0), instruction(0x60, 2),
                instruction(0x62));
        byte[] middleCode = instructions(instruction(0x14, 0), instruction(0x03), instruction(0x60, 3),
                instruction(0x62));
        byte[] innerCode = instructions(instruction(0x14, 0), instruction(0x62));
        byte[] code = instructions(moduleCode, outerCode, middleCode, innerCode);
        List<PbcModule.Text> names = List.of(PbcModule.Text.of("inner"), PbcModule.Text.of("middle"),
                PbcModule.Text.of("outer"), PbcModule.Text.of("x"));
        PbcModule.Function moduleFunction = new PbcModule.Function(1, 0xFFFF, 0, 0, NO_NAME, 0, moduleCode.length,
                0, 0, 0, 1, 0, 1, 0, 4, NO_NAME, 0, 0, List.of(), List.of(), List.of(),
                List.of(new PbcModule.GlobalSlot(3, 1)), List.of());
        int outerOffset = moduleCode.length;
        int middleOffset = outerOffset + outerCode.length;
        int innerOffset = middleOffset + middleCode.length;
        PbcModule.Function outer = nestedFunction(outerOffset, outerCode.length, 0, 2, 1, 4,
                List.of(new PbcModule.LocalSlot(3, 2)), List.of(new PbcModule.CellSlot(0, 0)), List.of());
        PbcModule.Function middle = nestedFunction(middleOffset, middleCode.length, 1, 1, 1, 4, List.of(), List.of(),
                List.of(new PbcModule.FreeVariable(3, 1, 0)));
        PbcModule.Function inner = nestedFunction(innerOffset, innerCode.length, 2, 0, 1, 4, List.of(), List.of(),
                List.of(new PbcModule.FreeVariable(3, 2, 0)));
        PbcVerificationResult result = PbcVerifier.verify(module(code, 1, 4, List.of(), names, List.of(), List.of(),
                List.of(moduleFunction, outer, middle, inner)));
        assertTrue(result.isValid(), result.diagnostics().toString());
    }

    @Test
    void invalidCaptureForwardingIsRejected() {
        byte[] moduleCode = instructions(instruction(0x60, 1), instruction(0x16, 0), instruction(0x91));
        byte[] outerCode = instructions(instruction(0x02), instruction(0x13, 0), instruction(0x60, 2),
                instruction(0x62));
        byte[] innerCode = instructions(instruction(0x14, 0), instruction(0x62));
        byte[] code = instructions(moduleCode, outerCode, innerCode);
        List<PbcModule.Text> names = List.of(PbcModule.Text.of("inner"), PbcModule.Text.of("outer"),
                PbcModule.Text.of("x"));
        PbcModule.Function moduleFunction = new PbcModule.Function(1, 0xFFFF, 0, 0, NO_NAME, 0, moduleCode.length,
                0, 0, 0, 1, 0, 1, 0, 4, NO_NAME, 0, 0, List.of(), List.of(), List.of(),
                List.of(new PbcModule.GlobalSlot(2, 1)), List.of());
        PbcModule.Function outer = nestedFunction(moduleCode.length, outerCode.length, 0, 1, 1, 4,
                List.of(new PbcModule.LocalSlot(2, 2)), List.of(new PbcModule.CellSlot(0, 0)), List.of());
        PbcModule.Function inner = nestedFunction(moduleCode.length + outerCode.length, innerCode.length, 1, 0, 1, 4,
                List.of(), List.of(), List.of(new PbcModule.FreeVariable(2, 1, 1)));
        PbcVerificationResult result = PbcVerifier.verify(module(code, 1, 4, List.of(), names, List.of(), List.of(),
                List.of(moduleFunction, outer, inner)));
        assertHasCode(result, PbcDiagnosticCodes.CAPTURE_INVALID);
    }

    @Test
    void validExceptionHandler() {
        byte[] code = instructions(instruction(0x70, 0), instruction(0x02), instruction(0x72), instruction(0x02),
                instruction(0x03), instruction(0x03), instruction(0x91));
        PbcModule.ExceptionRecord exception = new PbcModule.ExceptionRecord(0, 0, 0, 7, 7, NO_NAME, NO_NAME, 0);
        PbcModule.Function function = exceptionModuleFunction(code.length, 2, 1, 0, 1);
        PbcVerificationResult result = PbcVerifier.verify(module(code, 2, 1, List.of(), List.of(), List.of(),
                List.of(exception), List.of(function)));
        assertTrue(result.isValid(), result.diagnostics().toString());
    }

    @Test
    void validFinallyHandler() {
        byte[] code = instructions(instruction(0x71, 0), instruction(0x02), instruction(0x03), instruction(0x02),
                instruction(0x03), instruction(0x73), instruction(0x91));
        PbcModule.ExceptionRecord exception = new PbcModule.ExceptionRecord(0, 1, 0, 7, 7, 10, NO_NAME, 0);
        PbcModule.Function function = exceptionModuleFunction(code.length, 1, 1, 0, 1);
        PbcVerificationResult result = PbcVerifier.verify(module(code, 1, 1, List.of(), List.of(), List.of(),
                List.of(exception), List.of(function)));
        assertTrue(result.isValid(), result.diagnostics().toString());
    }

    @Test
    void validForIterFinallyExit() {
        byte[] code = instructions(instruction(0x71, 0), instruction(0x02), instruction(0x52, 7),
                instruction(0x03), instruction(0x03), instruction(0x33, 0), instruction(0x02), instruction(0x03),
                instruction(0x73), instruction(0x91));
        PbcModule.ExceptionRecord exception = new PbcModule.ExceptionRecord(0, 1, 0, 18, 18, 21, NO_NAME, 0);
        PbcModule.Function function = exceptionModuleFunction(code.length, 2, 1, 0, 1);
        PbcVerificationResult result = PbcVerifier.verify(module(code, 2, 1, List.of(), List.of(), List.of(),
                List.of(exception), List.of(function)));
        assertTrue(result.isValid(), result.diagnostics().toString());
    }

    @Test
    void extremeMalformedOffsetsReturnDiagnosticsInsteadOfThrowing() {
        byte[] code = instructions(instruction(0x91));
        PbcModule.ExceptionRecord exception = new PbcModule.ExceptionRecord(0, 0, Long.MIN_VALUE, Long.MAX_VALUE,
                Long.MIN_VALUE, NO_NAME, NO_NAME, 0);
        PbcModule.Function function = exceptionModuleFunction(code.length, 0, 1, 0, 1);
        PbcVerificationResult result = PbcVerifier.verify(module(code, 0, 1, List.of(), List.of(), List.of(),
                List.of(exception), List.of(function)));
        assertFalse(result.isValid());
        assertTrue(result.diagnostics().stream().allMatch(diagnostic -> diagnostic.offset() >= -1));
    }

    @Test
    void invalidExceptionRangeIsRejected() {
        byte[] code = instructions(instruction(0x70, 0), instruction(0x91));
        PbcModule.ExceptionRecord exception = new PbcModule.ExceptionRecord(0, 0, 0, 0, 2, NO_NAME, NO_NAME, 0);
        PbcModule.Function function = exceptionModuleFunction(code.length, 0, 1, 0, 1);
        PbcVerificationResult result = PbcVerifier.verify(module(code, 0, 1, List.of(), List.of(), List.of(),
                List.of(exception), List.of(function)));
        assertHasCode(result, PbcDiagnosticCodes.EXCEPTION_RANGE_INVALID);
    }

    @Test
    void inconsistentExceptionHandlerStackIsRejected() {
        byte[] code = instructions(instruction(0x01, 0), instruction(0x31, 11), instruction(0x70, 0),
                instruction(0x02), instruction(0x72), instruction(0x02), instruction(0x03), instruction(0x03),
                instruction(0x91), instruction(0x33, -9));
        PbcModule.ExceptionRecord exception = new PbcModule.ExceptionRecord(0, 0, 10, 7, 17, NO_NAME, NO_NAME, 0);
        PbcModule.Function function = exceptionModuleFunction(code.length, 2, 1, 0, 1);
        PbcVerificationResult result = PbcVerifier.verify(module(code, 2, 1,
                List.of(PbcModule.Constant.bool(false)), List.of(), List.of(), List.of(exception), List.of(function)));
        assertHasCode(result, PbcDiagnosticCodes.EXCEPTION_HANDLER_STACK);
    }

    @Test
    void inconsistentNormalStackMergeIsRejected() {
        byte[] code = instructions(instruction(0x01, 0), instruction(0x31, 6), instruction(0x02),
                instruction(0x33, 2), instruction(0x02), instruction(0x03), instruction(0x91));
        PbcVerificationResult result = PbcVerifier.verify(module(code, 1, 0,
                List.of(PbcModule.Constant.bool(false)), List.of(), List.of(), List.of(), List.of()));
        assertHasCode(result, PbcDiagnosticCodes.STACK_MERGE);
    }

    @Test
    void validForIterSuccessAndExhaustionHeights() {
        byte[] code = instructions(instruction(0x02), instruction(0x52, 2), instruction(0x03), instruction(0x03),
                instruction(0x91));
        PbcVerificationResult result = PbcVerifier.verify(module(code, 2, 0, List.of(), List.of(), List.of(), List.of(),
                List.of()));
        assertTrue(result.isValid(), result.diagnostics().toString());
    }

    @Test
    void returnWithExtraFrameValuesIsRejected() {
        byte[] moduleCode = instructions(instruction(0x60, 1), instruction(0x03), instruction(0x91));
        byte[] functionCode = instructions(instruction(0x02), instruction(0x02), instruction(0x62));
        byte[] code = instructions(moduleCode, functionCode);
        PbcModule.Function moduleFunction = new PbcModule.Function(1, 0xFFFF, 0, 0, NO_NAME, 0, moduleCode.length,
                0, 0, 0, 0, 0, 1, 0, 4, NO_NAME, 0, 0, List.of(), List.of(), List.of(), List.of(), List.of());
        PbcModule.Function nested = nestedFunction(moduleCode.length, functionCode.length, 0, 0, 2, 0, List.of(),
                List.of(), List.of());
        PbcVerificationResult result = PbcVerifier.verify(module(code, 1, 4, List.of(),
                List.of(PbcModule.Text.of("f")), List.of(), List.of(), List.of(moduleFunction, nested)));
        assertHasCode(result, PbcDiagnosticCodes.TERMINAL_INVALID);
    }

    @Test
    void validCollectionAndCallStackEffects() {
        byte[] listCode = instructions(instruction(0x01, 0), instruction(0x01, 1), instruction(0x40, 2),
                instruction(0x03), instruction(0x91));
        assertTrue(PbcVerifier.verify(module(listCode, 2, 0,
                List.of(PbcModule.Constant.integer(1), PbcModule.Constant.integer(2)), List.of(), List.of(), List.of(),
                List.of())).isValid());
        byte[] callCode = instructions(instruction(0x02), instruction(0x01, 0), instruction(0x61, 1),
                instruction(0x03), instruction(0x91));
        assertTrue(PbcVerifier.verify(module(callCode, 2, 0, List.of(PbcModule.Constant.integer(1)), List.of(),
                List.of(), List.of(), List.of())).isValid());
    }

    @Test
    void validRegisteredModuleImport() {
        byte[] code = instructions(instruction(0x80, 0), instruction(0x03), instruction(0x91));
        PbcModule.ModuleRequirement requirement = new PbcModule.ModuleRequirement(0, 1, 0, 0, 0, 0, List.of());
        PbcVerificationResult result = PbcVerifier.verify(module(code, 1, 2, List.of(),
                List.of(PbcModule.Text.of("powerup.system")), List.of(requirement), List.of(), List.of()));
        assertTrue(result.isValid(), result.diagnostics().toString());
    }

    @Test
    void ungrantedModuleCapabilityIsRejected() {
        byte[] code = instructions(instruction(0x80, 0), instruction(0x03), instruction(0x91));
        PbcModule.ModuleRequirement requirement = new PbcModule.ModuleRequirement(0, 1, 0, 1, 0, 0,
                List.of(1L));
        PbcVerificationResult result = PbcVerifier.verify(module(code, 1, 2, List.of(),
                List.of(PbcModule.Text.of("powerup.system"), PbcModule.Text.of("system")), List.of(requirement),
                List.of(), List.of()));
        assertHasCode(result, PbcDiagnosticCodes.CAPABILITY_NOT_GRANTED);
        PbcVerificationResult granted = PbcVerifier.verify(module(code, 1, 2, List.of(),
                List.of(PbcModule.Text.of("powerup.system"), PbcModule.Text.of("system")), List.of(requirement),
                List.of(), List.of()), PbcVerificationProfile.defaults().withGrantedCapabilities(java.util.Set.of("system")));
        assertTrue(granted.isValid(), granted.diagnostics().toString());
    }

    @Test
    void invalidLocalCellAndGlobalSlotsAreRejected() {
        byte[] localCode = instructions(instruction(0x10, 0), instruction(0x03), instruction(0x91));
        assertHasCode(PbcVerifier.verify(module(localCode, 1, 0, List.of(), List.of(), List.of(), List.of(), List.of())),
                PbcDiagnosticCodes.REFERENCE_INVALID);
        byte[] cellCode = instructions(instruction(0x12, 0), instruction(0x03), instruction(0x91));
        assertHasCode(PbcVerifier.verify(module(cellCode, 1, 4, List.of(), List.of(), List.of(), List.of(), List.of())),
                PbcDiagnosticCodes.REFERENCE_INVALID);
        byte[] globalCode = instructions(instruction(0x15, 0), instruction(0x03), instruction(0x91));
        assertHasCode(PbcVerifier.verify(module(globalCode, 1, 0, List.of(), List.of(), List.of(), List.of(), List.of())),
                PbcDiagnosticCodes.REFERENCE_INVALID);
    }

    @Test
    void malformedInstructionInUnreachableCodeIsStillDecoded() {
        byte[] code = instructions(instruction(0x33, 1), new byte[] {0}, instruction(0x91));
        PbcVerificationResult result = PbcVerifier.verify(module(code, 0, 0, List.of(), List.of(), List.of(), List.of(),
                List.of()));
        assertHasCode(result, PbcDiagnosticCodes.OPCODE_UNKNOWN);
    }

    @Test
    void constantAndInstructionLimitsAreEnforced() {
        byte[] constantCode = instructions(instruction(0x01, 0), instruction(0x03), instruction(0x91));
        PbcVerificationProfile constantProfile = PbcVerificationProfile.defaults().withLimits(
                PbcLimits.builder().maxConstants(0).build());
        assertHasCode(PbcVerifier.verify(module(constantCode, 1, 0, List.of(PbcModule.Constant.integer(1)), List.of(),
                List.of(), List.of(), List.of()), constantProfile), PbcDiagnosticCodes.CONSTANT_LIMIT);
        PbcVerificationProfile instructionProfile = PbcVerificationProfile.defaults().withLimits(
                PbcLimits.builder().maxInstructions(0).build());
        assertHasCode(PbcVerifier.verify(module(instructions(instruction(0x91)), 0, 0, List.of(), List.of(), List.of(),
                List.of(), List.of()), instructionProfile), PbcDiagnosticCodes.INSTRUCTION_LIMIT);
    }

    @Test
    void exactStackLimitBoundaryIsAccepted() {
        PbcVerificationProfile profile = PbcVerificationProfile.defaults().withLimits(
                PbcLimits.builder().maxStack(1).build());
        PbcVerificationResult result = PbcVerifier.verify(module(
                instructions(instruction(0x02), instruction(0x03), instruction(0x91)), 1, 0, List.of(), List.of(),
                List.of(), List.of(), List.of()), profile);
        assertTrue(result.isValid(), result.diagnostics().toString());
    }

    @Test
    void moduleAndResultAreDefensivelyImmutable() {
        byte[] code = instructions(instruction(0x91));
        List<PbcModule.Function> functions = new ArrayList<>();
        PbcModule module = module(code, 0, 0, List.of(), List.of(), List.of(), List.of(), functions);
        code[0] = 0;
        assertTrue(PbcVerifier.verify(module).isValid());
        PbcVerificationResult result = PbcVerifier.verify(module);
        assertThrows(UnsupportedOperationException.class, () -> result.diagnostics().add(
                new PbcDiagnostic(PbcDiagnosticCodes.HEADER_INVALID, "x", -1, -1)));
    }

    @Test
    void unknownOpcodeIsRejected() {
        PbcVerificationResult result = PbcVerifier.verify(module(instructions(instruction(0x00)), 0, 0,
                List.of(), List.of(), List.of(), List.of(), List.of()));
        assertHasCode(result, PbcDiagnosticCodes.OPCODE_UNKNOWN);
    }

    @Test
    void truncatedOperandIsRejectedAtInstructionOffset() {
        PbcVerificationResult result = PbcVerifier.verify(module(new byte[] {1, 0}, 0, 0,
                List.of(), List.of(), List.of(), List.of(), List.of()));
        assertHasCode(result, PbcDiagnosticCodes.OPERAND_TRUNCATED);
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.offset() == 0));
    }

    @Test
    void invalidConstantReferenceIsRejected() {
        byte[] code = instructions(instruction(0x01, 9), instruction(0x91));
        PbcVerificationResult result = PbcVerifier.verify(module(code, 1, 0, List.of(), List.of(), List.of(), List.of(),
                List.of(moduleFunction(code.length, 1, 0))));
        assertHasCode(result, PbcDiagnosticCodes.REFERENCE_INVALID);
    }

    @Test
    void stackUnderflowIsRejected() {
        byte[] code = instructions(instruction(0x03), instruction(0x91));
        PbcVerificationResult result = PbcVerifier.verify(module(code, 0, 0, List.of(), List.of(), List.of(), List.of(),
                List.of(moduleFunction(code.length, 0, 0))));
        assertHasCode(result, PbcDiagnosticCodes.STACK_UNDERFLOW);
    }

    @Test
    void jumpIntoOperandIsRejected() {
        byte[] code = instructions(instruction(0x33, 1), instruction(0x01, 0), instruction(0x91));
        PbcVerificationResult result = PbcVerifier.verify(module(code, 1, 0,
                List.of(PbcModule.Constant.integer(1)), List.of(), List.of(), List.of(), List.of(
                        moduleFunction(code.length, 1, 0))));
        assertHasCode(result, PbcDiagnosticCodes.JUMP_INVALID);
    }

    @Test
    void unreachableInstructionIsRejectedEvenWhenOtherPathsAreValid() {
        byte[] code = instructions(instruction(0x33, 1), instruction(0x02), instruction(0x91));
        PbcVerificationResult result = PbcVerifier.verify(module(code, 0, 0, List.of(), List.of(), List.of(), List.of(),
                List.of(moduleFunction(code.length, 0, 0))));
        assertHasCode(result, PbcDiagnosticCodes.UNREACHABLE_INSTRUCTION);
    }

    @Test
    void incorrectMaximumStackDeclarationIsRejected() {
        PbcVerificationResult result = PbcVerifier.verify(module(instructions(instruction(0x91)), 1, 0,
                List.of(), List.of(), List.of(), List.of(), List.of()));
        assertHasCode(result, PbcDiagnosticCodes.MAX_STACK_MISMATCH);
    }

    @Test
    void invalidFunctionRangeIsRejected() {
        PbcModule.Function function = moduleFunction(2, 0, 0);
        PbcVerificationResult result = PbcVerifier.verify(module(instructions(instruction(0x91)), 0, 0,
                List.of(), List.of(), List.of(), List.of(), List.of(function)));
        assertHasCode(result, PbcDiagnosticCodes.FUNCTION_RANGE_INVALID);
    }

    @Test
    void unsupportedFeatureBitsAreRejected() {
        PbcVerificationResult result = PbcVerifier.verify(module(instructions(instruction(0x91)), 0, 0x40,
                List.of(), List.of(), List.of(), List.of(), List.of()));
        assertHasCode(result, PbcDiagnosticCodes.FEATURE_UNSUPPORTED);
    }

    @Test
    void resourceLimitIsEnforced() {
        PbcVerificationProfile profile = PbcVerificationProfile.defaults().withLimits(
                PbcLimits.builder().maxStack(0).build());
        PbcVerificationResult result = PbcVerifier.verify(module(instructions(instruction(0x02), instruction(0x03),
                instruction(0x91)), 1, 0, List.of(), List.of(), List.of(), List.of(), List.of()), profile);
        assertHasCode(result, PbcDiagnosticCodes.STACK_LIMIT);
    }

    @Test
    void diagnosticsHaveDeterministicOrdering() {
        byte[] code = instructions(instruction(0x01, 9), instruction(0x01, 8), instruction(0x91));
        PbcVerificationResult first = PbcVerifier.verify(module(code, 2, 0, List.of(), List.of(), List.of(), List.of(),
                List.of(moduleFunction(code.length, 2, 0))));
        PbcVerificationResult second = PbcVerifier.verify(module(code, 2, 0, List.of(), List.of(), List.of(), List.of(),
                List.of(moduleFunction(code.length, 2, 0))));
        assertEquals(first.diagnostics(), second.diagnostics());
        List<PbcDiagnostic> sorted = new ArrayList<>(first.diagnostics());
        sorted.sort((left, right) -> {
            int comparison = Integer.compare(left.functionId(), right.functionId());
            if (comparison != 0) {
                return comparison;
            }
            comparison = Long.compare(left.offset(), right.offset());
            if (comparison != 0) {
                return comparison;
            }
            comparison = left.code().compareTo(right.code());
            return comparison != 0 ? comparison : left.message().compareTo(right.message());
        });
        assertEquals(sorted, first.diagnostics());
    }

    private static void assertHasCode(PbcVerificationResult result, String code) {
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals(code)),
                () -> "Expected " + code + " but got " + result.diagnostics());
        assertFalse(result.isValid());
    }

    private static PbcModule.Function moduleFunction(int codeLength, long maxStack, long resourceFlags) {
        return new PbcModule.Function(1, 0xFFFF, 0, 0, NO_NAME, 0, codeLength, 0, 0, 0, 0, 0, maxStack, 0,
                resourceFlags, NO_NAME, 0, 0, List.of(), List.of(), List.of(), List.of(), List.of());
    }

    private static PbcModule.Function exceptionModuleFunction(int codeLength, long maxStack, long resourceFlags,
            long exceptionStart, int exceptionCount) {
        return new PbcModule.Function(1, 0xFFFF, 0, 0, NO_NAME, 0, codeLength, 0, 0, 0, 0, 0, maxStack, 0,
                resourceFlags, exceptionStart, exceptionCount, 0, List.of(), List.of(), List.of(), List.of(), List.of());
    }

    private static PbcModule.Function nestedFunction(int codeOffset, int codeLength, int parent, int nameIndex,
            long maxStack, long resourceFlags, List<PbcModule.LocalSlot> localSlots,
            List<PbcModule.CellSlot> cellSlots, List<PbcModule.FreeVariable> freeVariables) {
        return new PbcModule.Function(0, parent, 0, 0, nameIndex, codeOffset, codeLength, localSlots.size(),
                cellSlots.size(), freeVariables.size(), 0, 0, maxStack, 1, resourceFlags, NO_NAME, 0, 0, localSlots,
                cellSlots, freeVariables, List.of(), List.of());
    }

    private static PbcModule.Function globalFunction(int codeLength, long maxStack, long resourceFlags,
            int globalCount) {
        return new PbcModule.Function(1, 0xFFFF, 0, 0, NO_NAME, 0, codeLength, 0, 0, 0, globalCount, 0, maxStack, 0,
                resourceFlags, NO_NAME, 0, 0, List.of(), List.of(), List.of(),
                List.of(new PbcModule.GlobalSlot(0, 1)), List.of());
    }

    private static PbcModule module(byte[] code, long maxStack, long featureFlags, List<PbcModule.Constant> constants,
            List<PbcModule.Text> names, List<PbcModule.ModuleRequirement> requirements,
            List<PbcModule.ExceptionRecord> exceptions, List<PbcModule.Function> functions) {
        if (functions.isEmpty()) {
            functions = List.of(moduleFunction(code.length, maxStack, featureFlags & 0xF));
        }
        int sectionCount = 6;
        long headerSize = 32L + 20L * sectionCount;
        long[] lengths = {constantPayloadSize(constants), namePayloadSize(names), functionPayloadSize(functions),
                requirementPayloadSize(requirements), exceptions.size() * 28L, code.length};
        long fileSize = headerSize;
        for (long length : lengths) {
            fileSize += length;
        }
        fileSize += 8;
        List<PbcModule.Section> sections = new ArrayList<>();
        long[] counts = {constants.size(), names.size(), functions.size(), requirements.size(), exceptions.size(), 0};
        long payloadOffset = headerSize;
        for (int index = 0; index < sectionCount; index++) {
            long count = index == 5 ? instructionCount(code) : counts[index];
            sections.add(new PbcModule.Section(index + 1, 1, payloadOffset, lengths[index], count, 0));
            payloadOffset += lengths[index];
        }
        PbcModule.Header header = new PbcModule.Header(0x0100, 0x0100, 0x0100, 0, featureFlags, headerSize,
                sectionCount, 20, 0, 0);
        return new PbcModule(header, fileSize, sections, constants, names, functions, requirements, exceptions, code,
                instructionCount(code));
    }

    private static long constantPayloadSize(List<PbcModule.Constant> constants) {
        long size = 0;
        for (PbcModule.Constant constant : constants) {
            size += switch (constant.kind()) {
                case 0 -> 1;
                case 1 -> 2;
                case 2, 3 -> 9;
                case 4 -> 5 + constant.stringValue().length();
                default -> 1;
            };
        }
        return size;
    }

    private static long namePayloadSize(List<PbcModule.Text> names) {
        long size = 0;
        for (PbcModule.Text name : names) {
            size += 4 + name.length();
        }
        return size;
    }

    private static long functionPayloadSize(List<PbcModule.Function> functions) {
        long size = 0;
        for (PbcModule.Function function : functions) {
            size += 60 + function.localCount() * 6 + function.cellCount() * 4 + function.freeCount() * 8;
            if (function.flags() == 1) {
                size += function.globalCount() * 6 + function.builtinCount() * 6;
            }
        }
        return size;
    }

    private static long requirementPayloadSize(List<PbcModule.ModuleRequirement> requirements) {
        long size = 0;
        for (PbcModule.ModuleRequirement requirement : requirements) {
            size += 16 + requirement.capabilityCount() * 4L;
        }
        return size;
    }

    private static int instructionCount(byte[] code) {
        int count = 0;
        int offset = 0;
        while (offset < code.length) {
            PbcOpcode opcode = PbcOpcode.byId(code[offset] & 0xFF);
            if (opcode == null) {
                return -1;
            }
            offset += 1 + opcode.operandBytes();
            count++;
        }
        return offset == code.length ? count : -1;
    }

    private static byte[] instructions(byte[]... instructions) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (byte[] instruction : instructions) {
            output.writeBytes(instruction);
        }
        return output.toByteArray();
    }

    private static byte[] instruction(int opcode, long... operands) {
        PbcOpcode operation = PbcOpcode.byId(opcode);
        if (operation == null) {
            return new byte[] {(byte) opcode};
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        output.write(opcode);
        for (int index = 0; index < operation.operandBytes(); index++) {
            int shift = 8 * (operation.operandBytes() - 1 - index);
            output.write((int) (operands[0] >>> shift) & 0xFF);
        }
        return output.toByteArray();
    }
}
