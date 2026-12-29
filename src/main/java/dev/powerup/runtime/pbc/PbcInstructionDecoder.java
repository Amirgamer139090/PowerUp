package dev.powerup.runtime.pbc;

import java.util.ArrayList;
import java.util.List;

final class PbcInstructionDecoder {
    private PbcInstructionDecoder() {
    }

    static DecodeResult decode(PbcModule module, PbcLimits limits, DiagnosticCollector diagnostics) {
        byte[] bytes = module.instructionStreamView();
        long declaredCount = module.instructionCount();
        if (declaredCount < 0 || declaredCount > limits.maxInstructions()) {
            diagnostics.report(PbcDiagnosticCodes.INSTRUCTION_LIMIT,
                    "Declared instruction count exceeds the configured limit", -1, -1);
        }
        boolean complete = true;
        if (bytes.length > limits.maxSectionSize()) {
            diagnostics.report(PbcDiagnosticCodes.SECTION_INVALID,
                    "Instruction stream exceeds the configured section size", -1, -1);
            complete = false;
        }
        int decodeLength = (int) Math.min(bytes.length, limits.maxSectionSize());
        int countLimit = (int) Math.min(limits.maxInstructions(), decodeLength);
        List<PbcInstruction> instructions = new ArrayList<>();
        int functionScan = (int) Math.min(module.functions().size(), limits.maxFunctions());
        List<PbcModule.Function> functions = module.functions().subList(0, functionScan);
        int offset = 0;
        while (offset < decodeLength && instructions.size() < countLimit) {
            int functionId = functionAtOffset(functions, offset);
            int opcodeId = bytes[offset] & 0xFF;
            PbcOpcode opcode = PbcOpcode.byId(opcodeId, module.header().formatVersion(), module.header().languageVersion());
            if (opcode == null) {
                diagnostics.report(PbcDiagnosticCodes.OPCODE_UNKNOWN,
                        "Unknown or reserved opcode 0x" + Integer.toHexString(opcodeId), functionId, offset);
                complete = false;
                break;
            }
            int length = 1 + opcode.operandBytes();
            if (length > decodeLength - offset) {
                diagnostics.report(PbcDiagnosticCodes.OPERAND_TRUNCATED,
                        "Truncated operand for " + opcode.name(), functionId, offset);
                complete = false;
                break;
            }
            long operand = 0;
            for (int index = 0; index < opcode.operandBytes(); index++) {
                operand = (operand << 8) | (bytes[offset + 1 + index] & 0xFFL);
            }
            if (opcode.isSignedJump()) {
                operand = (int) operand;
            }
            instructions.add(new PbcInstruction(opcode, -1, offset, length, operand,
                    opcode.operandBytes() != 0));
            offset += length;
        }
        if (instructions.size() >= countLimit && offset < decodeLength) {
            diagnostics.report(PbcDiagnosticCodes.INSTRUCTION_LIMIT,
                    "Instruction stream exceeds the configured instruction limit", -1, offset);
            complete = false;
        } else if (offset < decodeLength && complete) {
            diagnostics.report(PbcDiagnosticCodes.INSTRUCTION_TRAILING,
                    "Trailing or malformed instruction data", functionAtOffset(functions, offset), offset);
            complete = false;
        }
        if (declaredCount != instructions.size()) {
            diagnostics.report(PbcDiagnosticCodes.INSTRUCTION_COUNT_MISMATCH,
                    "Declared instruction count does not match decoded instructions", -1, -1);
            complete = false;
        }
        return new DecodeResult(List.copyOf(instructions), complete, offset);
    }

    private static int functionAtOffset(List<PbcModule.Function> functions, int offset) {
        for (int index = 0; index < functions.size(); index++) {
            PbcModule.Function function = functions.get(index);
            if (function.codeOffset() < 0 || function.codeLength() <= 0) {
                continue;
            }
            long end = function.codeOffset() + function.codeLength();
            if (end >= function.codeOffset() && offset >= function.codeOffset() && offset < end) {
                return index;
            }
        }
        return -1;
    }

    record DecodeResult(List<PbcInstruction> instructions, boolean complete, int nextOffset) {
    }
}
