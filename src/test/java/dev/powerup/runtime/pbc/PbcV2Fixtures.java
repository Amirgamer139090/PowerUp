package dev.powerup.runtime.pbc;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class PbcV2Fixtures {
    public static final long NO_NAME = 0xFFFFFFFFL;

    public record Instruction(PbcOpcode opcode, long operand) {
    }

    public record FunctionSpec(int flags, int parentFunctionId, int parameterCount, long nameIndex,
                               List<PbcModule.LocalSlot> localSlots, List<PbcModule.CellSlot> cellSlots,
                               List<PbcModule.FreeVariable> freeVariables, List<PbcModule.GlobalSlot> globalSlots,
                               List<PbcModule.BuiltinSlot> builtinSlots, byte[] code) {
        public FunctionSpec {
            localSlots = List.copyOf(localSlots);
            cellSlots = List.copyOf(cellSlots);
            freeVariables = List.copyOf(freeVariables);
            globalSlots = List.copyOf(globalSlots);
            builtinSlots = List.copyOf(builtinSlots);
            code = code.clone();
        }

        @Override
        public byte[] code() {
            return code.clone();
        }
    }

    private PbcV2Fixtures() {
    }

    public static Instruction ins(PbcOpcode opcode, long... operands) {
        if (operands.length > 1 || operands.length != (opcode.operandBytes() == 0 ? 0 : 1)) {
            throw new IllegalArgumentException("Invalid instruction operand count");
        }
        return new Instruction(opcode, operands.length == 0 ? 0 : operands[0]);
    }

    public static byte[] code(Instruction... instructions) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (Instruction instruction : instructions) {
            output.write(instruction.opcode().id());
            int bytes = instruction.opcode().operandBytes();
            for (int index = bytes - 1; index >= 0; index--) {
                output.write((int) (instruction.operand() >>> (index * 8)) & 0xFF);
            }
        }
        return output.toByteArray();
    }

    public static FunctionSpec module(byte[] code, List<PbcModule.GlobalSlot> globals) {
        return new FunctionSpec(1, 0xFFFF, 0, NO_NAME, List.of(), List.of(), List.of(), globals, List.of(), code);
    }

    public static FunctionSpec nested(byte[] code, int parent, int parameterCount, long nameIndex,
                                      List<PbcModule.LocalSlot> locals) {
        return new FunctionSpec(0, parent, parameterCount, nameIndex, locals, List.of(), List.of(), List.of(),
                List.of(), code);
    }

    public static FunctionSpec nested(byte[] code, int parent, int parameterCount, long nameIndex,
                                      List<PbcModule.LocalSlot> locals, List<PbcModule.CellSlot> cells,
                                      List<PbcModule.FreeVariable> freeVariables) {
        return new FunctionSpec(0, parent, parameterCount, nameIndex, locals, cells, freeVariables, List.of(),
                List.of(), code);
    }

    public static List<PbcModule.Text> names(String... values) {
        List<String> sorted = new ArrayList<>(List.of(values));
        sorted.sort(Comparator.naturalOrder());
        List<PbcModule.Text> result = new ArrayList<>();
        for (String value : sorted) {
            if (!result.isEmpty() && java.util.Arrays.equals(result.get(result.size() - 1).utf8View(),
                    PbcModule.Text.of(value).utf8View())) {
                continue;
            }
            result.add(PbcModule.Text.of(value));
        }
        return List.copyOf(result);
    }

    public static int nameIndex(List<PbcModule.Text> names, String value) {
        for (int index = 0; index < names.size(); index++) {
            if (new String(names.get(index).utf8(), java.nio.charset.StandardCharsets.UTF_8).equals(value)) {
                return index;
            }
        }
        throw new IllegalArgumentException("Unknown name: " + value);
    }

    public static List<PbcModule.Constant> integers(long... values) {
        List<Long> sorted = new ArrayList<>();
        for (long value : values) {
            sorted.add(value);
        }
        sorted.sort(Long::compare);
        List<PbcModule.Constant> result = new ArrayList<>();
        for (long value : sorted) {
            if (!result.isEmpty() && result.get(result.size() - 1).integerValue() == value) {
                continue;
            }
            result.add(PbcModule.Constant.integer(value));
        }
        return List.copyOf(result);
    }

    public static int constantIndex(List<PbcModule.Constant> constants, long value) {
        for (int index = 0; index < constants.size(); index++) {
            if (constants.get(index).integerValue() == value) {
                return index;
            }
        }
        throw new IllegalArgumentException("Unknown integer constant: " + value);
    }

    public static PbcModule build(List<PbcModule.Constant> constants, List<PbcModule.Text> names,
                                  List<FunctionSpec> specs, List<PbcModule.FunctionSignature> signatures,
                                  List<PbcModule.CallDescriptor> descriptors, int languageVersion) {
        return buildWithExceptions(constants, names, specs, signatures, descriptors, List.of(), languageVersion);
    }

    public static PbcModule buildWithExceptions(List<PbcModule.Constant> constants, List<PbcModule.Text> names,
                                                List<FunctionSpec> specs, List<PbcModule.FunctionSignature> signatures,
                                                List<PbcModule.CallDescriptor> descriptors,
                                                List<PbcModule.ExceptionRecord> exceptionRecords, int languageVersion) {
        return buildWithExceptionsAndMaxStacks(constants, names, specs, signatures, descriptors, exceptionRecords,
                List.of(), languageVersion);
    }

    public static PbcModule buildWithExceptionsAndMaxStacks(List<PbcModule.Constant> constants, List<PbcModule.Text> names,
                                                            List<FunctionSpec> specs,
                                                            List<PbcModule.FunctionSignature> signatures,
                                                            List<PbcModule.CallDescriptor> descriptors,
                                                            List<PbcModule.ExceptionRecord> exceptionRecords,
                                                            List<Long> maxStackOverrides, int languageVersion) {
        Objects.requireNonNull(specs, "specs");
        if (specs.isEmpty()) {
            throw new IllegalArgumentException("A module function is required");
        }
        List<PbcModule.Function> functions = new ArrayList<>();
        ByteArrayOutputStream code = new ByteArrayOutputStream();
        long featureFlags = 0;
        int instructionCount = 0;
        for (int id = 0; id < specs.size(); id++) {
            FunctionSpec spec = specs.get(id);
            byte[] functionCode = spec.code();
            int offset = code.size();
            long maxStack = id < maxStackOverrides.size() ? maxStackOverrides.get(id)
                    : exceptionRecords.isEmpty() ? linearMaximumStack(functionCode, id, signatures, descriptors) : 2;
            long resourceFlags = resourceFlags(spec, functionCode);
            featureFlags |= resourceFlags;
            long exceptionStart = NO_NAME;
            int exceptionCount = 0;
            for (int recordIndex = 0; recordIndex < exceptionRecords.size(); recordIndex++) {
                if (exceptionRecords.get(recordIndex).functionId() == id) {
                    if (exceptionCount == 0) {
                        exceptionStart = recordIndex;
                    }
                    exceptionCount++;
                }
            }
            PbcModule.Function function = new PbcModule.Function(spec.flags(), spec.parentFunctionId(),
                    spec.parameterCount(), 0, spec.nameIndex(), offset, functionCode.length,
                    spec.localSlots().size(), spec.cellSlots().size(), spec.freeVariables().size(),
                    spec.globalSlots().size(), spec.builtinSlots().size(), maxStack, id == 0 ? 0 : 64,
                    resourceFlags, exceptionStart, exceptionCount, 0, spec.localSlots(), spec.cellSlots(), spec.freeVariables(),
                    spec.globalSlots(), spec.builtinSlots());
            functions.add(function);
            code.writeBytes(functionCode);
            instructionCount += instructionCount(functionCode);
        }
        byte[] instructions = code.toByteArray();
        long headerSize = 32L + 20L * 8;
        long exceptionSize = exceptionRecords.size() * 28L;
        long[] lengths = {constantSize(constants), nameSize(names), functionSize(functions), 0, exceptionSize,
                instructions.length, signatureSize(signatures), descriptorSize(descriptors)};
        long fileSize = headerSize + 8;
        for (long length : lengths) {
            fileSize += length;
        }
        int[] ids = {1, 2, 3, 4, 5, 6, PbcModule.SECTION_SIGNATURES, PbcModule.SECTION_CALL_DESCRIPTORS};
        long[] counts = {constants.size(), names.size(), functions.size(), 0, exceptionRecords.size(), instructionCount,
                signatures.size(), descriptors.size()};
        List<PbcModule.Section> sections = new ArrayList<>();
        long offset = headerSize;
        for (int index = 0; index < ids.length; index++) {
            sections.add(new PbcModule.Section(ids[index], 1, offset, lengths[index], counts[index], 0));
            offset += lengths[index];
        }
        PbcModule.Header header = new PbcModule.Header(PbcModule.FORMAT_V2, languageVersion, 0x0100, 0,
                featureFlags, headerSize, 8, 20, 0, 0);
        return new PbcModule(header, fileSize, sections, constants, names, functions, List.of(), exceptionRecords,
                instructions, instructionCount, signatures, descriptors);
    }

    public static PbcModule verified(PbcModule module) {
        PbcEncodingResult encoded = PbcCodec.encode(module);
        if (!encoded.isSuccess()) {
            throw new AssertionError(encoded.diagnostics().toString());
        }
        PbcDecodingResult decoded = PbcCodec.decode(encoded.bytesOrThrow());
        if (!decoded.isSuccess()) {
            throw new AssertionError(decoded.diagnostics().toString());
        }
        return decoded.moduleOrThrow();
    }

    private static long linearMaximumStack(byte[] code, int functionId, List<PbcModule.FunctionSignature> signatures,
                                           List<PbcModule.CallDescriptor> descriptors) {
        int height = 0;
        int maximum = 0;
        int offset = 0;
        while (offset < code.length) {
            PbcOpcode opcode = PbcOpcode.byId(code[offset] & 0xFF, PbcModule.FORMAT_V2);
            if (opcode == null) {
                throw new IllegalArgumentException("Unknown fixture opcode");
            }
            long operand = 0;
            for (int index = 0; index < opcode.operandBytes(); index++) {
                operand = (operand << 8) | (code[offset + 1 + index] & 0xFFL);
            }
            int inputHeight = height;
            height = switch (opcode) {
                case LOAD_CONST, LOAD_NONE, LOAD_LOCAL, LOAD_CELL, LOAD_FREE, LOAD_GLOBAL, LOAD_BUILTIN,
                        IMPORT_MODULE -> height + 1;
                case MAKE_FUNCTION -> {
                    int defaults = signatures.get((int) operand).defaultCount();
                    yield height - defaults + 1;
                }
                case POP, STORE_LOCAL, STORE_CELL, STORE_GLOBAL, YIELD_VALUE -> height - 1;
                case DUP -> height + 1;
                case ROT -> height;
                case ADD, SUB, MUL, DIV, FLOOR_DIV, MOD, POW, COMPARE_EQ, COMPARE_NE, COMPARE_LT, COMPARE_LE,
                        COMPARE_GT, COMPARE_GE, IS, IS_NOT, GET_ITEM, REMOVE_ITEM, GET_SLICE -> height - 1;
                case UNPACK_SEQUENCE -> {
                    int starPosition = (int) (operand >>> 16) & 0xFFFF;
                    if (starPosition == UnpackPattern.NESTED_OPERAND_MARKER) {
                        throw new IllegalArgumentException("Nested unpack fixtures require explicit leaf counts");
                    }
                    yield height - 1 + (int) (operand & 0xFFFF);
                }
                case NEGATE, NOT, GET_ITER, ITER_NEXT, AWAIT -> height;
                case BUILD_LIST -> height - (int) operand + 1;
                case BUILD_DICT -> height - (int) operand * 2 + 1;
                case SET_ITEM -> height - 3;
                case APPEND_LIST -> height - 2;
                case BUILD_SLICE -> height - 2;
                case CALL -> height - (int) operand;
                case CALL_V2 -> height - descriptors.get((int) operand).argumentSlots();
                case RETURN -> 0;
                case HALT -> 0;
                case RAISE -> height - 1;
                case JUMP, SETUP_EXCEPT, SETUP_FINALLY, END_FINALLY, YIELD, LOAD_ATTR -> height;
                case LOAD_CLASS, LOAD_SUPER -> height + 1;
                case BUILD_CLASS, STORE_CLASS_MEMBER -> height - 1;
                case MAKE_METHOD -> height + 1;
                case LOAD_OBJECT_ATTR -> height;
                case STORE_OBJECT_ATTR -> height - 2;
                case JUMP_IF_FALSE, JUMP_IF_TRUE -> height - 1;
                case FOR_ITER -> height + 1;
            };
            if (height < 0) {
                throw new IllegalArgumentException("Fixture stack underflow in function " + functionId);
            }
            maximum = Math.max(maximum, inputHeight);
            maximum = Math.max(maximum, height);
            offset += 1 + opcode.operandBytes();
        }
        return maximum;
    }

    private static long resourceFlags(FunctionSpec spec, byte[] code) {
        long result = spec.cellSlots().isEmpty() && spec.freeVariables().isEmpty() ? 0 : 4;
        int offset = 0;
        while (offset < code.length) {
            PbcOpcode opcode = PbcOpcode.byId(code[offset] & 0xFF, PbcModule.FORMAT_V2);
            if (opcode == PbcOpcode.SETUP_EXCEPT || opcode == PbcOpcode.SETUP_FINALLY || opcode == PbcOpcode.RAISE
                    || opcode == PbcOpcode.END_FINALLY) {
                result |= 1;
            }
            if (opcode == PbcOpcode.IMPORT_MODULE || opcode == PbcOpcode.LOAD_ATTR) {
                result |= 2;
            }
            if (opcode == PbcOpcode.MAKE_FUNCTION || opcode == PbcOpcode.LOAD_CELL || opcode == PbcOpcode.STORE_CELL
                    || opcode == PbcOpcode.LOAD_FREE) {
                result |= 4;
            }
            if (opcode == PbcOpcode.YIELD) {
                result |= 8;
            }
            offset += 1 + opcode.operandBytes();
        }
        return result;
    }

    private static int instructionCount(byte[] code) {
        int count = 0;
        int offset = 0;
        while (offset < code.length) {
            PbcOpcode opcode = PbcOpcode.byId(code[offset] & 0xFF, PbcModule.FORMAT_V2);
            offset += 1 + opcode.operandBytes();
            count++;
        }
        return count;
    }

    private static long constantSize(List<PbcModule.Constant> constants) {
        long result = 0;
        for (PbcModule.Constant constant : constants) {
            result += switch (constant.kind()) {
                case 0 -> 1;
                case 1 -> 2;
                case 2, 3 -> 9;
                case 4 -> 5L + constant.stringValue().length();
                default -> throw new IllegalArgumentException("Invalid constant");
            };
        }
        return result;
    }

    private static long nameSize(List<PbcModule.Text> names) {
        long result = 0;
        for (PbcModule.Text name : names) {
            result += 4L + name.length();
        }
        return result;
    }

    private static long functionSize(List<PbcModule.Function> functions) {
        long result = 0;
        for (PbcModule.Function function : functions) {
            result += 60 + function.localCount() * 6 + function.cellCount() * 4 + function.freeCount() * 8;
            if (function.flags() == 1) {
                result += function.globalCount() * 6 + function.builtinCount() * 6;
            }
        }
        return result;
    }

    private static long signatureSize(List<PbcModule.FunctionSignature> signatures) {
        long result = 0;
        for (PbcModule.FunctionSignature signature : signatures) {
            result += 8 + (signature.extended() ? signature.declaredParameterCount() * 2L : 0);
        }
        return result;
    }

    private static long descriptorSize(List<PbcModule.CallDescriptor> descriptors) {
        long result = 0;
        for (PbcModule.CallDescriptor descriptor : descriptors) {
            result += 8 + descriptor.keywordCount() * 4L;
        }
        return result;
    }
}
