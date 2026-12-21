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
                        Map<Integer, byte[]> optionalSectionPayloads) {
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
    }

    public PbcModule(Header header, long fileSize, List<Section> sections, List<Constant> constants,
                     List<Text> names, List<Function> functions, List<ModuleRequirement> moduleRequirements,
                     List<ExceptionRecord> exceptionRecords, byte[] instructionStream, long instructionCount) {
        this(header, fileSize, sections, constants, names, functions, moduleRequirements, exceptionRecords,
                instructionStream, instructionCount, Map.of());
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
}
