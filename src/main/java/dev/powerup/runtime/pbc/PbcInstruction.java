package dev.powerup.runtime.pbc;

record PbcInstruction(PbcOpcode opcode, int functionId, long offset, int length, long operand,
                      boolean hasOperand) {
    PbcInstruction inFunction(int newFunctionId) {
        return new PbcInstruction(opcode, newFunctionId, offset, length, operand, hasOperand);
    }
}
