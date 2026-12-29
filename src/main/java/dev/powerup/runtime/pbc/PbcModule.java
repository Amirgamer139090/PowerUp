package dev.powerup.runtime.pbc;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record PbcModule(Header header, long fileSize, List<Section> sections, List<Constant> constants,
                        List<Text> names, List<Function> functions, List<ModuleRequirement> moduleRequirements,
                        List<ExceptionRecord> exceptionRecords, byte[] instructionStream, long instructionCount,
                        Map<Integer, byte[]> optionalSectionPayloads, List<FunctionSignature> signatures,
                        List<CallDescriptor> callDescriptors, List<ClassRecord> classes,
                        List<MemberRecord> members) {
    public static final int FORMAT_V1 = 0x0100;
    public static final int FORMAT_V2 = 0x0200;
    public static final int LANGUAGE_OOP = 0x0201;
    public static final int SECTION_SIGNATURES = 0x0100;
    public static final int SECTION_CALL_DESCRIPTORS = 0x0101;
    public static final int SECTION_OOP = 0x0102;
    public static final int SECTION_TYPES = 0x0103;
    public static final int SECTION_GLOBAL_TYPES = 0x0104;
    public static final int SECTION_FIELD_TYPES = 0x0105;
    public static final int SECTION_LOCAL_TYPES = 0x0106;
    public static final int SECTION_UNPACK_PATTERNS = 0x0107;
    public static final int SECTION_SOURCE_MAP = 0x0108;
    public static final long NO_CLASS = 0xFFFFFFFFL;
    public static final long NO_FUNCTION = 0xFFFFFFFFL;
    public static final long NO_SLOT = 0xFFFFFFFFL;
    public static final int MEMBER_FIELD = 0;
    public static final int MEMBER_CLASS_ATTRIBUTE = 1;
    public static final int MEMBER_INSTANCE_METHOD = 2;
    public static final int MEMBER_STATIC_METHOD = 3;
    public static final int MEMBER_PROPERTY_GETTER = 4;
    public static final int MEMBER_PROPERTY_SETTER = 5;
    public static final int SIGNATURE_EXTENDED = 0x0001;
    public static final int PARAM_POSITIONAL_ONLY = 0x0001;
    public static final int PARAM_HAS_DEFAULT = 0x0002;
    public static final int PARAM_VARIADIC_POSITIONAL = 0x0004;
    public static final int PARAM_VARIADIC_KEYWORD = 0x0008;
    public static final int PARAM_KEYWORD_ONLY = 0x0010;
    public static final int CALL_EXPAND_POSITIONAL = 0x0001;
    public static final int CALL_EXPAND_KEYWORD = 0x0002;
    public static final int REQUIREMENT_USER_MODULE = 0x0001;

    public PbcModule {
        header = Objects.requireNonNull(header, "header");
        sections = List.copyOf(Objects.requireNonNull(sections, "sections"));
        constants = List.copyOf(Objects.requireNonNull(constants, "constants"));
        names = List.copyOf(Objects.requireNonNull(names, "names"));
        functions = List.copyOf(Objects.requireNonNull(functions, "functions"));
        moduleRequirements = List.copyOf(Objects.requireNonNull(moduleRequirements, "moduleRequirements"));
        exceptionRecords = List.copyOf(Objects.requireNonNull(exceptionRecords, "exceptionRecords"));
        instructionStream = Objects.requireNonNull(instructionStream, "instructionStream").clone();
        optionalSectionPayloads = immutableOptionalSections(optionalSectionPayloads);
        signatures = List.copyOf(Objects.requireNonNull(signatures, "signatures"));
        callDescriptors = List.copyOf(Objects.requireNonNull(callDescriptors, "callDescriptors"));
        classes = List.copyOf(Objects.requireNonNull(classes, "classes"));
        members = List.copyOf(Objects.requireNonNull(members, "members"));
    }

    public PbcModule(Header header, long fileSize, List<Section> sections, List<Constant> constants,
                     List<Text> names, List<Function> functions, List<ModuleRequirement> moduleRequirements,
                     List<ExceptionRecord> exceptionRecords, byte[] instructionStream, long instructionCount,
                     Map<Integer, byte[]> optionalSectionPayloads, List<FunctionSignature> signatures,
                     List<CallDescriptor> callDescriptors) {
        this(header, fileSize, sections, constants, names, functions, moduleRequirements, exceptionRecords,
                instructionStream, instructionCount, optionalSectionPayloads, signatures, callDescriptors,
                List.of(), List.of());
    }

    public PbcModule(Header header, long fileSize, List<Section> sections, List<Constant> constants,
                     List<Text> names, List<Function> functions, List<ModuleRequirement> moduleRequirements,
                     List<ExceptionRecord> exceptionRecords, byte[] instructionStream, long instructionCount,
                     Map<Integer, byte[]> optionalSectionPayloads) {
        this(header, fileSize, sections, constants, names, functions, moduleRequirements, exceptionRecords,
                instructionStream, instructionCount, optionalSectionPayloads, List.of(), List.of(),
                List.of(), List.of());
    }

    public PbcModule(Header header, long fileSize, List<Section> sections, List<Constant> constants,
                     List<Text> names, List<Function> functions, List<ModuleRequirement> moduleRequirements,
                     List<ExceptionRecord> exceptionRecords, byte[] instructionStream, long instructionCount,
                     List<FunctionSignature> signatures, List<CallDescriptor> callDescriptors) {
        this(header, fileSize, sections, constants, names, functions, moduleRequirements, exceptionRecords,
                instructionStream, instructionCount, Map.of(), signatures, callDescriptors, List.of(), List.of());
    }

    public PbcModule(Header header, long fileSize, List<Section> sections, List<Constant> constants,
                     List<Text> names, List<Function> functions, List<ModuleRequirement> moduleRequirements,
                     List<ExceptionRecord> exceptionRecords, byte[] instructionStream, long instructionCount) {
        this(header, fileSize, sections, constants, names, functions, moduleRequirements, exceptionRecords,
                instructionStream, instructionCount, Map.of(), List.of(), List.of(), List.of(), List.of());
    }

    public boolean isV2() {
        return header.formatVersion() == FORMAT_V2;
    }

    @Override
    public byte[] instructionStream() {
        return instructionStream.clone();
    }

    @Override
    public Map<Integer, byte[]> optionalSectionPayloads() {
        Map<Integer, byte[]> copy = new LinkedHashMap<>();
        for (Map.Entry<Integer, byte[]> entry : optionalSectionPayloads.entrySet()) {
            copy.put(entry.getKey(), entry.getValue().clone());
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Map<Integer, byte[]> immutableOptionalSections(Map<Integer, byte[]> values) {
        Objects.requireNonNull(values, "optionalSectionPayloads");
        Map<Integer, byte[]> sorted = new LinkedHashMap<>();
        values.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            Integer id = Objects.requireNonNull(entry.getKey(), "optional section id");
            byte[] payload = Objects.requireNonNull(entry.getValue(), "optional section payload").clone();
            sorted.put(id, payload);
        });
        return Collections.unmodifiableMap(sorted);
    }

    byte[] instructionStreamView() {
        return instructionStream;
    }

    int instructionStreamLength() {
        return instructionStream.length;
    }

    public record Header(int formatVersion, int languageVersion, int compilerVersion, int reserved16,
                         long featureFlags, long headerSize, int sectionCount, int directoryEntrySize,
                         long reserved32a, long reserved32b) {
    }

    public record Section(int id, int flags, long offset, long length, long elementCount, long crc32) {
    }

    public record Text(byte[] utf8) {
        public Text {
            utf8 = Objects.requireNonNull(utf8, "utf8").clone();
        }

        public static Text of(String value) {
            return new Text(Objects.requireNonNull(value, "value").getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public byte[] utf8() {
            return utf8.clone();
        }

        int length() {
            return utf8.length;
        }

        byte[] utf8View() {
            return utf8;
        }
    }

    public record Constant(int kind, Long integerValue, Long floatBits, Boolean booleanValue,
                           Text stringValue) {
        public static Constant none() {
            return new Constant(0, null, null, null, null);
        }

        public static Constant bool(boolean value) {
            return new Constant(1, null, null, value, null);
        }

        public static Constant integer(long value) {
            return new Constant(2, value, null, null, null);
        }

        public static Constant floating(double value) {
            return new Constant(3, null, Double.doubleToRawLongBits(value), null, null);
        }

        public static Constant floatingRaw(long bits) {
            return new Constant(3, null, bits, null, null);
        }

        public static Constant string(Text value) {
            return new Constant(4, null, null, null, value);
        }
    }

    public record LocalSlot(long nameIndex, int flags) {
    }

    public record CellSlot(int localSlot, int reserved) {
    }

    public record FreeVariable(long nameIndex, int depth, int cellSlot) {
    }

    public record GlobalSlot(long nameIndex, int flags) {
    }

    public record BuiltinSlot(long nameIndex, int flags) {
    }

    public record Function(int flags, int parentFunctionId, int parameterCount, int reserved,
                           long nameIndex, long codeOffset, long codeLength, long localCount, long cellCount,
                           long freeCount, long globalCount, long builtinCount, long maxStack,
                           long recursionLimit, long resourceFlags, long exceptionStart, int exceptionCount,
                           int reserved2, List<LocalSlot> localSlots, List<CellSlot> cellSlots,
                           List<FreeVariable> freeVariables, List<GlobalSlot> globalSlots,
                           List<BuiltinSlot> builtinSlots) {
        public Function {
            localSlots = List.copyOf(Objects.requireNonNull(localSlots, "localSlots"));
            cellSlots = List.copyOf(Objects.requireNonNull(cellSlots, "cellSlots"));
            freeVariables = List.copyOf(Objects.requireNonNull(freeVariables, "freeVariables"));
            globalSlots = List.copyOf(Objects.requireNonNull(globalSlots, "globalSlots"));
            builtinSlots = List.copyOf(Objects.requireNonNull(builtinSlots, "builtinSlots"));
        }
    }

    public record FunctionSignature(int signatureFlags, int declaredParameterCount, int positionalParameterCount,
                                    int reserved, List<Integer> parameterFlags) {
        public FunctionSignature {
            parameterFlags = List.copyOf(Objects.requireNonNull(parameterFlags, "parameterFlags"));
        }

        public static FunctionSignature legacy(int positionalParameterCount) {
            return new FunctionSignature(0, positionalParameterCount, positionalParameterCount, 0, List.of());
        }

        public boolean extended() {
            return (signatureFlags & SIGNATURE_EXTENDED) != 0;
        }

        public int defaultCount() {
            if (!extended()) {
                return 0;
            }
            int count = 0;
            for (int flags : parameterFlags) {
                if ((flags & PARAM_HAS_DEFAULT) != 0) {
                    count++;
                }
            }
            return count;
        }
    }

    public record CallDescriptor(int flags, int positionalCount, int keywordCount, int reserved,
                                 List<Long> keywordNameIndexes) {
        public CallDescriptor {
            keywordNameIndexes = List.copyOf(Objects.requireNonNull(keywordNameIndexes, "keywordNameIndexes"));
        }

        public boolean expandPositional() {
            return (flags & CALL_EXPAND_POSITIONAL) != 0;
        }

        public boolean expandKeyword() {
            return (flags & CALL_EXPAND_KEYWORD) != 0;
        }

        public int argumentSlots() {
            return positionalCount + keywordCount + (expandPositional() ? 1 : 0) + (expandKeyword() ? 1 : 0);
        }
    }

    public record ModuleRequirement(long nameIndex, int apiMajor, int apiMinor, int capabilityCount,
                                    int flags, long reserved, List<Long> capabilityNameIndexes) {
        public ModuleRequirement {
            capabilityNameIndexes = List.copyOf(Objects.requireNonNull(capabilityNameIndexes,
                    "capabilityNameIndexes"));
        }
    }

    public record ExceptionRecord(int functionId, int kind, long protectedStart, long protectedLength,
                                  long handlerOffset, long cleanupOffset, long exceptionNameIndex,
                                  long reserved) {
    }

    public record ClassRecord(long nameIndex, long baseClassId, long classFunctionId, long firstMemberIndex,
                              long memberCount, long fieldCount, long classAttributeCount, long reserved) {
    }

    public record MemberRecord(long nameIndex, int visibility, int kind, long functionId, long slotIndex,
                               long reserved) {
    }
}
