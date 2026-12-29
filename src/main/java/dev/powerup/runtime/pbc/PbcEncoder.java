package dev.powerup.runtime.pbc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class PbcEncoder {
    public static PbcEncodingResult encode(PbcModule module) {
        return encode(module, PbcVerificationProfile.defaults());
    }

    public static PbcEncodingResult encode(PbcModule module, PbcVerificationProfile profile) {
        Objects.requireNonNull(module, "module");
        Objects.requireNonNull(profile, "profile");
        PbcVerificationResult verification = PbcVerifier.verify(module, profile);
        if (!verification.isValid()) {
            return PbcEncodingResult.failure(verification.diagnostics());
        }
        try {
            return PbcEncodingResult.success(new Encoder(module, profile).encode());
        } catch (PbcCodecSupport.CodecException exception) {
            return PbcEncodingResult.failure(List.of(exception.diagnostic()));
        } catch (RuntimeException exception) {
            return PbcEncodingResult.failure(List.of(new PbcDiagnostic(
                    PbcDiagnosticCodes.ENCODE_INVALID, "PBC encoding failed: " + exception.getClass().getSimpleName(), -1, -1)));
        }
    }

    static byte[] encodeCanonical(PbcModule module, PbcVerificationProfile profile) throws PbcCodecSupport.CodecException {
        return new Encoder(module, profile).encode();
    }

    private static final class Encoder {
        private final PbcModule module;
        private final PbcVerificationProfile profile;

        private Encoder(PbcModule module, PbcVerificationProfile profile) {
            this.module = module;
            this.profile = profile;
        }

        private byte[] encode() throws PbcCodecSupport.CodecException {
            List<Payload> payloads = payloads();
            long headerSize = 32L + 20L * payloads.size();
            long fileSize = headerSize + 8;
            for (Payload payload : payloads) {
                fileSize = PbcCodecSupport.add(fileSize, payload.bytes.length, "PBC file size overflow");
            }
            if (fileSize > profile.limits().maxFileSize()) {
                throw new PbcCodecSupport.CodecException(PbcDiagnosticCodes.FILE_LIMIT,
                        "Encoded PBC file exceeds the configured limit", -1);
            }
            int outputSize = PbcCodecSupport.checkedSize(fileSize, "PBC file is too large");
            PbcCodecSupport.Writer output = new PbcCodecSupport.Writer(outputSize);
            PbcModule.Header header = module.header();
            output.u32(PbcCodecSupport.MAGIC);
            output.u16(header.formatVersion());
            output.u16(header.languageVersion());
            output.u16(header.compilerVersion());
            output.u16(header.reserved16());
            output.u32(header.featureFlags());
            output.u32(headerSize);
            output.u16(payloads.size());
            output.u16(header.directoryEntrySize());
            output.u32(header.reserved32a());
            output.u32(header.reserved32b());

            long offset = headerSize;
            for (Payload payload : payloads) {
                output.u16(payload.id);
                output.u16(payload.flags);
                output.u32(offset);
                output.u32(payload.bytes.length);
                output.u32(payload.elementCount);
                output.u32(PbcCodecSupport.crc32(payload.bytes, 0, payload.bytes.length));
                offset = PbcCodecSupport.add(offset, payload.bytes.length, "PBC section offset overflow");
            }
            for (Payload payload : payloads) {
                output.bytes(payload.bytes);
            }
            output.u32(PbcCodecSupport.FOOTER_MAGIC);
            byte[] prefix = output.toByteArray();
            output.u32(PbcCodecSupport.crc32(prefix, 0, prefix.length));
            byte[] result = output.toByteArray();
            if (result.length != outputSize) {
                throw new PbcCodecSupport.CodecException(PbcDiagnosticCodes.ENCODE_INVALID,
                        "Encoded PBC size is inconsistent", -1);
            }
            return result;
        }

        private List<Payload> payloads() throws PbcCodecSupport.CodecException {
            if (module.header().formatVersion() == PbcModule.FORMAT_V2) {
                return payloadsV2();
            }
            List<Payload> result = new ArrayList<>();
            result.add(new Payload(1, 1, module.constants().size(), constants()));
            result.add(new Payload(2, 1, module.names().size(), names()));
            result.add(new Payload(3, 1, module.functions().size(), functions()));
            result.add(new Payload(4, 1, module.moduleRequirements().size(), requirements()));
            result.add(new Payload(5, 1, module.exceptionRecords().size(), exceptions()));
            result.add(new Payload(6, 1, module.instructionCount(), module.instructionStream()));

            Map<Integer, byte[]> optional = module.optionalSectionPayloads();
            Set<Integer> sectionOptionalIds = new HashSet<>();
            for (PbcModule.Section section : module.sections()) {
                if (section.id() >= 7) {
                    sectionOptionalIds.add(section.id());
                }
            }
            if (!sectionOptionalIds.equals(optional.keySet())) {
                throw new PbcCodecSupport.CodecException(PbcDiagnosticCodes.SECTION_INVALID,
                        "Optional section metadata and payloads do not match", -1);
            }
            for (PbcModule.Section section : module.sections()) {
                if (section.id() < 7) {
                    continue;
                }
                byte[] bytes = optional.get(section.id());
                if (section.flags() != 2 || section.elementCount() != 0 || section.length() != bytes.length) {
                    throw new PbcCodecSupport.CodecException(PbcDiagnosticCodes.SECTION_INVALID,
                            "Invalid optional section metadata", section.offset());
                }
                result.add(new Payload(section.id(), 2, 0, bytes));
            }
            result.sort(Comparator.comparingInt(payload -> payload.id));
            long sectionBytes = 0;
            int optionalExtensions = 0;
            for (Payload payload : result) {
                if (payload.bytes.length > profile.limits().maxSectionSize()) {
                    throw new PbcCodecSupport.CodecException(PbcDiagnosticCodes.SECTION_INVALID,
                            "PBC section exceeds the configured limit", -1);
                }
                sectionBytes = PbcCodecSupport.add(sectionBytes, payload.bytes.length, "PBC section size overflow");
                if (payload.id >= 0x0100) {
                    optionalExtensions++;
                }
            }
            if (optionalExtensions > profile.limits().maxOptionalExtensionSections()) {
                throw new PbcCodecSupport.CodecException(PbcDiagnosticCodes.COUNT_LIMIT,
                        "Too many optional PBC sections", -1);
            }
            return result;
        }

        private List<Payload> payloadsV2() throws PbcCodecSupport.CodecException {
            List<Payload> result = new ArrayList<>();
            result.add(new Payload(1, 1, module.constants().size(), constants()));
            result.add(new Payload(2, 1, module.names().size(), names()));
            result.add(new Payload(3, 1, module.functions().size(), functions()));
            result.add(new Payload(4, 1, module.moduleRequirements().size(), requirements()));
            result.add(new Payload(5, 1, module.exceptionRecords().size(), exceptions()));
            result.add(new Payload(6, 1, module.instructionCount(), module.instructionStream()));

            boolean oop = module.header().languageVersion() == PbcModule.LANGUAGE_OOP;
            PbcModule.Section oopSection = null;
            for (PbcModule.Section section : module.sections()) {
                if (section.id() == PbcModule.SECTION_OOP && section.flags() == 1) {
                    oopSection = section;
                }
            }
            boolean typedOop = oop && (oopSection != null || !module.classes().isEmpty() || !module.members().isEmpty());
            Map<Integer, byte[]> optional = module.optionalSectionPayloads();
            Set<Integer> expectedOptional = new HashSet<>();
            for (PbcModule.Section section : module.sections()) {
                int id = section.id();
                if (id >= 7 && id != PbcModule.SECTION_SIGNATURES && id != PbcModule.SECTION_CALL_DESCRIPTORS
                        && !(typedOop && id == PbcModule.SECTION_OOP)) {
                    expectedOptional.add(id);
                    if (section.flags() != 2 || section.elementCount() != 0) {
                        throw new PbcCodecSupport.CodecException(PbcDiagnosticCodes.SECTION_INVALID,
                                "Invalid optional PBC section metadata", section.offset());
                    }
                }
            }
            if (!expectedOptional.equals(optional.keySet())) {
                throw new PbcCodecSupport.CodecException(PbcDiagnosticCodes.SECTION_INVALID,
                        "Optional section metadata and payloads do not match", -1);
            }

            addV2Payload(result, PbcModule.SECTION_SIGNATURES, module.signatures().size(), signatures());
            addV2Payload(result, PbcModule.SECTION_CALL_DESCRIPTORS, module.callDescriptors().size(), callDescriptors());
            if (typedOop) {
                addV2Payload(result, PbcModule.SECTION_OOP, module.classes().size(), oopMetadata());
            }
            for (PbcModule.Section section : module.sections()) {
                int id = section.id();
                if (id >= 7 && id != PbcModule.SECTION_SIGNATURES && id != PbcModule.SECTION_CALL_DESCRIPTORS
                        && !(typedOop && id == PbcModule.SECTION_OOP)) {
                    byte[] bytes = optional.get(id);
                    if (bytes == null || section.length() != bytes.length) {
                        throw new PbcCodecSupport.CodecException(PbcDiagnosticCodes.SECTION_INVALID,
                                "Invalid optional PBC section length", section.offset());
                    }
                    result.add(new Payload(id, 2, 0, bytes));
                }
            }
            result.sort(Comparator.comparingInt(payload -> payload.id));
            long sectionBytes = 0;
            int optionalExtensions = 0;
            for (Payload payload : result) {
                if (payload.bytes.length > profile.limits().maxSectionSize()) {
                    throw new PbcCodecSupport.CodecException(PbcDiagnosticCodes.SECTION_INVALID,
                            "PBC section exceeds the configured limit", -1);
                }
                sectionBytes = PbcCodecSupport.add(sectionBytes, payload.bytes.length, "PBC section size overflow");
                if (payload.id >= 0x0103 || payload.id == PbcModule.SECTION_OOP && !typedOop) {
                    optionalExtensions++;
                }
            }
            if (optionalExtensions > profile.limits().maxOptionalExtensionSections()) {
                throw new PbcCodecSupport.CodecException(PbcDiagnosticCodes.COUNT_LIMIT,
                        "Too many optional PBC sections", -1);
            }
            return result;
        }

        private void addV2Payload(List<Payload> result, int id, long count, byte[] bytes)
                throws PbcCodecSupport.CodecException {
            PbcModule.Section section = null;
            for (PbcModule.Section candidate : module.sections()) {
                if (candidate.id() == id) {
                    section = candidate;
                    break;
                }
            }
            if (section == null || section.flags() != 1 || section.elementCount() != count
                    || section.length() != bytes.length) {
                throw new PbcCodecSupport.CodecException(PbcDiagnosticCodes.SECTION_INVALID,
                        "V2 section metadata does not match its payload", section == null ? -1 : section.offset());
            }
            result.add(new Payload(id, 1, count, bytes));
        }

        private byte[] oopMetadata() throws PbcCodecSupport.CodecException {
            long size = 12L;
            size = PbcCodecSupport.add(size, PbcCodecSupport.multiply(module.classes().size(), 32,
                    "OOP class section size overflow"), "OOP class section size overflow");
            size = PbcCodecSupport.add(size, PbcCodecSupport.multiply(module.members().size(), 24,
                    "OOP member section size overflow"), "OOP member section size overflow");
            PbcCodecSupport.Writer output = new PbcCodecSupport.Writer(PbcCodecSupport.checkedSize(size,
                    "OOP metadata section is too large"));
            output.u32(module.classes().size());
            output.u32(module.members().size());
            output.u32(0);
            for (PbcModule.ClassRecord classRecord : module.classes()) {
                output.u32(classRecord.nameIndex());
                output.u32(classRecord.baseClassId());
                output.u32(classRecord.classFunctionId());
                output.u32(classRecord.firstMemberIndex());
                output.u32(classRecord.memberCount());
                output.u32(classRecord.fieldCount());
                output.u32(classRecord.classAttributeCount());
                output.u32(classRecord.reserved());
            }
            for (PbcModule.MemberRecord member : module.members()) {
                output.u32(member.nameIndex());
                output.u32(member.visibility());
                output.u32(member.kind());
                output.u32(member.functionId());
                output.u32(member.slotIndex());
                output.u32(member.reserved());
            }
            return output.toByteArray();
        }

        private byte[] signatures() throws PbcCodecSupport.CodecException {
            long size = 0;
            for (PbcModule.FunctionSignature signature : module.signatures()) {
                long recordSize = 8;
                if ((signature.signatureFlags() & PbcModule.SIGNATURE_EXTENDED) != 0) {
                    recordSize = PbcCodecSupport.add(recordSize,
                            PbcCodecSupport.multiply(signature.declaredParameterCount(), 2,
                                    "Signature size overflow"), "Signature size overflow");
                }
                size = PbcCodecSupport.add(size, recordSize, "Signature section size overflow");
            }
            PbcCodecSupport.Writer output = new PbcCodecSupport.Writer(PbcCodecSupport.checkedSize(size,
                    "Signature section is too large"));
            for (PbcModule.FunctionSignature signature : module.signatures()) {
                output.u16(signature.signatureFlags());
                output.u16(signature.declaredParameterCount());
                output.u16(signature.positionalParameterCount());
                output.u16(signature.reserved());
                if ((signature.signatureFlags() & PbcModule.SIGNATURE_EXTENDED) != 0) {
                    for (int flags : signature.parameterFlags()) {
                        output.u16(flags);
                    }
                }
            }
            return output.toByteArray();
        }

        private byte[] callDescriptors() throws PbcCodecSupport.CodecException {
            long size = 0;
            for (PbcModule.CallDescriptor descriptor : module.callDescriptors()) {
                size = PbcCodecSupport.add(size,
                        PbcCodecSupport.add(8, PbcCodecSupport.multiply(descriptor.keywordCount(), 4,
                                "Call descriptor size overflow"), "Call descriptor size overflow"),
                        "Call descriptor section size overflow");
            }
            PbcCodecSupport.Writer output = new PbcCodecSupport.Writer(PbcCodecSupport.checkedSize(size,
                    "Call descriptor section is too large"));
            for (PbcModule.CallDescriptor descriptor : module.callDescriptors()) {
                output.u16(descriptor.flags());
                output.u16(descriptor.positionalCount());
                output.u16(descriptor.keywordCount());
                output.u16(descriptor.reserved());
                for (long nameIndex : descriptor.keywordNameIndexes()) {
                    output.u32(nameIndex);
                }
            }
            return output.toByteArray();
        }

        private byte[] constants() throws PbcCodecSupport.CodecException {
            long size = 0;
            for (PbcModule.Constant constant : module.constants()) {
                size = PbcCodecSupport.add(size, constantSize(constant), "Constant section size overflow");
            }
            PbcCodecSupport.Writer output = new PbcCodecSupport.Writer(PbcCodecSupport.checkedSize(size,
                    "Constant section is too large"));
            for (PbcModule.Constant constant : module.constants()) {
                output.u8(constant.kind());
                switch (constant.kind()) {
                    case 0 -> {
                    }
                    case 1 -> output.u8(constant.booleanValue() ? 1 : 0);
                    case 2 -> output.i64(constant.integerValue());
                    case 3 -> output.i64(constant.floatBits());
                    case 4 -> {
                        byte[] text = constant.stringValue().utf8();
                        output.u32(text.length);
                        output.bytes(text);
                    }
                    default -> throw new PbcCodecSupport.CodecException(PbcDiagnosticCodes.CONSTANT_INVALID,
                            "Invalid constant kind", -1);
                }
            }
            return output.toByteArray();
        }

        private long constantSize(PbcModule.Constant constant) throws PbcCodecSupport.CodecException {
            return switch (constant.kind()) {
                case 0 -> 1;
                case 1 -> 2;
                case 2, 3 -> 9;
                case 4 -> PbcCodecSupport.add(5, constant.stringValue().utf8().length,
                        "String constant size overflow");
                default -> throw new PbcCodecSupport.CodecException(PbcDiagnosticCodes.CONSTANT_INVALID,
                        "Invalid constant kind", -1);
            };
        }

        private byte[] names() throws PbcCodecSupport.CodecException {
            long size = 0;
            for (PbcModule.Text name : module.names()) {
                size = PbcCodecSupport.add(size, 4L + name.utf8().length, "Name section size overflow");
            }
            PbcCodecSupport.Writer output = new PbcCodecSupport.Writer(PbcCodecSupport.checkedSize(size,
                    "Name section is too large"));
            for (PbcModule.Text name : module.names()) {
                byte[] bytes = name.utf8();
                output.u32(bytes.length);
                output.bytes(bytes);
            }
            return output.toByteArray();
        }

        private byte[] functions() throws PbcCodecSupport.CodecException {
            long size = 0;
            for (PbcModule.Function function : module.functions()) {
                size = PbcCodecSupport.add(size, functionSize(function), "Function section size overflow");
            }
            PbcCodecSupport.Writer output = new PbcCodecSupport.Writer(PbcCodecSupport.checkedSize(size,
                    "Function section is too large"));
            for (PbcModule.Function function : module.functions()) {
                output.u16(function.flags());
                output.u16(function.parentFunctionId());
                output.u16(function.parameterCount());
                output.u16(function.reserved());
                output.u32(function.nameIndex());
                output.u32(function.codeOffset());
                output.u32(function.codeLength());
                output.u32(function.localCount());
                output.u32(function.cellCount());
                output.u32(function.freeCount());
                output.u32(function.globalCount());
                output.u32(function.builtinCount());
                output.u32(function.maxStack());
                output.u32(function.recursionLimit());
                output.u32(function.resourceFlags());
                output.u32(function.exceptionStart());
                output.u16(function.exceptionCount());
                output.u16(function.reserved2());
                for (PbcModule.LocalSlot slot : function.localSlots()) {
                    output.u32(slot.nameIndex());
                    output.u16(slot.flags());
                }
                for (PbcModule.CellSlot slot : function.cellSlots()) {
                    output.u16(slot.localSlot());
                    output.u16(slot.reserved());
                }
                for (PbcModule.FreeVariable free : function.freeVariables()) {
                    output.u32(free.nameIndex());
                    output.u16((int) free.depth());
                    output.u16(free.cellSlot());
                }
                if (function.flags() == 1) {
                    for (PbcModule.GlobalSlot slot : function.globalSlots()) {
                        output.u32(slot.nameIndex());
                        output.u16(slot.flags());
                    }
                    for (PbcModule.BuiltinSlot slot : function.builtinSlots()) {
                        output.u32(slot.nameIndex());
                        output.u16(slot.flags());
                    }
                }
            }
            return output.toByteArray();
        }

        private long functionSize(PbcModule.Function function) throws PbcCodecSupport.CodecException {
            long size = 60;
            size = PbcCodecSupport.add(size, PbcCodecSupport.multiply(function.localCount(), 6,
                    "Function size overflow"), "Function size overflow");
            size = PbcCodecSupport.add(size, PbcCodecSupport.multiply(function.cellCount(), 4,
                    "Function size overflow"), "Function size overflow");
            size = PbcCodecSupport.add(size, PbcCodecSupport.multiply(function.freeCount(), 8,
                    "Function size overflow"), "Function size overflow");
            if (function.flags() == 1) {
                size = PbcCodecSupport.add(size, PbcCodecSupport.multiply(function.globalCount(), 6,
                        "Function size overflow"), "Function size overflow");
                size = PbcCodecSupport.add(size, PbcCodecSupport.multiply(function.builtinCount(), 6,
                        "Function size overflow"), "Function size overflow");
            }
            return size;
        }

        private byte[] requirements() throws PbcCodecSupport.CodecException {
            long size = 0;
            for (PbcModule.ModuleRequirement requirement : module.moduleRequirements()) {
                size = PbcCodecSupport.add(size, PbcCodecSupport.add(16,
                        PbcCodecSupport.multiply(requirement.capabilityCount(), 4, "Requirement size overflow"),
                        "Requirement size overflow"), "Requirement section size overflow");
            }
            PbcCodecSupport.Writer output = new PbcCodecSupport.Writer(PbcCodecSupport.checkedSize(size,
                    "Requirement section is too large"));
            for (PbcModule.ModuleRequirement requirement : module.moduleRequirements()) {
                output.u32(requirement.nameIndex());
                output.u16(requirement.apiMajor());
                output.u16(requirement.apiMinor());
                output.u16(requirement.capabilityCount());
                output.u16(requirement.flags());
                output.u32(requirement.reserved());
                for (long capability : requirement.capabilityNameIndexes()) {
                    output.u32(capability);
                }
            }
            return output.toByteArray();
        }

        private byte[] exceptions() throws PbcCodecSupport.CodecException {
            long size = PbcCodecSupport.multiply(module.exceptionRecords().size(), 28,
                    "Exception section size overflow");
            PbcCodecSupport.Writer output = new PbcCodecSupport.Writer(PbcCodecSupport.checkedSize(size,
                    "Exception section is too large"));
            for (PbcModule.ExceptionRecord record : module.exceptionRecords()) {
                output.u16(record.functionId());
                output.u16(record.kind());
                output.u32(record.protectedStart());
                output.u32(record.protectedLength());
                output.u32(record.handlerOffset());
                output.u32(record.cleanupOffset());
                output.u32(record.exceptionNameIndex());
                output.u32(record.reserved());
            }
            return output.toByteArray();
        }
    }

    private record Payload(int id, int flags, long elementCount, byte[] bytes) {
    }
}
