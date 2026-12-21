package dev.powerup.compiler;

import dev.powerup.language.SourceLocation;
import dev.powerup.runtime.pbc.PbcLimits;
import dev.powerup.runtime.pbc.PbcModule;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class CompilerTables {
    private final PbcLimits limits;
    private final Map<ConstantKey, PbcModule.Constant> constants = new LinkedHashMap<>();
    private final Map<String, SourceLocation> names = new HashMap<>();
    private long constantPayloadSize;
    private boolean frozen;
    private List<PbcModule.Constant> constantList = List.of();
    private List<PbcModule.Text> nameList = List.of();
    private Map<ConstantKey, Integer> constantIndexes = Map.of();
    private Map<String, Integer> nameIndexes = Map.of();

    CompilerTables(PbcLimits limits) {
        this.limits = limits;
    }

    void addName(String name, SourceLocation location) throws CompilationException {
        if (name == null || name.isEmpty() || name.indexOf(0) >= 0 || !validUnicode(name)) {
            throw error(CompilationDiagnosticCodes.INVALID_NAME, location, "Invalid PBC name.");
        }
        int byteLength = name.getBytes(StandardCharsets.UTF_8).length;
        if (byteLength > limits.maxNameBytes()) {
            throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, location,
                    "Name exceeds the configured UTF-8 byte limit.");
        }
        if (!names.containsKey(name) && names.size() >= limits.maxNames()) {
            throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, location,
                    "Name table exceeds the configured entry limit.");
        }
        names.putIfAbsent(name, location);
    }

    void addConstant(PbcModule.Constant constant, SourceLocation location) throws CompilationException {
        if (constant == null || !validConstant(constant, location)) {
            throw error(CompilationDiagnosticCodes.INVALID_LITERAL, location, "Invalid PBC constant.");
        }
        ConstantKey key = ConstantKey.from(constant);
        if (constants.containsKey(key)) {
            return;
        }
        if (constants.size() >= limits.maxConstants()) {
            throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, location,
                    "Constant pool exceeds the configured entry limit.");
        }
        long recordSize = constantRecordSize(constant);
        if (recordSize < 0 || constantPayloadSize + recordSize > limits.maxSectionSize()) {
            throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, location,
                    "Constant pool exceeds the configured section-size limit.");
        }
        constants.put(key, constant);
        constantPayloadSize += recordSize;
    }

    void freeze() throws CompilationException {
        if (frozen) {
            return;
        }
        long namePayloadSize = 0;
        for (String name : names.keySet()) {
            namePayloadSize += 4L + name.getBytes(StandardCharsets.UTF_8).length;
        }
        if (namePayloadSize > limits.maxSectionSize()) {
            throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, null,
                    "Name table exceeds the configured section-size limit.");
        }

        List<ConstantKey> orderedConstants = new ArrayList<>(constants.keySet());
        orderedConstants.sort(CompilerTables::compareConstants);
        constantList = new ArrayList<>();
        constantIndexes = new HashMap<>();
        for (int index = 0; index < orderedConstants.size(); index++) {
            ConstantKey key = orderedConstants.get(index);
            constantIndexes.put(key, index);
            constantList.add(constants.get(key));
        }
        constantList = List.copyOf(constantList);

        List<String> orderedNames = new ArrayList<>(names.keySet());
        orderedNames.sort(CompilerTables::compareNames);
        nameList = new ArrayList<>();
        nameIndexes = new HashMap<>();
        for (int index = 0; index < orderedNames.size(); index++) {
            String name = orderedNames.get(index);
            nameIndexes.put(name, index);
            nameList.add(PbcModule.Text.of(name));
        }
        nameList = List.copyOf(nameList);
        frozen = true;
    }

    List<PbcModule.Constant> constants() {
        return constantList;
    }

    List<PbcModule.Text> names() {
        return nameList;
    }

    long constantPayloadSize() {
        return constantPayloadSize;
    }

    long namePayloadSize() {
        long size = 0;
        for (PbcModule.Text name : nameList) {
            size += 4L + name.utf8().length;
        }
        return size;
    }

    int constantIndex(PbcModule.Constant constant) {
        Integer index = constantIndexes.get(ConstantKey.from(constant));
        if (index == null) {
            throw new IllegalStateException("Constant was not collected");
        }
        return index;
    }

    int nameIndex(String name) {
        Integer index = nameIndexes.get(name);
        if (index == null) {
            throw new IllegalStateException("Name was not collected: " + name);
        }
        return index;
    }

    private boolean validConstant(PbcModule.Constant constant, SourceLocation location) throws CompilationException {
        return switch (constant.kind()) {
            case 0 -> constant.integerValue() == null && constant.floatBits() == null
                    && constant.booleanValue() == null && constant.stringValue() == null;
            case 1 -> constant.booleanValue() != null && constant.integerValue() == null
                    && constant.floatBits() == null && constant.stringValue() == null;
            case 2 -> constant.integerValue() != null && constant.floatBits() == null
                    && constant.booleanValue() == null && constant.stringValue() == null;
            case 3 -> constant.floatBits() != null && constant.integerValue() == null
                    && constant.booleanValue() == null && constant.stringValue() == null;
            case 4 -> constant.stringValue() != null && constant.integerValue() == null
                    && constant.floatBits() == null && constant.booleanValue() == null
                    && validText(constant.stringValue(), location);
            default -> false;
        };
    }

    private boolean validText(PbcModule.Text text, SourceLocation location) throws CompilationException {
        byte[] bytes = text.utf8();
        if (bytes.length > limits.maxStringConstantBytes()) {
            throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, location,
                    "String constant exceeds the configured UTF-8 byte limit.");
        }
        try {
            String value = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            if (!validUnicode(value) || !java.util.Arrays.equals(bytes, value.getBytes(StandardCharsets.UTF_8))) {
                throw error(CompilationDiagnosticCodes.INVALID_LITERAL, location,
                        "String constant is not valid Unicode scalar UTF-8.");
            }
            return true;
        } catch (CharacterCodingException exception) {
            throw error(CompilationDiagnosticCodes.INVALID_LITERAL, location,
                    "String constant is not valid UTF-8.");
        }
    }

    private static long constantRecordSize(PbcModule.Constant constant) {
        return switch (constant.kind()) {
            case 0 -> 1;
            case 1 -> 2;
            case 2, 3 -> 9;
            case 4 -> 5L + constant.stringValue().utf8().length;
            default -> -1;
        };
    }

    private static int compareConstants(ConstantKey left, ConstantKey right) {
        int comparison = Integer.compare(left.kind(), right.kind());
        if (comparison != 0) {
            return comparison;
        }
        return switch (left.kind()) {
            case 0 -> 0;
            case 1 -> Boolean.compare(left.booleanValue(), right.booleanValue());
            case 2 -> compareLongBytes(left.integerValue(), right.integerValue());
            case 3 -> compareLongBytes(left.floatBits(), right.floatBits());
            case 4 -> compareStrings(left.stringValue(), right.stringValue());
            default -> 0;
        };
    }

    private static int compareLongBytes(long left, long right) {
        for (int shift = 56; shift >= 0; shift -= 8) {
            int comparison = Integer.compare((int) ((left >>> shift) & 0xFF),
                    (int) ((right >>> shift) & 0xFF));
            if (comparison != 0) {
                return comparison;
            }
        }
        return 0;
    }

    private static int compareStrings(String left, String right) {
        byte[] leftBytes = left.getBytes(StandardCharsets.UTF_8);
        byte[] rightBytes = right.getBytes(StandardCharsets.UTF_8);
        int comparison = Integer.compare(leftBytes.length, rightBytes.length);
        if (comparison != 0) {
            return comparison;
        }
        return compareBytes(leftBytes, rightBytes);
    }

    private static int compareNames(String left, String right) {
        return compareBytes(left.getBytes(StandardCharsets.UTF_8), right.getBytes(StandardCharsets.UTF_8));
    }

    private static int compareBytes(byte[] left, byte[] right) {
        int common = Math.min(left.length, right.length);
        for (int index = 0; index < common; index++) {
            int comparison = Integer.compare(left[index] & 0xFF, right[index] & 0xFF);
            if (comparison != 0) {
                return comparison;
            }
        }
        return Integer.compare(left.length, right.length);
    }

    private static boolean validUnicode(String value) {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (Character.isHighSurrogate(character)) {
                if (index + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(index + 1))) {
                    return false;
                }
                index++;
            } else if (Character.isLowSurrogate(character)) {
                return false;
            }
        }
        return true;
    }

    private static CompilationException error(String code, SourceLocation location, String message) {
        SourceLocation actual = location != null ? location : new SourceLocation(0, 1, 1);
        return new CompilationException(new CompilationDiagnostic(actual, code, message));
    }

    private record ConstantKey(int kind, Long integerValue, Long floatBits, Boolean booleanValue,
                               String stringValue) {
        private static ConstantKey from(PbcModule.Constant constant) {
            String string = constant.stringValue() == null ? null
                    : new String(constant.stringValue().utf8(), StandardCharsets.UTF_8);
            return new ConstantKey(constant.kind(), constant.integerValue(), constant.floatBits(),
                    constant.booleanValue(), string);
        }
    }
}
