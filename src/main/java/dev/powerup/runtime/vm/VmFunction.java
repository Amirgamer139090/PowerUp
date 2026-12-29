package dev.powerup.runtime.vm;

import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcOpcode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class VmFunction {
    private final int id;
    private final String name;
    private final PbcModule.Function metadata;
    private final List<VmInstruction> instructions;
    private final Map<Long, Integer> instructionIndexes;

    VmFunction(int id, String name, PbcModule.Function metadata, List<VmInstruction> instructions) {
        this.id = id;
        this.name = name;
        this.metadata = metadata;
        this.instructions = List.copyOf(instructions);
        this.instructionIndexes = new HashMap<>();
        for (int index = 0; index < this.instructions.size(); index++) {
            instructionIndexes.put(this.instructions.get(index).offset(), index);
        }
    }

    int id() {
        return id;
    }

    String name() {
        return name;
    }

    PbcModule.Function metadata() {
        return metadata;
    }

    List<VmInstruction> instructions() {
        return instructions;
    }

    VmInstruction instruction(int index) {
        return instructions.get(index);
    }

    int instructionCount() {
        return instructions.size();
    }

    boolean async() {
        return (metadata.flags() & 2) != 0;
    }

    boolean generator() {
        for (VmInstruction instruction : instructions) {
            if (instruction.opcode() == PbcOpcode.YIELD_VALUE) {
                return true;
            }
        }
        return false;
    }

    int targetIndex(VmInstruction instruction) {
        long next = instruction.offset() + instruction.length();
        long target = next + instruction.operand();
        return indexAtOffset(target);
    }

    int indexAtOffset(long offset) {
        Integer index = instructionIndexes.get(offset);
        if (index == null) {
            throw new IllegalStateException("Verified exception target is not an instruction boundary");
        }
        return index;
    }
}
