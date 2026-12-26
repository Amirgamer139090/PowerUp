package dev.powerup.runtime.vm;

import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcOpcode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class VmModuleView {
    private static final long NO_NAME = 0xFFFFFFFFL;
    private static final Map<Integer, PbcOpcode> OPCODES = new HashMap<>();

    static {
        for (PbcOpcode opcode : PbcOpcode.values()) {
            OPCODES.put(opcode.id(), opcode);
        }
    }

    private final PbcModule module;
    private final List<VmFunction> functions;
    private final List<String> names;
    private String moduleName;

    private VmModuleView(PbcModule module, List<VmFunction> functions, List<String> names) {
        this.module = module;
        this.functions = List.copyOf(functions);
        this.names = List.copyOf(names);
        this.moduleName = "";
    }

    void setModuleName(String name) {
        this.moduleName = name;
    }

    String moduleName() {
        return moduleName;
    }

    static VmModuleView decode(PbcModule module) {
        byte[] code = module.instructionStream();
        List<String> names = new ArrayList<>();
        for (PbcModule.Text text : module.names()) {
            names.add(new String(text.utf8(), StandardCharsets.UTF_8));
        }
        List<VmFunction> functions = new ArrayList<>();
        long decodedCount = 0;
        for (int functionId = 0; functionId < module.functions().size(); functionId++) {
            PbcModule.Function metadata = module.functions().get(functionId);
            int start = Math.toIntExact(metadata.codeOffset());
            int end = Math.toIntExact(metadata.codeOffset() + metadata.codeLength());
            if (start < 0 || end < start || end > code.length) {
                throw new IllegalArgumentException("Invalid verified function code range");
            }
            List<VmInstruction> instructions = new ArrayList<>();
            int offset = start;
            while (offset < end) {
                PbcOpcode opcode = PbcOpcode.byId(code[offset] & 0xFF, module.header().formatVersion(), module.header().languageVersion());
                if (opcode == null) {
                    throw new IllegalArgumentException("Unknown opcode in verified module");
                }
                int length = 1 + opcode.operandBytes();
                if (length > end - offset) {
                    throw new IllegalArgumentException("Truncated instruction in verified module");
                }
                long operand = 0;
                for (int index = 0; index < opcode.operandBytes(); index++) {
                    operand = (operand << 8) | (code[offset + 1 + index] & 0xFFL);
                }
                if (isSignedJump(opcode)) {
                    operand = (int) operand;
                }
                instructions.add(new VmInstruction(opcode, operand, offset, length));
                offset += length;
            }
            if (offset != end) {
                throw new IllegalArgumentException("Function code range is not instruction aligned");
            }
            String name = metadata.nameIndex() == NO_NAME ? "<module>" : names.get((int) metadata.nameIndex());
            VmFunction function = new VmFunction(functionId, name, metadata, instructions);
            for (VmInstruction instruction : instructions) {
                if (instruction.isJump()) {
                    instruction.targetIndex(function.targetIndex(instruction));
                }
            }
            functions.add(function);
            decodedCount += instructions.size();
        }
        if (decodedCount != module.instructionCount()) {
            throw new IllegalArgumentException("Decoded instruction count does not match the module");
        }
        return new VmModuleView(module, functions, names);
    }

    PbcModule module() {
        return module;
    }

    int formatVersion() {
        return module.header().formatVersion();
    }

    int languageVersion() {
        return module.header().languageVersion();
    }

    PbcModule.FunctionSignature signature(int functionId) {
        if (formatVersion() == PbcModule.FORMAT_V1) {
            return PbcModule.FunctionSignature.legacy(function(functionId).metadata().parameterCount());
        }
        return module.signatures().get(functionId);
    }

    PbcModule.CallDescriptor callDescriptor(int index) {
        return module.callDescriptors().get(index);
    }

    PbcModule.ClassRecord classRecord(int classId) {
        if (classId < 0 || classId >= module.classes().size()) {
            return null;
        }
        return module.classes().get(classId);
    }

    PbcModule.ClassRecord classForFunction(int functionId) {
        for (PbcModule.ClassRecord classRecord : module.classes()) {
            if (classRecord.classFunctionId() == functionId) {
                return classRecord;
            }
        }
        return null;
    }

    int classIdForFunction(int functionId) {
        for (int index = 0; index < module.classes().size(); index++) {
            if (module.classes().get(index).classFunctionId() == functionId) {
                return index;
            }
        }
        return -1;
    }

    PbcModule.MemberRecord member(int memberId) {
        if (memberId < 0 || memberId >= module.members().size()) {
            return null;
        }
        return module.members().get(memberId);
    }

    List<PbcModule.ClassRecord> classes() {
        return module.classes();
    }

    List<PbcModule.MemberRecord> members() {
        return module.members();
    }

    List<VmFunction> functions() {
        return functions;
    }

    VmFunction function(int id) {
        return functions.get(id);
    }

    String name(long index) {
        return names.get(Math.toIntExact(index));
    }

    private static boolean isSignedJump(PbcOpcode opcode) {
        return opcode == PbcOpcode.JUMP || opcode == PbcOpcode.JUMP_IF_FALSE
                || opcode == PbcOpcode.JUMP_IF_TRUE || opcode == PbcOpcode.FOR_ITER;
    }
}
