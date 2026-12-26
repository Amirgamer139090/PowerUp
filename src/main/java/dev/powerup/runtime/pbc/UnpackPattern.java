package dev.powerup.runtime.pbc;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public record UnpackPattern(List<Element> elements) {
    public static final long NO_INDEX = 0xFFFFFFFFL;
    public static final int NESTED_OPERAND_MARKER = 0xFFFE;
    private static final int VERSION = 1;
    private static final int KIND_NAME = 0;
    private static final int KIND_NESTED = 1;
    private static final int ELEMENT_BYTES = 12;

    public UnpackPattern {
        elements = List.copyOf(Objects.requireNonNull(elements, "elements"));
        for (Element element : elements) {
            Objects.requireNonNull(element, "element");
        }
    }

    public enum Kind {
        NAME,
        NESTED
    }

    public record Element(Kind kind, boolean starred, long nameIndex, long patternIndex) {
        public Element {
            kind = Objects.requireNonNull(kind, "kind");
        }

        public static Element name(long nameIndex, boolean starred) {
            return new Element(Kind.NAME, starred, nameIndex, NO_INDEX);
        }

        public static Element nested(long patternIndex) {
            return new Element(Kind.NESTED, false, NO_INDEX, patternIndex);
        }
    }

    public static byte[] encode(List<UnpackPattern> patterns) {
        Objects.requireNonNull(patterns, "patterns");
        long size = 8;
        for (UnpackPattern pattern : patterns) {
            Objects.requireNonNull(pattern, "pattern");
            if (pattern.elements().isEmpty() || pattern.elements().size() > 0xFFFF) {
                throw new IllegalArgumentException("Invalid unpack pattern element count");
            }
            size += 4L + (long) pattern.elements().size() * ELEMENT_BYTES;
            for (Element element : pattern.elements()) {
                checkIndex(element.nameIndex(), "name");
                checkIndex(element.patternIndex(), "pattern");
            }
        }
        if (size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Unpack pattern section is too large");
        }
        PbcCodecSupport.Writer output = new PbcCodecSupport.Writer((int) size);
        output.u32(VERSION);
        output.u32(patterns.size());
        for (UnpackPattern pattern : patterns) {
            output.u16(pattern.elements().size());
            output.u16(0);
            for (Element element : pattern.elements()) {
                output.u8(element.kind() == Kind.NAME ? KIND_NAME : KIND_NESTED);
                output.u8(element.starred() ? 1 : 0);
                output.u16(0);
                output.u32(element.nameIndex());
                output.u32(element.patternIndex());
            }
        }
        return output.toByteArray();
    }

    public static List<UnpackPattern> decode(byte[] payload) {
        Objects.requireNonNull(payload, "payload");
        PbcCodecSupport.Reader reader = new PbcCodecSupport.Reader(payload, 0, payload.length);
        try {
            long version = reader.u32(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID);
            long count = reader.u32(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID);
            if (version != VERSION || count < 1 || count > Integer.MAX_VALUE || count > reader.remaining() / 16L) {
                throw new IllegalArgumentException("Invalid unpack pattern header");
            }
            List<UnpackPattern> patterns = new ArrayList<>((int) count);
            for (int patternIndex = 0; patternIndex < count; patternIndex++) {
                int elementCount = reader.u16(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID);
                int reserved = reader.u16(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID);
                if (elementCount < 1 || reserved != 0) {
                    throw new IllegalArgumentException("Invalid unpack pattern element header");
                }
                List<Element> elements = new ArrayList<>(elementCount);
                for (int elementIndex = 0; elementIndex < elementCount; elementIndex++) {
                    int kind = reader.u8(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID);
                    int flags = reader.u8(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID);
                    int elementReserved = reader.u16(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID);
                    long nameIndex = reader.u32(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID);
                    long childPatternIndex = reader.u32(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID);
                    if (elementReserved != 0 || (flags & ~1) != 0 || kind != KIND_NAME && kind != KIND_NESTED) {
                        throw new IllegalArgumentException("Invalid unpack pattern element");
                    }
                    elements.add(new Element(kind == KIND_NAME ? Kind.NAME : Kind.NESTED,
                            (flags & 1) != 0, nameIndex, childPatternIndex));
                }
                patterns.add(new UnpackPattern(elements));
            }
            if (reader.remaining() != 0) {
                throw new IllegalArgumentException("Trailing bytes in unpack pattern section");
            }
            return List.copyOf(patterns);
        } catch (PbcCodecSupport.CodecException exception) {
            throw new IllegalArgumentException("Truncated unpack pattern section", exception);
        }
    }

    public static List<UnpackPattern> decodeSection(PbcModule module) {
        Objects.requireNonNull(module, "module");
        byte[] payload = module.optionalSectionPayloads().get(PbcModule.SECTION_UNPACK_PATTERNS);
        return payload == null ? List.of() : decode(payload);
    }

    private static void checkIndex(long value, String kind) {
        if (value < 0 || value > NO_INDEX) {
            throw new IllegalArgumentException("Invalid unpack pattern " + kind + " index");
        }
    }
}
