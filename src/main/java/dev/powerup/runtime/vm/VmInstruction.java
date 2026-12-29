package dev.powerup.runtime.vm;

import dev.powerup.runtime.pbc.PbcOpcode;

final class VmInstruction {
    private final PbcOpcode opcode;
    private final long operand;
    private final long offset;
    private final int length;
    private int targetIndex = -1;

    VmInstruction(PbcOpcode opcode, long operand, long offset, int length) {
        this.opcode = opcode;
        this.operand = operand;
        this.offset = offset;
        this.length = length;
    }

    PbcOpcode opcode() {
        return opcode;
    }

    long operand() {
        return operand;
    }

    long offset() {
        return offset;
    }

    int length() {
        return length;
    }

    int targetIndex() {
        return targetIndex;
    }

    void targetIndex(int targetIndex) {
        this.targetIndex = targetIndex;
    }

    boolean isJump() {
        return opcode == PbcOpcode.JUMP || opcode == PbcOpcode.JUMP_IF_FALSE
                || opcode == PbcOpcode.JUMP_IF_TRUE || opcode == PbcOpcode.FOR_ITER;
    }
}
