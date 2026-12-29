package dev.powerup.runtime.pbc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class PbcDecoder {
    public static PbcDecodingResult decode(byte[] bytes) {
        return decode(bytes, PbcVerificationProfile.defaults());
    }

    public static PbcDecodingResult decode(byte[] bytes, PbcVerificationProfile profile) {
        Objects.requireNonNull(profile, "profile");
        if (bytes == null) {
            return PbcDecodingResult.failure(List.of(new PbcDiagnostic(PbcDiagnosticCodes.DECODE_INVALID,
                    "PBC input is null", -1, -1)));
        }
        try {
            PbcModule module = new Decoder(bytes, profile).decode();
            PbcVerificationResult verification = PbcVerifier.verify(module, profile);
            return verification.isValid() ? PbcDecodingResult.success(module, verification)
                    : PbcDecodingResult.verificationFailure(module, verification);
        } catch (PbcCodecSupport.CodecException exception) {
            return PbcDecodingResult.failure(List.of(exception.diagnostic()));
        } catch (RuntimeException exception) {
            return PbcDecodingResult.failure(List.of(new PbcDiagnostic(PbcDiagnosticCodes.DECODE_INVALID,
                    "PBC decoding failed: " + exception.getClass().getSimpleName(), -1, -1)));
        }
    }

    private static final class Decoder {
        private final byte[] input;
        private final PbcVerificationProfile profile;
        private int formatVersion;
        private int languageVersion;

        private Decoder(byte[] input, PbcVerificationProfile profile) {
            this.input = input;
            this.profile = profile;
        }

        private PbcModule decode() throws PbcCodecSupport.CodecException {
            if (input.length > profile.limits().maxFileSize()) {
                fail(PbcDiagnosticCodes.FILE_LIMIT, "PBC input exceeds the configured file limit", -1);
            }
            if (input.length < 8) {
                fail(PbcDiagnosticCodes.TRUNCATED, "PBC input is truncated", 0);
            }
            PbcCodecSupport.Reader header = new PbcCodecSupport.Reader(input, 0, input.length);
            long magic = header.u32(PbcDiagnosticCodes.HEADER_INVALID);
            if (magic != PbcCodecSupport.MAGIC) {
                fail(PbcDiagnosticCodes.MAGIC_INVALID, "Invalid PBC magic", 0);
            }
            formatVersion = header.u16(PbcDiagnosticCodes.HEADER_INVALID);
            languageVersion = header.u16(PbcDiagnosticCodes.HEADER_INVALID);
            int compilerVersion = header.u16(PbcDiagnosticCodes.HEADER_INVALID);
            int reserved16 = header.u16(PbcDiagnosticCodes.HEADER_INVALID);
            long featureFlags = header.u32(PbcDiagnosticCodes.HEADER_INVALID);
            long headerSize = header.u32(PbcDiagnosticCodes.HEADER_INVALID);
            int sectionCount = header.u16(PbcDiagnosticCodes.HEADER_INVALID);
            int directoryEntrySize = header.u16(PbcDiagnosticCodes.HEADER_INVALID);
            long reserved32a = header.u32(PbcDiagnosticCodes.HEADER_INVALID);
            long reserved32b = header.u32(PbcDiagnosticCodes.HEADER_INVALID);
            boolean v2 = formatVersion == PbcModule.FORMAT_V2;
            boolean oop = v2 && languageVersion == PbcModule.LANGUAGE_OOP;
            if (formatVersion != PbcModule.FORMAT_V1 && !v2) {
                fail(PbcDiagnosticCodes.VERSION_UNSUPPORTED, "Unsupported PBC format version", 4);
            }
            if (formatVersion == PbcModule.FORMAT_V1 && languageVersion != PbcModule.FORMAT_V1
                    || v2 && languageVersion != PbcModule.FORMAT_V1 && languageVersion != PbcModule.FORMAT_V2
                    && !oop) {
                fail(PbcDiagnosticCodes.VERSION_UNSUPPORTED, "Unsupported PBC language version", 6);
            }
            if (compilerVersion <= 0 || reserved16 != 0 || reserved32a != 0 || reserved32b != 0
                    || directoryEntrySize != 20 || (featureFlags & ~0x3FL) != 0) {
                fail(PbcDiagnosticCodes.HEADER_INVALID, "Invalid PBC header or reserved field", 8);
            }
            int minimumSections = v2 ? 8 : 6;
            if (sectionCount < minimumSections || sectionCount > profile.limits().maxSections()) {
                fail(PbcDiagnosticCodes.HEADER_INVALID, "Invalid PBC section count", 20);
            }
            long expectedHeaderSize = 32L + 20L * sectionCount;
            if (headerSize != expectedHeaderSize || headerSize > input.length - 8L) {
                fail(PbcDiagnosticCodes.HEADER_INVALID, "Invalid PBC header size", 16);
            }

            List<PbcModule.Section> sections = new ArrayList<>(sectionCount);
            int previousId = -1;
            int optionalExtensions = 0;
            for (int index = 0; index < sectionCount; index++) {
                int id = header.u16(PbcDiagnosticCodes.SECTION_INVALID);
                int flags = header.u16(PbcDiagnosticCodes.SECTION_INVALID);
                long offset = header.u32(PbcDiagnosticCodes.SECTION_INVALID);
                long length = header.u32(PbcDiagnosticCodes.SECTION_INVALID);
                long count = header.u32(PbcDiagnosticCodes.SECTION_INVALID);
                long crc = header.u32(PbcDiagnosticCodes.SECTION_INVALID);
                if (id <= previousId) {
                    fail(PbcDiagnosticCodes.SECTION_INVALID, "PBC sections are not strictly ordered", header.position() - 20);
                }
                previousId = id;
                if (id == 0 || id >= 0x0009 && id <= 0x00FF || flags != 1 && flags != 2) {
                    fail(PbcDiagnosticCodes.SECTION_INVALID, "Invalid PBC section identifier or flags", header.position() - 20);
                }
                if (id >= 1 && id <= 6 && flags != 1) {
                    fail(PbcDiagnosticCodes.SECTION_INVALID, "Required PBC section is not mandatory", header.position() - 20);
                }
                if (id >= 7 && id <= 8 && (flags != 2 || count != 0)) {
                    fail(PbcDiagnosticCodes.SECTION_INVALID, "Invalid optional PBC section metadata", header.position() - 20);
                }
                if (v2 && (id == PbcModule.SECTION_SIGNATURES || id == PbcModule.SECTION_CALL_DESCRIPTORS)) {
                    if (flags != 1) {
                        fail(PbcDiagnosticCodes.SECTION_INVALID, "Required V2 section is not mandatory", header.position() - 20);
                    }
                } else if (id == PbcModule.SECTION_OOP && oop && flags == 1) {
                    if (count > profile.limits().maxFunctions()) {
                        fail(PbcDiagnosticCodes.COUNT_LIMIT, "Too many OOP class records", header.position() - 20);
                    }
                } else if (id >= 0x0100) {
                    optionalExtensions++;
                    if (flags != 2 || count != 0) {
                        fail(PbcDiagnosticCodes.SECTION_UNSUPPORTED,
                                "Unknown PBC section must be optional with zero count", header.position() - 20);
                    }
                }
                sections.add(new PbcModule.Section(id, flags, offset, length, count, crc));
            }
            if (header.position() != headerSize) {
                fail(PbcDiagnosticCodes.HEADER_INVALID, "PBC directory size does not match its header", header.position());
            }
            for (int id = 1; id <= 6; id++) {
                final int requiredId = id;
                if (sections.stream().noneMatch(section -> section.id() == requiredId)) {
                    fail(PbcDiagnosticCodes.SECTION_MISSING, "Required PBC section is missing: " + id, -1);
                }
            }
            if (v2) {
                for (int id : new int[] {PbcModule.SECTION_SIGNATURES, PbcModule.SECTION_CALL_DESCRIPTORS}) {
                    final int requiredId = id;
                    if (sections.stream().noneMatch(section -> section.id() == requiredId)) {
                        fail(PbcDiagnosticCodes.SECTION_MISSING, "Required V2 section is missing: " + id, -1);
                    }
                }
            }
            if (optionalExtensions > profile.limits().maxOptionalExtensionSections()) {
                fail(PbcDiagnosticCodes.COUNT_LIMIT, "Too many optional PBC sections", -1);
            }

            long footerOffset = input.length - 8L;
            long expectedOffset = headerSize;
            for (PbcModule.Section section : sections) {
                if (section.length() > profile.limits().maxSectionSize() || section.offset() < headerSize
                        || section.offset() != expectedOffset || section.offset() + section.length() > footerOffset) {
                    fail(PbcDiagnosticCodes.SECTION_INVALID, "Invalid or non-contiguous PBC section bounds",
                            section.offset());
                }
                expectedOffset = section.offset() + section.length();
                validateSectionCount(section);
            }
            if (expectedOffset != footerOffset) {
                fail(PbcDiagnosticCodes.SECTION_INVALID, "PBC sections do not end at the integrity footer", expectedOffset);
            }
            PbcCodecSupport.Reader footer = new PbcCodecSupport.Reader(input, (int) footerOffset, 8);
            long footerMagic = footer.u32(PbcDiagnosticCodes.HEADER_INVALID);
            long expectedFooterCrc = footer.u32(PbcDiagnosticCodes.HEADER_INVALID);
            if (footerMagic != PbcCodecSupport.FOOTER_MAGIC) {
                fail(PbcDiagnosticCodes.MAGIC_INVALID, "Invalid PBC integrity footer", footerOffset);
            }
            long actualFooterCrc = PbcCodecSupport.crc32(input, 0, (int) footerOffset + 4);
            if (actualFooterCrc != expectedFooterCrc) {
                fail(PbcDiagnosticCodes.CRC_MISMATCH, "PBC whole-file CRC mismatch", footerOffset + 4);
            }
            for (PbcModule.Section section : sections) {
                long actual = PbcCodecSupport.crc32(input, (int) section.offset(), (int) section.length());
                if (actual != section.crc32()) {
                    fail(PbcDiagnosticCodes.CRC_MISMATCH, "PBC section CRC mismatch", section.offset());
                }
            }

            List<PbcModule.Constant> constants = new ArrayList<>();
            List<PbcModule.Text> names = new ArrayList<>();
            List<PbcModule.Function> functions = new ArrayList<>();
            List<PbcModule.ModuleRequirement> requirements = new ArrayList<>();
            List<PbcModule.ExceptionRecord> exceptions = new ArrayList<>();
            List<PbcModule.FunctionSignature> signatures = new ArrayList<>();
            List<PbcModule.CallDescriptor> callDescriptors = new ArrayList<>();
            List<PbcModule.ClassRecord> classes = new ArrayList<>();
            List<PbcModule.MemberRecord> members = new ArrayList<>();
            byte[] instructions = new byte[0];
            long instructionCount = 0;
            Map<Integer, byte[]> optional = new LinkedHashMap<>();
            for (PbcModule.Section section : sections) {
                PbcCodecSupport.Reader payload = new PbcCodecSupport.Reader(input, (int) section.offset(),
                        (int) section.length());
                switch (section.id()) {
                    case 1 -> constants = constants(payload, section.elementCount());
                    case 2 -> names = names(payload, section.elementCount());
                    case 3 -> functions = functions(payload, section.elementCount());
                    case 4 -> requirements = requirements(payload, section.elementCount());
                    case 5 -> exceptions = exceptions(payload, section.elementCount());
                    case 6 -> {
                        instructions = payload.bytes((int) section.length(), PbcDiagnosticCodes.TRUNCATED);
                        instructionCount = section.elementCount();
                        validateInstructions(instructions, instructionCount);
                    }
                    case PbcModule.SECTION_SIGNATURES -> {
                        if (v2) {
                            signatures = signatures(payload, section.elementCount());
                        } else {
                            optional.put(section.id(), payload.bytes((int) section.length(), PbcDiagnosticCodes.TRUNCATED));
                        }
                    }
                    case PbcModule.SECTION_CALL_DESCRIPTORS -> {
                        if (v2) {
                            callDescriptors = callDescriptors(payload, section.elementCount());
                        } else {
                            optional.put(section.id(), payload.bytes((int) section.length(), PbcDiagnosticCodes.TRUNCATED));
                        }
                    }
                    case PbcModule.SECTION_OOP -> {
                        if (oop && section.flags() == 1) {
                            OopMetadata metadata = oopMetadata(payload, section.elementCount());
                            classes = metadata.classes();
                            members = metadata.members();
                        } else {
                            optional.put(section.id(), payload.bytes((int) section.length(), PbcDiagnosticCodes.TRUNCATED));
                        }
                    }
                    default -> optional.put(section.id(), payload.bytes((int) section.length(),
                            PbcDiagnosticCodes.TRUNCATED));
                }
                boolean knownV2Metadata = v2 && (section.id() == PbcModule.SECTION_SIGNATURES
                        || section.id() == PbcModule.SECTION_CALL_DESCRIPTORS
                        || section.id() == PbcModule.SECTION_OOP && oop && section.flags() == 1);
                if (payload.remaining() != 0 && (section.id() <= 6 && section.id() != 6 || knownV2Metadata)) {
                    fail(PbcDiagnosticCodes.DECODE_INVALID, "Trailing bytes in PBC section", payload.position());
                }
            }
            PbcModule.Header headerRecord = new PbcModule.Header(formatVersion, languageVersion, compilerVersion,
                    reserved16, featureFlags, headerSize, sectionCount, directoryEntrySize, reserved32a, reserved32b);
            return new PbcModule(headerRecord, input.length, sections, constants, names, functions, requirements,
                    exceptions, instructions, instructionCount, optional, signatures, callDescriptors, classes, members);
        }

        private void validateSectionCount(PbcModule.Section section) throws PbcCodecSupport.CodecException {
            boolean v2 = formatVersion == PbcModule.FORMAT_V2;
            long maximum = switch (section.id()) {
                case 1 -> profile.limits().maxConstants();
                case 2 -> profile.limits().maxNames();
                case 3 -> profile.limits().maxFunctions();
                case 4 -> profile.limits().maxModules();
                case 5 -> profile.limits().maxExceptionRecords();
                case 6 -> profile.limits().maxInstructions();
                case PbcModule.SECTION_SIGNATURES -> v2 ? profile.limits().maxFunctions() : 0;
                case PbcModule.SECTION_CALL_DESCRIPTORS -> v2 ? profile.limits().maxInstructions() : 0;
                case PbcModule.SECTION_OOP -> languageVersion == PbcModule.LANGUAGE_OOP && section.flags() == 1
                        ? profile.limits().maxFunctions() : 0;
                default -> 0;
            };
            if (section.elementCount() > maximum || !v2 && section.id() >= 7 && section.elementCount() != 0
                    || v2 && section.id() >= 7 && section.id() != PbcModule.SECTION_SIGNATURES
                    && section.id() != PbcModule.SECTION_CALL_DESCRIPTORS
                    && !(section.id() == PbcModule.SECTION_OOP && languageVersion == PbcModule.LANGUAGE_OOP
                            && section.flags() == 1)
                    && section.elementCount() != 0) {
                fail(PbcDiagnosticCodes.COUNT_LIMIT, "PBC section count exceeds the configured limit", section.offset());
            }
        }

        private List<PbcModule.Constant> constants(PbcCodecSupport.Reader reader, long count)
                throws PbcCodecSupport.CodecException {
            List<PbcModule.Constant> result = new ArrayList<>((int) count);
            for (int index = 0; index < count; index++) {
                int kind = reader.u8(PbcDiagnosticCodes.CONSTANT_INVALID);
                switch (kind) {
                    case 0 -> result.add(PbcModule.Constant.none());
                    case 1 -> {
                        int value = reader.u8(PbcDiagnosticCodes.CONSTANT_INVALID);
                        if (value > 1) {
                            fail(PbcDiagnosticCodes.CONSTANT_INVALID, "Invalid boolean constant", reader.position() - 1);
                        }
                        result.add(PbcModule.Constant.bool(value == 1));
                    }
                    case 2 -> result.add(PbcModule.Constant.integer(reader.i64(PbcDiagnosticCodes.CONSTANT_INVALID)));
                    case 3 -> result.add(PbcModule.Constant.floatingRaw(reader.i64(PbcDiagnosticCodes.CONSTANT_INVALID)));
                    case 4 -> {
                        long length = reader.u32(PbcDiagnosticCodes.CONSTANT_INVALID);
                        if (length > profile.limits().maxStringConstantBytes() || length > reader.remaining()) {
                            fail(PbcDiagnosticCodes.CONSTANT_LIMIT, "Invalid string constant length", reader.position() - 4);
                        }
                        byte[] bytes = reader.bytes((int) length, PbcDiagnosticCodes.TRUNCATED);
                        PbcCodecSupport.strictUtf8(bytes, profile.limits().maxStringConstantBytes(), false);
                        result.add(PbcModule.Constant.string(new PbcModule.Text(bytes)));
                    }
                    default -> fail(PbcDiagnosticCodes.CONSTANT_INVALID, "Unknown constant kind", reader.position() - 1);
                }
            }
            return result;
        }

        private List<PbcModule.Text> names(PbcCodecSupport.Reader reader, long count)
                throws PbcCodecSupport.CodecException {
            List<PbcModule.Text> result = new ArrayList<>((int) count);
            for (int index = 0; index < count; index++) {
                long length = reader.u32(PbcDiagnosticCodes.NAME_INVALID);
                if (length > profile.limits().maxNameBytes() || length > reader.remaining()) {
                    fail(PbcDiagnosticCodes.NAME_LIMIT, "Invalid name length", reader.position() - 4);
                }
                byte[] bytes = reader.bytes((int) length, PbcDiagnosticCodes.TRUNCATED);
                PbcCodecSupport.strictUtf8(bytes, profile.limits().maxNameBytes(), true);
                result.add(new PbcModule.Text(bytes));
            }
            return result;
        }

        private List<PbcModule.Function> functions(PbcCodecSupport.Reader reader, long count)
                throws PbcCodecSupport.CodecException {
            List<PbcModule.Function> result = new ArrayList<>((int) count);
            for (int index = 0; index < count; index++) {
                int flags = reader.u16(PbcDiagnosticCodes.FUNCTION_INVALID);
                int parent = reader.u16(PbcDiagnosticCodes.FUNCTION_INVALID);
                int parameters = reader.u16(PbcDiagnosticCodes.FUNCTION_INVALID);
                int reserved = reader.u16(PbcDiagnosticCodes.FUNCTION_INVALID);
                long name = reader.u32(PbcDiagnosticCodes.FUNCTION_INVALID);
                long codeOffset = reader.u32(PbcDiagnosticCodes.FUNCTION_INVALID);
                long codeLength = reader.u32(PbcDiagnosticCodes.FUNCTION_INVALID);
                long localCount = reader.u32(PbcDiagnosticCodes.FUNCTION_INVALID);
                long cellCount = reader.u32(PbcDiagnosticCodes.FUNCTION_INVALID);
                long freeCount = reader.u32(PbcDiagnosticCodes.FUNCTION_INVALID);
                long globalCount = reader.u32(PbcDiagnosticCodes.FUNCTION_INVALID);
                long builtinCount = reader.u32(PbcDiagnosticCodes.FUNCTION_INVALID);
                long maxStack = reader.u32(PbcDiagnosticCodes.FUNCTION_INVALID);
                long recursion = reader.u32(PbcDiagnosticCodes.FUNCTION_INVALID);
                long resourceFlags = reader.u32(PbcDiagnosticCodes.FUNCTION_INVALID);
                long exceptionStart = reader.u32(PbcDiagnosticCodes.FUNCTION_INVALID);
                int exceptionCount = reader.u16(PbcDiagnosticCodes.FUNCTION_INVALID);
                int reserved2 = reader.u16(PbcDiagnosticCodes.FUNCTION_INVALID);
                if (localCount > profile.limits().maxSlots() || cellCount > profile.limits().maxSlots()
                        || freeCount > profile.limits().maxSlots() || globalCount > profile.limits().maxSlots()
                        || builtinCount > profile.limits().maxSlots() || parameters > profile.limits().maxParameters()
                        || parameters > localCount || exceptionCount > profile.limits().maxExceptionRecords()) {
                    fail(PbcDiagnosticCodes.COUNT_LIMIT, "Invalid PBC function descriptor count", reader.position() - 60);
                }
                if (flags != 1 && (globalCount != 0 || builtinCount != 0)) {
                    fail(PbcDiagnosticCodes.FUNCTION_METADATA_INVALID,
                            "Non-module function contains global or built-in descriptors", reader.position() - 60);
                }
                List<PbcModule.LocalSlot> localSlots = new ArrayList<>((int) localCount);
                for (int slot = 0; slot < localCount; slot++) {
                    localSlots.add(new PbcModule.LocalSlot(reader.u32(PbcDiagnosticCodes.SLOT_INVALID),
                            reader.u16(PbcDiagnosticCodes.SLOT_INVALID)));
                }
                List<PbcModule.CellSlot> cellSlots = new ArrayList<>((int) cellCount);
                for (int slot = 0; slot < cellCount; slot++) {
                    cellSlots.add(new PbcModule.CellSlot(reader.u16(PbcDiagnosticCodes.SLOT_INVALID),
                            reader.u16(PbcDiagnosticCodes.SLOT_INVALID)));
                }
                List<PbcModule.FreeVariable> freeVariables = new ArrayList<>((int) freeCount);
                for (int slot = 0; slot < freeCount; slot++) {
                    freeVariables.add(new PbcModule.FreeVariable(reader.u32(PbcDiagnosticCodes.CAPTURE_INVALID),
                            reader.u16(PbcDiagnosticCodes.CAPTURE_INVALID), reader.u16(PbcDiagnosticCodes.CAPTURE_INVALID)));
                }
                List<PbcModule.GlobalSlot> globalSlots = new ArrayList<>();
                List<PbcModule.BuiltinSlot> builtinSlots = new ArrayList<>();
                if (flags == 1) {
                    for (int slot = 0; slot < globalCount; slot++) {
                        globalSlots.add(new PbcModule.GlobalSlot(reader.u32(PbcDiagnosticCodes.GLOBAL_INVALID),
                                reader.u16(PbcDiagnosticCodes.GLOBAL_INVALID)));
                    }
                    for (int slot = 0; slot < builtinCount; slot++) {
                        builtinSlots.add(new PbcModule.BuiltinSlot(reader.u32(PbcDiagnosticCodes.BUILTIN_INVALID),
                                reader.u16(PbcDiagnosticCodes.BUILTIN_INVALID)));
                    }
                }
                result.add(new PbcModule.Function(flags, parent, parameters, reserved, name, codeOffset, codeLength,
                        localCount, cellCount, freeCount, globalCount, builtinCount, maxStack, recursion, resourceFlags,
                        exceptionStart, exceptionCount, reserved2, localSlots, cellSlots, freeVariables, globalSlots,
                        builtinSlots));
            }
            return result;
        }

        private List<PbcModule.FunctionSignature> signatures(PbcCodecSupport.Reader reader, long count)
                throws PbcCodecSupport.CodecException {
            if (count > profile.limits().maxFunctions() || count > reader.remaining() / 8) {
                fail(PbcDiagnosticCodes.COUNT_LIMIT, "Invalid V2 signature count", reader.position());
            }
            List<PbcModule.FunctionSignature> result = new ArrayList<>((int) count);
            for (int index = 0; index < count; index++) {
                int flags = reader.u16(PbcDiagnosticCodes.SIGNATURE_INVALID);
                int declared = reader.u16(PbcDiagnosticCodes.SIGNATURE_INVALID);
                int positional = reader.u16(PbcDiagnosticCodes.SIGNATURE_INVALID);
                int reserved = reader.u16(PbcDiagnosticCodes.SIGNATURE_INVALID);
                if (declared > profile.limits().maxParameters() || positional > profile.limits().maxParameters()
                        || (flags & PbcModule.SIGNATURE_EXTENDED) != 0 && declared > reader.remaining() / 2) {
                    fail(PbcDiagnosticCodes.COUNT_LIMIT, "Invalid V2 signature parameter count", reader.position() - 8);
                }
                List<Integer> parameterFlags = new ArrayList<>((int) declared);
                if ((flags & PbcModule.SIGNATURE_EXTENDED) != 0) {
                    for (int parameter = 0; parameter < declared; parameter++) {
                        parameterFlags.add(reader.u16(PbcDiagnosticCodes.SIGNATURE_INVALID));
                    }
                }
                result.add(new PbcModule.FunctionSignature(flags, declared, positional, reserved, parameterFlags));
            }
            return result;
        }

        private List<PbcModule.CallDescriptor> callDescriptors(PbcCodecSupport.Reader reader, long count)
                throws PbcCodecSupport.CodecException {
            if (count > profile.limits().maxInstructions() || count > reader.remaining() / 8) {
                fail(PbcDiagnosticCodes.COUNT_LIMIT, "Invalid V2 call descriptor count", reader.position());
            }
            List<PbcModule.CallDescriptor> result = new ArrayList<>((int) count);
            for (int index = 0; index < count; index++) {
                int flags = reader.u16(PbcDiagnosticCodes.CALL_DESCRIPTOR_INVALID);
                int positional = reader.u16(PbcDiagnosticCodes.CALL_DESCRIPTOR_INVALID);
                int keywords = reader.u16(PbcDiagnosticCodes.CALL_DESCRIPTOR_INVALID);
                int reserved = reader.u16(PbcDiagnosticCodes.CALL_DESCRIPTOR_INVALID);
                if (keywords > profile.limits().maxParameters() || keywords > profile.limits().maxCallArguments()
                        || keywords > reader.remaining() / 4) {
                    fail(PbcDiagnosticCodes.COUNT_LIMIT, "Invalid V2 call keyword count", reader.position() - 8);
                }
                List<Long> nameIndexes = new ArrayList<>((int) keywords);
                for (int keyword = 0; keyword < keywords; keyword++) {
                    nameIndexes.add(reader.u32(PbcDiagnosticCodes.CALL_DESCRIPTOR_INVALID));
                }
                result.add(new PbcModule.CallDescriptor(flags, positional, keywords, reserved, nameIndexes));
            }
            return result;
        }

        private OopMetadata oopMetadata(PbcCodecSupport.Reader reader, long classCount)
                throws PbcCodecSupport.CodecException {
            long declaredClasses = reader.u32(PbcDiagnosticCodes.SECTION_INVALID);
            long memberCount = reader.u32(PbcDiagnosticCodes.SECTION_INVALID);
            long reserved = reader.u32(PbcDiagnosticCodes.SECTION_INVALID);
            if (declaredClasses != classCount || reserved != 0
                    || classCount > profile.limits().maxFunctions()
                    || memberCount > profile.limits().maxInstructions()
                    || 12L + classCount * 32L + memberCount * 24L > reader.remaining() + 12L) {
                fail(PbcDiagnosticCodes.SECTION_INVALID, "Invalid OOP metadata counts or payload size", reader.position() - 12);
            }
            long expectedSize = 12L + classCount * 32L + memberCount * 24L;
            if (expectedSize != reader.remaining() + 12L) {
                fail(PbcDiagnosticCodes.DECODE_INVALID, "OOP metadata payload size does not match its counts", reader.position());
            }
            List<PbcModule.ClassRecord> classes = new ArrayList<>((int) classCount);
            for (int index = 0; index < classCount; index++) {
                classes.add(new PbcModule.ClassRecord(reader.u32(PbcDiagnosticCodes.SECTION_INVALID),
                        reader.u32(PbcDiagnosticCodes.SECTION_INVALID), reader.u32(PbcDiagnosticCodes.SECTION_INVALID),
                        reader.u32(PbcDiagnosticCodes.SECTION_INVALID), reader.u32(PbcDiagnosticCodes.SECTION_INVALID),
                        reader.u32(PbcDiagnosticCodes.SECTION_INVALID), reader.u32(PbcDiagnosticCodes.SECTION_INVALID),
                        reader.u32(PbcDiagnosticCodes.SECTION_INVALID)));
            }
            List<PbcModule.MemberRecord> members = new ArrayList<>((int) memberCount);
            for (int index = 0; index < memberCount; index++) {
                long nameIndex = reader.u32(PbcDiagnosticCodes.SECTION_INVALID);
                long visibility = reader.u32(PbcDiagnosticCodes.SECTION_INVALID);
                long kind = reader.u32(PbcDiagnosticCodes.SECTION_INVALID);
                if (visibility > Integer.MAX_VALUE || kind > Integer.MAX_VALUE) {
                    fail(PbcDiagnosticCodes.SECTION_INVALID, "OOP member flags are out of range", reader.position() - 12);
                }
                members.add(new PbcModule.MemberRecord(nameIndex, (int) visibility, (int) kind,
                        reader.u32(PbcDiagnosticCodes.SECTION_INVALID), reader.u32(PbcDiagnosticCodes.SECTION_INVALID),
                        reader.u32(PbcDiagnosticCodes.SECTION_INVALID)));
            }
            return new OopMetadata(classes, members);
        }

        private record OopMetadata(List<PbcModule.ClassRecord> classes, List<PbcModule.MemberRecord> members) {
        }

        private List<PbcModule.ModuleRequirement> requirements(PbcCodecSupport.Reader reader, long count)
                throws PbcCodecSupport.CodecException {
            List<PbcModule.ModuleRequirement> result = new ArrayList<>((int) count);
            for (int index = 0; index < count; index++) {
                long name = reader.u32(PbcDiagnosticCodes.MODULE_INVALID);
                int major = reader.u16(PbcDiagnosticCodes.MODULE_INVALID);
                int minor = reader.u16(PbcDiagnosticCodes.MODULE_INVALID);
                int capabilities = reader.u16(PbcDiagnosticCodes.MODULE_INVALID);
                int flags = reader.u16(PbcDiagnosticCodes.MODULE_INVALID);
                long reserved = reader.u32(PbcDiagnosticCodes.MODULE_INVALID);
                if (capabilities > profile.limits().maxCapabilitiesPerModule()) {
                    fail(PbcDiagnosticCodes.COUNT_LIMIT, "Too many module capabilities", reader.position() - 16);
                }
                List<Long> capabilityNames = new ArrayList<>(capabilities);
                for (int capability = 0; capability < capabilities; capability++) {
                    capabilityNames.add(reader.u32(PbcDiagnosticCodes.MODULE_INVALID));
                }
                result.add(new PbcModule.ModuleRequirement(name, major, minor, capabilities, flags, reserved,
                        capabilityNames));
            }
            return result;
        }

        private List<PbcModule.ExceptionRecord> exceptions(PbcCodecSupport.Reader reader, long count)
                throws PbcCodecSupport.CodecException {
            List<PbcModule.ExceptionRecord> result = new ArrayList<>((int) count);
            for (int index = 0; index < count; index++) {
                result.add(new PbcModule.ExceptionRecord(reader.u16(PbcDiagnosticCodes.EXCEPTION_INVALID),
                        reader.u16(PbcDiagnosticCodes.EXCEPTION_INVALID), reader.u32(PbcDiagnosticCodes.EXCEPTION_INVALID),
                        reader.u32(PbcDiagnosticCodes.EXCEPTION_INVALID), reader.u32(PbcDiagnosticCodes.EXCEPTION_INVALID),
                        reader.u32(PbcDiagnosticCodes.EXCEPTION_INVALID), reader.u32(PbcDiagnosticCodes.EXCEPTION_INVALID),
                        reader.u32(PbcDiagnosticCodes.EXCEPTION_INVALID)));
            }
            return result;
        }

        private void validateInstructions(byte[] code, long declaredCount) throws PbcCodecSupport.CodecException {
            int offset = 0;
            long count = 0;
            while (offset < code.length) {
                if (count >= profile.limits().maxInstructions()) {
                    fail(PbcDiagnosticCodes.INSTRUCTION_LIMIT, "PBC instruction limit exceeded", offset);
                }
                PbcOpcode opcode = PbcOpcode.byId(code[offset] & 0xFF, formatVersion, languageVersion);
                if (opcode == null) {
                    fail(PbcDiagnosticCodes.OPCODE_UNKNOWN, "Unknown PBC opcode", offset);
                }
                int length = 1 + opcode.operandBytes();
                if (length > code.length - offset) {
                    fail(PbcDiagnosticCodes.OPERAND_TRUNCATED, "Truncated PBC instruction operand", offset);
                }
                offset += length;
                count++;
            }
            if (count != declaredCount) {
                fail(PbcDiagnosticCodes.INSTRUCTION_COUNT_MISMATCH, "PBC instruction count mismatch", offset);
            }
        }

        private void fail(String code, String message, long offset) throws PbcCodecSupport.CodecException {
            throw new PbcCodecSupport.CodecException(code, message, offset);
        }
    }
}
