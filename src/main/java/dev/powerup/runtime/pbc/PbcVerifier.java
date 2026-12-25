package dev.powerup.runtime.pbc;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeSet;

public final class PbcVerifier {
    private static final long NO_NAME = 0xFFFFFFFFL;
    private static final long NO_OFFSET = 0xFFFFFFFFL;
    private static final long UINT32_MAX = 0xFFFFFFFFL;
    private static final int NO_FUNCTION = -1;
    private static final int MAX_VERIFICATION_CACHE_ENTRIES = 64;
    private static final Map<VerificationCacheKey, PbcVerificationResult> VERIFICATION_CACHE =
            new java.util.LinkedHashMap<>(16, 0.75f, true);

    private PbcVerifier() {
    }

    /**
     * Verification is a pure function of an immutable module and an immutable
     * profile, so repeated checks of the same pair return the cached verdict.
     * The cache is keyed by module identity and profile value, is bounded, and
     * stores both valid and invalid verdicts — an invalid module is still
     * rejected on every call.
     */
    private record VerificationCacheKey(PbcModule module, PbcVerificationProfile profile) {
        @Override
        public boolean equals(Object other) {
            return other instanceof VerificationCacheKey key
                    && key.module == module
                    && key.profile.equals(profile);
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(module) + profile.hashCode();
        }
    }

    public static PbcVerificationResult verify(PbcModule module) {
        return verify(module, PbcVerificationProfile.defaults());
    }

    public static PbcVerificationResult verify(PbcModule module, PbcVerificationProfile profile) {
        Objects.requireNonNull(module, "module");
        Objects.requireNonNull(profile, "profile");
        VerificationCacheKey key = new VerificationCacheKey(module, profile);
        synchronized (VERIFICATION_CACHE) {
            PbcVerificationResult cached = VERIFICATION_CACHE.get(key);
            if (cached != null) {
                return cached;
            }
        }
        PbcVerificationResult result = new Verifier(module, profile).run();
        synchronized (VERIFICATION_CACHE) {
            if (VERIFICATION_CACHE.size() >= MAX_VERIFICATION_CACHE_ENTRIES) {
                VerificationCacheKey eldest = VERIFICATION_CACHE.keySet().iterator().next();
                VERIFICATION_CACHE.remove(eldest);
            }
            VERIFICATION_CACHE.put(key, result);
        }
        return result;
    }

    private static final class Verifier {
        private final PbcModule module;
        private final PbcVerificationProfile profile;
        private final PbcLimits limits;
        private final DiagnosticCollector diagnostics = new DiagnosticCollector();
        private final List<FunctionInfo> functions = new ArrayList<>();
        private final List<String> decodedNames = new ArrayList<>();
        private final List<PbcInstruction> instructions = new ArrayList<>();
        private final Set<Integer> generatorFunctions = new TreeSet<>();
        private final Set<Long> instructionBoundaries = new HashSet<>();
        private final Map<Long, PbcInstruction> instructionByOffset = new HashMap<>();
        private final Map<CaptureKey, PbcModule.FreeVariable> freeByFunctionAndName = new HashMap<>();
        private final Map<CaptureKey, Integer> declaringByFunctionAndName = new HashMap<>();
        private final Map<Integer, Integer> classByFunction = new HashMap<>();
        private final Map<Integer, Integer> methodOwners = new HashMap<>();
        private boolean[] nameValid;
        private boolean[] constantValid;
        private boolean decodeComplete;
        private boolean allFunctionsMetadataValid = true;
        private boolean allRangesValid = true;
        private boolean exceptionStructureValid = true;
        private boolean v2MetadataValid = true;
        private Map<Long, Integer> normalHeights = Map.of();
        private List<UnpackPattern> unpackPatterns = List.of();
        private int[] unpackLeafCounts = new int[0];
        private boolean unpackPatternsValid = true;

        private Verifier(PbcModule module, PbcVerificationProfile profile) {
            this.module = module;
            this.profile = profile;
            this.limits = profile.limits();
        }

        private PbcVerificationResult run() {
            validateHeaderAndSections();
            validateConstantsAndNames();
            validateUnpackPatterns();
            validateFunctions();
            validateV2Metadata();
            validateCaptureRelationships();
            validateModuleRequirements();
            int exceptionDiagnosticStart = diagnostics.size();
            validateExceptionRecords();
            exceptionStructureValid &= diagnostics.size() == exceptionDiagnosticStart;
            decodeInstructions();
            deriveGeneratorFunctions();
            validateOopMetadata();
            validateInstructionReferences();
            exceptionDiagnosticStart = diagnostics.size();
            validateExceptionControlFlow();
            exceptionStructureValid &= diagnostics.size() == exceptionDiagnosticStart;
            validateFeatures();
            if (decodeComplete && allFunctionsMetadataValid && allRangesValid && exceptionStructureValid && v2MetadataValid
                    && unpackPatternsValid) {
                verifyControlFlow();
            }
            PbcVerificationResult result = diagnostics.result();
            return result.isValid() ? diagnostics.result(generatorFunctions) : result;
        }

        private void deriveGeneratorFunctions() {
            if (module.header().formatVersion() != PbcModule.FORMAT_V2
                    || module.header().languageVersion() != PbcModule.FORMAT_V2
                    && module.header().languageVersion() != PbcModule.LANGUAGE_OOP) {
                return;
            }
            for (PbcInstruction instruction : instructions) {
                if (instruction.opcode() == PbcOpcode.YIELD_VALUE && instruction.functionId() > 0) {
                    generatorFunctions.add(instruction.functionId());
                }
            }
        }

        private void validateHeaderAndSections() {
            PbcModule.Header header = module.header();
            boolean v2 = header.formatVersion() == PbcModule.FORMAT_V2;
            if (header.formatVersion() != PbcModule.FORMAT_V1 && !v2) {
                report(PbcDiagnosticCodes.VERSION_UNSUPPORTED, "Unsupported PBC format version", NO_FUNCTION, -1);
            }
            if (header.formatVersion() == PbcModule.FORMAT_V1 && header.languageVersion() != PbcModule.FORMAT_V1
                    || v2 && header.languageVersion() != PbcModule.FORMAT_V1
                    && header.languageVersion() != PbcModule.FORMAT_V2
                    && header.languageVersion() != PbcModule.LANGUAGE_OOP) {
                report(PbcDiagnosticCodes.VERSION_UNSUPPORTED, "Unsupported language version", NO_FUNCTION, -1);
            }
            if (header.compilerVersion() <= 0 || header.compilerVersion() > 0xFFFF || header.reserved16() != 0
                    || header.reserved32a() != 0 || header.reserved32b() != 0 || header.directoryEntrySize() != 20) {
                report(PbcDiagnosticCodes.HEADER_INVALID, "Invalid header reserved value or directory size",
                        NO_FUNCTION, -1);
            }
            long expectedHeaderSize = 32L + 20L * header.sectionCount();
            if (header.sectionCount() < (v2 ? 8 : 6) || header.sectionCount() > 0xFFFF
                    || header.sectionCount() != module.sections().size() || header.headerSize() != expectedHeaderSize
                    || header.sectionCount() > limits.maxSections()) {
                report(PbcDiagnosticCodes.HEADER_INVALID, "Invalid header size or section count", NO_FUNCTION, -1);
            }
            if (module.fileSize() < 8 || module.fileSize() > limits.maxFileSize()) {
                report(PbcDiagnosticCodes.FILE_LIMIT, "Invalid or excessive PBC file size", NO_FUNCTION, -1);
            }
            if (header.featureFlags() < 0 || header.featureFlags() > UINT32_MAX
                    || (header.featureFlags() & ~0x3FL) != 0) {
                report(PbcDiagnosticCodes.FEATURE_UNSUPPORTED, "Unsupported or reserved feature flags",
                        NO_FUNCTION, -1);
            }
            validateSections(header);
        }

        private void validateSections(PbcModule.Header header) {
            boolean v2 = header.formatVersion() == PbcModule.FORMAT_V2;
            boolean oop = v2 && header.languageVersion() == PbcModule.LANGUAGE_OOP;
            Map<Integer, PbcModule.Section> byId = new HashMap<>();
            int optionalExtensions = 0;
            long footerOffset = module.fileSize() >= 8 ? module.fileSize() - 8 : -1;
            long expectedOffset = header.headerSize();
            boolean headerUsable = header.headerSize() >= 32 && footerOffset >= header.headerSize();
            int sectionScan = boundedSize(module.sections().size(), limits.maxSections());
            List<PbcModule.Section> ordered = new ArrayList<>(module.sections().subList(0, sectionScan));
            ordered.sort(Comparator.comparingInt(PbcModule.Section::id));
            int previousId = -1;
            for (int sectionIndex = 0; sectionIndex < sectionScan; sectionIndex++) {
                PbcModule.Section section = module.sections().get(sectionIndex);
                if (section.id() <= previousId) {
                    report(PbcDiagnosticCodes.SECTION_INVALID, "Section directory is not strictly ordered",
                            NO_FUNCTION, section.offset());
                }
                previousId = section.id();
                if (byId.put(section.id(), section) != null) {
                    report(PbcDiagnosticCodes.SECTION_DUPLICATE, "Duplicate section identifier", NO_FUNCTION,
                            section.offset());
                }
                if (section.id() < 0 || section.id() > 0xFFFF || section.id() == 0
                        || (section.id() >= 0x0009 && section.id() <= 0x00FF) || !u32(section.offset())
                        || !u32(section.length()) || !u32(section.elementCount()) || !u32(section.crc32())) {
                    report(PbcDiagnosticCodes.SECTION_INVALID, "Invalid or reserved section field", NO_FUNCTION,
                            section.offset());
                }
                if (section.flags() != 1 && section.flags() != 2) {
                    report(PbcDiagnosticCodes.SECTION_INVALID, "Invalid section flags", NO_FUNCTION,
                            section.offset());
                }
                if (v2 && (section.id() == PbcModule.SECTION_SIGNATURES
                        || section.id() == PbcModule.SECTION_CALL_DESCRIPTORS)) {
                    if (section.flags() != 1) {
                        report(PbcDiagnosticCodes.SECTION_INVALID, "Required V2 section is not mandatory", NO_FUNCTION,
                                section.offset());
                    }
                } else if (section.id() == PbcModule.SECTION_OOP && oop && section.flags() == 1) {
                    if (section.elementCount() > limits.maxFunctions()) {
                        report(PbcDiagnosticCodes.COUNT_LIMIT, "Too many OOP class records", NO_FUNCTION,
                                section.offset());
                    }
                } else if (section.id() >= 0x0100) {
                    optionalExtensions++;
                    if (section.flags() != 2 || section.elementCount() != 0) {
                        report(PbcDiagnosticCodes.SECTION_UNSUPPORTED,
                                "Unknown section must be optional with zero element count", NO_FUNCTION,
                                section.offset());
                    }
                }
                if (section.length() < 0 || section.length() > limits.maxSectionSize() || section.offset() < 0
                        || section.elementCount() < 0) {
                    report(PbcDiagnosticCodes.SECTION_INVALID, "Invalid section length, offset, or count",
                            NO_FUNCTION, section.offset());
                }
                if (headerUsable) {
                    long end = saturatedAdd(section.offset(), section.length());
                    if (end < 0 || section.offset() < header.headerSize() || end > footerOffset) {
                        report(PbcDiagnosticCodes.SECTION_INVALID, "Section is outside the file bounds",
                                NO_FUNCTION, section.offset());
                    }
                }
            }
            if (headerUsable) {
                expectedOffset = header.headerSize();
                for (PbcModule.Section section : ordered) {
                    if (section.offset() < header.headerSize() || section.length() < 0) {
                        continue;
                    }
                    long end = saturatedAdd(section.offset(), section.length());
                    if (end < 0) {
                        expectedOffset = -1;
                        break;
                    }
                    if (section.offset() != expectedOffset) {
                        report(PbcDiagnosticCodes.SECTION_INVALID,
                                "Section payloads are not contiguous in canonical section order", NO_FUNCTION,
                                section.offset());
                    }
                    expectedOffset = end;
                }
            }
            if (optionalExtensions > limits.maxOptionalExtensionSections()) {
                report(PbcDiagnosticCodes.COUNT_LIMIT, "Too many optional extension sections", NO_FUNCTION, -1);
            }
            for (int id = 1; id <= 6; id++) {
                PbcModule.Section section = byId.get(id);
                if (section == null) {
                    report(PbcDiagnosticCodes.SECTION_MISSING, "Required PBC section is missing: " + id,
                            NO_FUNCTION, -1);
                } else if (section.flags() != 1) {
                    report(PbcDiagnosticCodes.SECTION_INVALID, "Required section is not mandatory", NO_FUNCTION,
                            section.offset());
                }
            }
            if (v2) {
                for (int id : new int[] {PbcModule.SECTION_SIGNATURES, PbcModule.SECTION_CALL_DESCRIPTORS}) {
                    PbcModule.Section section = byId.get(id);
                    if (section == null) {
                        report(PbcDiagnosticCodes.SECTION_MISSING, "Required V2 section is missing: " + id,
                                NO_FUNCTION, -1);
                    } else if (section.flags() != 1) {
                        report(PbcDiagnosticCodes.SECTION_INVALID, "Required V2 section is not mandatory", NO_FUNCTION,
                                section.offset());
                    }
                }
            }
            for (int id = 7; id <= 8; id++) {
                PbcModule.Section section = byId.get(id);
                if (section != null && (section.flags() != 2 || section.elementCount() != 0)) {
                    report(PbcDiagnosticCodes.SECTION_INVALID, "Invalid optional section metadata", NO_FUNCTION,
                            section.offset());
                }
            }
            if (headerUsable && expectedOffset != footerOffset) {
                report(PbcDiagnosticCodes.SECTION_INVALID, "Section payloads do not end at the footer",
                        NO_FUNCTION, expectedOffset);
            }
            for (int id = 1; id <= 6; id++) {
                PbcModule.Section section = byId.get(id);
                if (section != null) {
                    long expectedLength = expectedSectionLength(id);
                    if (expectedLength >= 0 && section.length() != expectedLength) {
                        report(PbcDiagnosticCodes.SECTION_INVALID,
                                "Section payload length does not match its decoded records", NO_FUNCTION,
                                section.offset());
                    }
                }
            }
            if (v2) {
                for (int id : new int[] {PbcModule.SECTION_SIGNATURES, PbcModule.SECTION_CALL_DESCRIPTORS}) {
                    PbcModule.Section section = byId.get(id);
                    if (section != null) {
                        long expectedLength = expectedSectionLength(id);
                        if (expectedLength >= 0 && section.length() != expectedLength) {
                            report(PbcDiagnosticCodes.SECTION_INVALID,
                                    "Section payload length does not match its decoded records", NO_FUNCTION,
                                    section.offset());
                        }
                    }
                }
                checkSectionCount(PbcModule.SECTION_SIGNATURES, module.signatures().size());
                checkSectionCount(PbcModule.SECTION_CALL_DESCRIPTORS, module.callDescriptors().size());
            }
            if (oop) {
                PbcModule.Section section = byId.get(PbcModule.SECTION_OOP);
                if (section != null && section.flags() == 1) {
                    long expectedLength = expectedSectionLength(PbcModule.SECTION_OOP);
                    if (expectedLength < 0 || section.length() != expectedLength) {
                        report(PbcDiagnosticCodes.SECTION_INVALID,
                                "OOP section payload length does not match its records", NO_FUNCTION, section.offset());
                    }
                    checkSectionCount(PbcModule.SECTION_OOP, module.classes().size());
                } else if (section != null && (!module.classes().isEmpty() || !module.members().isEmpty())) {
                    report(PbcDiagnosticCodes.SECTION_INVALID,
                            "OOP metadata requires a typed section", NO_FUNCTION, section.offset());
                }
            }
            checkSectionCount(1, module.constants().size());
            checkSectionCount(2, module.names().size());
            checkSectionCount(3, module.functions().size());
            checkSectionCount(4, module.moduleRequirements().size());
            checkSectionCount(5, module.exceptionRecords().size());
            PbcModule.Section instructionSection = byId.get(6);
            if (instructionSection != null && instructionSection.elementCount() != module.instructionCount()) {
                report(PbcDiagnosticCodes.METADATA_COUNT_MISMATCH,
                        "Instruction section count does not match the module declaration", NO_FUNCTION,
                        instructionSection.offset());
            }
        }

        private long expectedSectionLength(int id) {
            if (id == 1 && module.constants().size() > limits.maxConstants()
                    || id == 2 && module.names().size() > limits.maxNames()
                    || id == 3 && module.functions().size() > limits.maxFunctions()
                    || id == 4 && module.moduleRequirements().size() > limits.maxModules()
                    || id == 5 && module.exceptionRecords().size() > limits.maxExceptionRecords()) {
                return -1;
            }
            long total = 0;
            switch (id) {
                case 1 -> {
                    for (PbcModule.Constant constant : module.constants()) {
                        long size = constantRecordSize(constant);
                        if (size < 0 || (total = saturatedAdd(total, size)) < 0) {
                            return -1;
                        }
                    }
                }
                case 2 -> {
                    for (PbcModule.Text text : module.names()) {
                        if (text == null || (total = saturatedAdd(total, saturatedAdd(4, text.length()))) < 0) {
                            return -1;
                        }
                    }
                }
                case 3 -> {
                    for (PbcModule.Function function : module.functions()) {
                        long size = functionRecordSize(function);
                        if (size < 0 || (total = saturatedAdd(total, size)) < 0) {
                            return -1;
                        }
                    }
                }
                case 4 -> {
                    for (PbcModule.ModuleRequirement requirement : module.moduleRequirements()) {
                        if (requirement == null || requirement.capabilityCount() < 0) {
                            return -1;
                        }
                        long capabilities = saturatedMultiply(requirement.capabilityCount(), 4);
                        long recordSize = saturatedAdd(16, capabilities);
                        if (capabilities < 0 || recordSize < 0 || (total = saturatedAdd(total, recordSize)) < 0) {
                            return -1;
                        }
                    }
                }
                case 5 -> {
                    long size = saturatedMultiply(module.exceptionRecords().size(), 28);
                    if (size < 0) {
                        return -1;
                    }
                    total = size;
                }
                case 6 -> total = module.instructionStreamLength();
                case PbcModule.SECTION_SIGNATURES -> {
                    if (module.header().formatVersion() != PbcModule.FORMAT_V2) {
                        return -1;
                    }
                    for (PbcModule.FunctionSignature signature : module.signatures()) {
                        if (signature == null || signature.declaredParameterCount() < 0
                                || signature.positionalParameterCount() < 0) {
                            return -1;
                        }
                        long recordSize = 8;
                        if ((signature.signatureFlags() & PbcModule.SIGNATURE_EXTENDED) != 0) {
                            recordSize = saturatedAdd(recordSize,
                                    saturatedMultiply(signature.declaredParameterCount(), 2));
                        }
                        if (recordSize < 0 || (total = saturatedAdd(total, recordSize)) < 0) {
                            return -1;
                        }
                    }
                }
                case PbcModule.SECTION_CALL_DESCRIPTORS -> {
                    if (module.header().formatVersion() != PbcModule.FORMAT_V2) {
                        return -1;
                    }
                    for (PbcModule.CallDescriptor descriptor : module.callDescriptors()) {
                        if (descriptor == null || descriptor.keywordCount() < 0) {
                            return -1;
                        }
                        long recordSize = saturatedAdd(8, saturatedMultiply(descriptor.keywordCount(), 4));
                        if (recordSize < 0 || (total = saturatedAdd(total, recordSize)) < 0) {
                            return -1;
                        }
                    }
                }
                case PbcModule.SECTION_OOP -> {
                    if (module.header().languageVersion() != PbcModule.LANGUAGE_OOP) {
                        return -1;
                    }
                    total = 12;
                    total = saturatedAdd(total, saturatedMultiply(module.classes().size(), 32));
                    total = saturatedAdd(total, saturatedMultiply(module.members().size(), 24));
                    if (total < 0) {
                        return -1;
                    }
                }
                default -> {
                    return -1;
                }
            }
            return total;
        }

        private long constantRecordSize(PbcModule.Constant constant) {
            if (constant == null) {
                return -1;
            }
            return switch (constant.kind()) {
                case 0 -> 1;
                case 1 -> 2;
                case 2, 3 -> 9;
                case 4 -> constant.stringValue() == null ? -1
                        : saturatedAdd(5, constant.stringValue().length());
                default -> -1;
            };
        }

        private long functionRecordSize(PbcModule.Function function) {
            if (function == null || function.localCount() < 0 || function.cellCount() < 0
                    || function.freeCount() < 0 || function.globalCount() < 0 || function.builtinCount() < 0) {
                return -1;
            }
            long size = 60;
            long addition = saturatedMultiply(function.localCount(), 6);
            if (addition < 0 || (size = saturatedAdd(size, addition)) < 0) {
                return -1;
            }
            addition = saturatedMultiply(function.cellCount(), 4);
            if (addition < 0 || (size = saturatedAdd(size, addition)) < 0) {
                return -1;
            }
            addition = saturatedMultiply(function.freeCount(), 8);
            if (addition < 0 || (size = saturatedAdd(size, addition)) < 0) {
                return -1;
            }
            if (function.flags() == 1) {
                addition = saturatedMultiply(function.globalCount(), 6);
                if (addition < 0 || (size = saturatedAdd(size, addition)) < 0) {
                    return -1;
                }
                addition = saturatedMultiply(function.builtinCount(), 6);
                if (addition < 0 || (size = saturatedAdd(size, addition)) < 0) {
                    return -1;
                }
            }
            return size;
        }

        private boolean hasSection(int id) {
            int scan = boundedSize(module.sections().size(), limits.maxSections());
            for (int index = 0; index < scan; index++) {
                if (module.sections().get(index).id() == id) {
                    return true;
                }
            }
            return false;
        }

        private void checkSectionCount(int id, int actual) {
            int scan = boundedSize(module.sections().size(), limits.maxSections());
            for (int index = 0; index < scan; index++) {
                PbcModule.Section section = module.sections().get(index);
                if (section.id() == id && section.elementCount() != actual) {
                    report(PbcDiagnosticCodes.METADATA_COUNT_MISMATCH,
                            "Section element count does not match decoded metadata", NO_FUNCTION, section.offset());
                }
            }
        }

        private void validateConstantsAndNames() {
            if (module.constants().size() > limits.maxConstants()) {
                report(PbcDiagnosticCodes.CONSTANT_LIMIT, "Constant pool exceeds the configured limit",
                        NO_FUNCTION, -1);
            }
            if (module.names().size() > limits.maxNames()) {
                report(PbcDiagnosticCodes.NAME_LIMIT, "Name table exceeds the configured limit", NO_FUNCTION, -1);
            }
            int constantScan = boundedSize(module.constants().size(), limits.maxConstants());
            int nameScan = boundedSize(module.names().size(), limits.maxNames());
            nameValid = new boolean[nameScan];
            constantValid = new boolean[constantScan];
            PbcModule.Constant previousConstant = null;
            for (int index = 0; index < constantScan; index++) {
                PbcModule.Constant constant = module.constants().get(index);
                constantValid[index] = validateConstant(constant, index);
                if (constantValid[index] && previousConstant != null) {
                    int comparison = compareConstants(previousConstant, constant);
                    if (comparison == 0) {
                        report(PbcDiagnosticCodes.CONSTANT_DUPLICATE, "Duplicate constant-pool record", NO_FUNCTION,
                                index);
                    } else if (comparison > 0) {
                        report(PbcDiagnosticCodes.CONSTANT_ORDER_INVALID,
                                "Constant pool is not in canonical order", NO_FUNCTION, index);
                    }
                }
                if (constantValid[index]) {
                    previousConstant = constant;
                }
            }
            PbcModule.Text previousName = null;
            for (int index = 0; index < nameScan; index++) {
                PbcModule.Text text = module.names().get(index);
                TextInfo info = decodeText(text, limits.maxNameBytes(), true);
                decodedNames.add(info.value());
                nameValid[index] = info.valid();
                if (!info.valid()) {
                    report(PbcDiagnosticCodes.NAME_INVALID, "Invalid name-table UTF-8 or name value", NO_FUNCTION,
                            index);
                } else if (previousName != null) {
                    int comparison = compareUtf8(previousName, text);
                    if (comparison == 0) {
                        report(PbcDiagnosticCodes.NAME_DUPLICATE, "Duplicate name-table entry", NO_FUNCTION, index);
                    } else if (comparison > 0) {
                        report(PbcDiagnosticCodes.NAME_ORDER_INVALID, "Name table is not in canonical order",
                                NO_FUNCTION, index);
                    }
                }
                if (info.valid()) {
                    previousName = text;
                }
            }
        }

        private boolean validateConstant(PbcModule.Constant constant, int index) {
            if (constant == null) {
                report(PbcDiagnosticCodes.CONSTANT_INVALID, "Null constant-pool record", NO_FUNCTION, index);
                return false;
            }
            boolean valid = switch (constant.kind()) {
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
                        && decodeText(constant.stringValue(), limits.maxStringConstantBytes(), false).valid();
                default -> false;
            };
            if (!valid) {
                report(PbcDiagnosticCodes.CONSTANT_INVALID, "Invalid constant kind or kind-specific value",
                        NO_FUNCTION, index);
            }
            return valid;
        }

        private TextInfo decodeText(PbcModule.Text text, long maximumBytes, boolean name) {
            if (text == null || text.length() < 0 || text.length() > maximumBytes || (name && text.length() == 0)) {
                return new TextInfo(null, false);
            }
            byte[] bytes = text.utf8View();
            try {
                String value = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes))
                        .toString();
                if (!Arrays.equals(bytes, value.getBytes(StandardCharsets.UTF_8))) {
                    return new TextInfo(null, false);
                }
                for (int index = 0; index < value.length(); index++) {
                    char character = value.charAt(index);
                    if (name && character == 0) {
                        return new TextInfo(null, false);
                    }
                    if (Character.isHighSurrogate(character)) {
                        if (index + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(index + 1))) {
                            return new TextInfo(null, false);
                        }
                        index++;
                    } else if (Character.isLowSurrogate(character)) {
                        return new TextInfo(null, false);
                    }
                }
                return new TextInfo(value, true);
            } catch (CharacterCodingException exception) {
                return new TextInfo(null, false);
            }
        }

        private int compareConstants(PbcModule.Constant left, PbcModule.Constant right) {
            int comparison = Integer.compare(left.kind(), right.kind());
            if (comparison != 0) {
                return comparison;
            }
            return switch (left.kind()) {
                case 0 -> 0;
                case 1 -> Boolean.compare(left.booleanValue(), right.booleanValue());
                case 2 -> compareLongBytes(left.integerValue(), right.integerValue());
                case 3 -> compareLongBytes(left.floatBits(), right.floatBits());
                case 4 -> compareText(left.stringValue(), right.stringValue());
                default -> 0;
            };
        }

        private int compareLongBytes(long left, long right) {
            for (int shift = 56; shift >= 0; shift -= 8) {
                int comparison = Integer.compare((int) ((left >>> shift) & 0xFF),
                        (int) ((right >>> shift) & 0xFF));
                if (comparison != 0) {
                    return comparison;
                }
            }
            return 0;
        }

        private int compareText(PbcModule.Text left, PbcModule.Text right) {
            if (left == right) {
                return 0;
            }
            if (left == null) {
                return -1;
            }
            if (right == null) {
                return 1;
            }
            int leftLength = left.length();
            int rightLength = right.length();
            for (int shift = 24; shift >= 0; shift -= 8) {
                int comparison = Integer.compare((leftLength >>> shift) & 0xFF, (rightLength >>> shift) & 0xFF);
                if (comparison != 0) {
                    return comparison;
                }
            }
            byte[] leftBytes = left.utf8View();
            byte[] rightBytes = right.utf8View();
            int common = Math.min(leftBytes.length, rightBytes.length);
            for (int index = 0; index < common; index++) {
                int comparison = Integer.compare(leftBytes[index] & 0xFF, rightBytes[index] & 0xFF);
                if (comparison != 0) {
                    return comparison;
                }
            }
            return Integer.compare(leftBytes.length, rightBytes.length);
        }

        private void validateUnpackPatterns() {
            byte[] payload = module.optionalSectionPayloads().get(PbcModule.SECTION_UNPACK_PATTERNS);
            boolean sectionPresent = hasSection(PbcModule.SECTION_UNPACK_PATTERNS);
            if (sectionPresent != (payload != null)) {
                unpackPatternsValid = false;
                report(PbcDiagnosticCodes.SECTION_INVALID,
                        "Unpack pattern section metadata and payload do not match", NO_FUNCTION, -1);
                return;
            }
            if (payload == null) {
                return;
            }
            try {
                unpackPatterns = UnpackPattern.decode(payload);
            } catch (RuntimeException exception) {
                unpackPatternsValid = false;
                report(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID, "Invalid unpack pattern payload", NO_FUNCTION, -1);
                return;
            }
            if (unpackPatterns.size() > limits.maxInstructions()) {
                unpackPatternsValid = false;
                report(PbcDiagnosticCodes.COUNT_LIMIT, "Unpack pattern table exceeds the configured limit",
                        NO_FUNCTION, -1);
                return;
            }
            int size = unpackPatterns.size();
            int[] parents = new int[size];
            int[] states = new int[size];
            unpackLeafCounts = new int[size];
            Arrays.fill(unpackLeafCounts, -1);
            boolean valid = true;
            for (int patternIndex = 0; patternIndex < size; patternIndex++) {
                UnpackPattern pattern = unpackPatterns.get(patternIndex);
                if (pattern == null || pattern.elements().isEmpty()
                        || pattern.elements().size() > limits.maxCollectionItems()) {
                    report(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID, "Invalid unpack pattern element count",
                            NO_FUNCTION, patternIndex);
                    valid = false;
                    continue;
                }
                int stars = 0;
                for (UnpackPattern.Element element : pattern.elements()) {
                    if (element == null || element.kind() == null) {
                        report(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID, "Missing unpack pattern element",
                                NO_FUNCTION, patternIndex);
                        valid = false;
                        continue;
                    }
                    if (element.kind() == UnpackPattern.Kind.NAME) {
                        if (element.patternIndex() != UnpackPattern.NO_INDEX
                                || !indexValid(element.nameIndex(), module.names().size())
                                || nameValid == null || (int) element.nameIndex() >= nameValid.length
                                || !nameValid[(int) element.nameIndex()]) {
                            report(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID, "Invalid unpack target name reference",
                                    NO_FUNCTION, patternIndex);
                            valid = false;
                        }
                        if (element.starred()) {
                            stars++;
                        }
                    } else {
                        if (element.starred() || element.nameIndex() != UnpackPattern.NO_INDEX
                                || !indexValid(element.patternIndex(), size)) {
                            report(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID, "Invalid nested unpack pattern reference",
                                    NO_FUNCTION, patternIndex);
                            valid = false;
                        } else {
                            int child = (int) element.patternIndex();
                            parents[child]++;
                            if (parents[child] > 1) {
                                report(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID,
                                        "Nested unpack patterns must have a single parent", NO_FUNCTION, child);
                                valid = false;
                            }
                        }
                    }
                }
                if (stars > 1) {
                    report(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID,
                            "Multiple starred targets are not allowed in one unpack pattern", NO_FUNCTION, patternIndex);
                    valid = false;
                }
            }
            if (!valid) {
                unpackPatternsValid = false;
                return;
            }
            for (int patternIndex = 0; patternIndex < size; patternIndex++) {
                if (inspectUnpackPattern(patternIndex, states, 0) < 0) {
                    valid = false;
                }
            }
            unpackPatternsValid = valid;
        }

        private int inspectUnpackPattern(int patternIndex, int[] states, int depth) {
            if (states[patternIndex] == -1) {
                return -1;
            }
            if (states[patternIndex] == 1) {
                report(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID, "Cyclic unpack pattern reference",
                        NO_FUNCTION, patternIndex);
                states[patternIndex] = -1;
                return -1;
            }
            if (states[patternIndex] == 2) {
                return unpackLeafCounts[patternIndex];
            }
            if (depth > limits.maxFunctionParentDepth()) {
                report(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID, "Unpack pattern nesting exceeds the configured limit",
                        NO_FUNCTION, patternIndex);
                states[patternIndex] = -1;
                return -1;
            }
            states[patternIndex] = 1;
            long leaves = 0;
            for (UnpackPattern.Element element : unpackPatterns.get(patternIndex).elements()) {
                if (element.kind() == UnpackPattern.Kind.NAME) {
                    leaves++;
                } else {
                    int childLeaves = inspectUnpackPattern((int) element.patternIndex(), states, depth + 1);
                    if (childLeaves < 0) {
                        states[patternIndex] = -1;
                        return -1;
                    }
                    leaves += childLeaves;
                }
                if (leaves > limits.maxStack() || leaves > Integer.MAX_VALUE) {
                    report(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID,
                            "Unpack pattern exceeds the operand-stack limit", NO_FUNCTION, patternIndex);
                    states[patternIndex] = -1;
                    return -1;
                }
            }
            if (leaves < 1) {
                states[patternIndex] = -1;
                return -1;
            }
            states[patternIndex] = 2;
            unpackLeafCounts[patternIndex] = (int) leaves;
            return unpackLeafCounts[patternIndex];
        }

        private void validateV2Metadata() {
            boolean v2 = module.header().formatVersion() == PbcModule.FORMAT_V2;
            if (!v2) {
                if (!module.signatures().isEmpty() || !module.callDescriptors().isEmpty()) {
                    v2MetadataValid = false;
                    report(PbcDiagnosticCodes.SECTION_UNSUPPORTED,
                            "V1 modules cannot contain typed V2 metadata", NO_FUNCTION, -1);
                }
                return;
            }
            if (module.signatures().size() != module.functions().size()) {
                v2MetadataValid = false;
                report(PbcDiagnosticCodes.METADATA_COUNT_MISMATCH,
                        "V2 signature count must equal the function count", NO_FUNCTION, -1);
            }
            if (module.callDescriptors().size() > limits.maxInstructions()) {
                v2MetadataValid = false;
                report(PbcDiagnosticCodes.COUNT_LIMIT, "V2 call descriptor table exceeds the limit", NO_FUNCTION, -1);
            }
            int signatureScan = boundedSize(module.signatures().size(), limits.maxFunctions());
            for (int index = 0; index < signatureScan; index++) {
                PbcModule.FunctionSignature signature = module.signatures().get(index);
                PbcModule.Function function = index < module.functions().size() ? module.functions().get(index) : null;
                int functionId = index < functions.size() ? functions.get(index).id : index;
                long offset = function == null ? -1 : function.codeOffset();
                if (signature == null || function == null) {
                    invalidateV2(PbcDiagnosticCodes.SIGNATURE_INVALID, "Missing function signature record",
                            functionId, offset);
                    continue;
                }
                validateSignature(signature, function, functionId, offset);
            }
            int descriptorScan = boundedSize(module.callDescriptors().size(), limits.maxInstructions());
            for (int index = 0; index < descriptorScan; index++) {
                validateCallDescriptor(module.callDescriptors().get(index), index);
            }
            if (module.header().languageVersion() == PbcModule.FORMAT_V1) {
                for (PbcModule.FunctionSignature signature : module.signatures()) {
                    if (signature != null && signature.extended()) {
                        invalidateV2(PbcDiagnosticCodes.FEATURE_UNSUPPORTED,
                                "V1 language modules require non-extended signatures", NO_FUNCTION, -1);
                        break;
                    }
                }
            }
        }

        private void validateOopMetadata() {
            boolean oop = module.header().formatVersion() == PbcModule.FORMAT_V2
                    && module.header().languageVersion() == PbcModule.LANGUAGE_OOP;
            if (!oop) {
                if (!module.classes().isEmpty() || !module.members().isEmpty()) {
                    invalidateOop(PbcDiagnosticCodes.FEATURE_UNSUPPORTED,
                            "OOP metadata requires language version 0x0201", NO_FUNCTION, -1);
                }
                return;
            }
            classByFunction.clear();
            methodOwners.clear();
            if (module.classes().size() > limits.maxFunctions() || module.members().size() > limits.maxInstructions()) {
                invalidateOop(PbcDiagnosticCodes.COUNT_LIMIT, "OOP metadata exceeds the configured limits", NO_FUNCTION, -1);
                return;
            }
            int[] depths = new int[module.classes().size()];
            int[] flattenedFields = new int[module.classes().size()];
            int expectedMember = 0;
            Set<Integer> classFunctions = new HashSet<>();
            Set<Integer> methodFunctions = new HashSet<>();
            for (int classId = 0; classId < module.classes().size(); classId++) {
                PbcModule.ClassRecord classRecord = module.classes().get(classId);
                if (classRecord == null) {
                    invalidateOop(PbcDiagnosticCodes.SECTION_INVALID, "Missing class record", NO_FUNCTION, classId);
                    continue;
                }
                long functionId = classRecord.classFunctionId();
                long reserved = classRecord.reserved();
                boolean reservedValid = reserved >= 0 && reserved <= module.names().size();
                boolean crossModuleBase = reserved > 0;
                boolean validBase;
                if (!reservedValid) {
                    validBase = false;
                } else if (crossModuleBase) {
                    validBase = classRecord.baseClassId() >= 0
                            && classRecord.baseClassId() < module.moduleRequirements().size()
                            && indexValid(reserved - 1, module.names().size());
                } else {
                    validBase = classRecord.baseClassId() == PbcModule.NO_CLASS
                            || (classRecord.baseClassId() >= 0
                                    && classRecord.baseClassId() < classId);
                }
                boolean valid = reservedValid
                        && indexValid(classRecord.nameIndex(), module.names().size())
                        && functionId > 0 && functionId < module.functions().size()
                        && classRecord.firstMemberIndex() == expectedMember
                        && classRecord.memberCount() >= 0
                        && classRecord.firstMemberIndex() + classRecord.memberCount() <= module.members().size()
                        && classRecord.fieldCount() >= 0 && classRecord.fieldCount() <= limits.maxSlots()
                        && classRecord.classAttributeCount() >= 0 && classRecord.classAttributeCount() <= limits.maxSlots()
                        && validBase;
                if (!valid) {
                    invalidateOop(PbcDiagnosticCodes.SECTION_INVALID, "Invalid class record or member range", classId,
                            classRecord.classFunctionId());
                    continue;
                }
                PbcModule.Function classFunction = module.functions().get((int) functionId);
                if (classFunction.flags() != 0 || classFunction.parameterCount() != 0
                        || !classFunctions.add((int) functionId)) {
                    invalidateOop(PbcDiagnosticCodes.FUNCTION_METADATA_INVALID,
                            "Class body must be a unique non-module zero-parameter function", classId, functionId);
                }
                classByFunction.put((int) functionId, classId);
                int depth = 1;
                int fields = 0;
                if (classRecord.baseClassId() == PbcModule.NO_CLASS) {
                    fields = Math.toIntExact(classRecord.fieldCount());
                } else if (crossModuleBase) {
                    depth = 1;
                    fields = Math.toIntExact(classRecord.fieldCount());
                } else {
                    int base = boundedInt(classRecord.baseClassId());
                    if (base < 0 || base >= classId) {
                        invalidateOop(PbcDiagnosticCodes.REFERENCE_INVALID,
                                "Class base must be an earlier class", classId, classRecord.baseClassId());
                    } else {
                        depth = depths[base] + 1;
                        fields = flattenedFields[base] + Math.toIntExact(classRecord.fieldCount());
                    }
                }
                depths[classId] = depth;
                flattenedFields[classId] = fields;
                if (depth > limits.maxFunctionParentDepth() || fields > limits.maxSlots()) {
                    invalidateOop(PbcDiagnosticCodes.RESOURCE_LIMIT, "Inheritance or field layout exceeds limits",
                            classId, classRecord.classFunctionId());
                }
                int localFields = 0;
                int localAttributes = 0;
                Map<String, Integer> memberKinds = new HashMap<>();
                Map<String, Integer> memberVisibilities = new HashMap<>();
                Set<String> completedProperties = new HashSet<>();
                for (long memberId = classRecord.firstMemberIndex();
                        memberId < classRecord.firstMemberIndex() + classRecord.memberCount(); memberId++) {
                    PbcModule.MemberRecord member = module.members().get(Math.toIntExact(memberId));
                    if (member == null) {
                        invalidateOop(PbcDiagnosticCodes.SECTION_INVALID, "Missing class member record", classId, memberId);
                        continue;
                    }
                    boolean memberValid = member.reserved() == 0 && member.visibility() >= 0 && member.visibility() <= 2
                            && member.kind() >= PbcModule.MEMBER_FIELD && member.kind() <= PbcModule.MEMBER_PROPERTY_SETTER
                            && indexValid(member.nameIndex(), module.names().size());
                    if (!memberValid) {
                        invalidateOop(PbcDiagnosticCodes.SECTION_INVALID, "Invalid class member record", classId, memberId);
                        continue;
                    }
                    String name = decodedName(member.nameIndex());
                    int previousKind = memberKinds.getOrDefault(name, -1);
                    boolean propertyPair = !completedProperties.contains(name)
                            && memberVisibilities.getOrDefault(name, -1) == member.visibility()
                            && (previousKind == PbcModule.MEMBER_PROPERTY_GETTER
                            && member.kind() == PbcModule.MEMBER_PROPERTY_SETTER
                            || previousKind == PbcModule.MEMBER_PROPERTY_SETTER
                            && member.kind() == PbcModule.MEMBER_PROPERTY_GETTER);
                    if (previousKind >= 0 && !propertyPair) {
                        invalidateOop(PbcDiagnosticCodes.SECTION_INVALID, "Duplicate class member name: " + name,
                                classId, memberId);
                    }
                    if (propertyPair) {
                        completedProperties.add(name);
                    }
                    memberKinds.put(name, member.kind());
                    memberVisibilities.put(name, member.visibility());
                    switch (member.kind()) {
                        case PbcModule.MEMBER_FIELD -> {
                            if (member.functionId() != PbcModule.NO_FUNCTION || member.slotIndex() != localFields) {
                                invalidateOop(PbcDiagnosticCodes.SLOT_INVALID, "Invalid field sentinel or slot", classId,
                                        memberId);
                            }
                            localFields++;
                        }
                        case PbcModule.MEMBER_CLASS_ATTRIBUTE -> {
                            if (member.functionId() != PbcModule.NO_FUNCTION || member.slotIndex() != localAttributes) {
                                invalidateOop(PbcDiagnosticCodes.SLOT_INVALID, "Invalid class-attribute sentinel or slot",
                                        classId, memberId);
                            }
                            localAttributes++;
                        }
                        case PbcModule.MEMBER_INSTANCE_METHOD, PbcModule.MEMBER_STATIC_METHOD,
                                PbcModule.MEMBER_PROPERTY_GETTER, PbcModule.MEMBER_PROPERTY_SETTER -> {
                            if (member.functionId() <= 0 || member.functionId() >= module.functions().size()
                                    || member.slotIndex() != PbcModule.NO_SLOT || !methodFunctions.add(Math.toIntExact(member.functionId()))) {
                                invalidateOop(PbcDiagnosticCodes.FUNCTION_INVALID,
                                        "Invalid or shared class method function", classId, memberId);
                            } else {
                                validateMethodMember(classId, Math.toIntExact(memberId), member);
                            }
                        }
                        default -> invalidateOop(PbcDiagnosticCodes.SECTION_INVALID, "Invalid member kind", classId, memberId);
                    }
                }
                if (localFields != classRecord.fieldCount() || localAttributes != classRecord.classAttributeCount()) {
                    invalidateOop(PbcDiagnosticCodes.METADATA_COUNT_MISMATCH,
                            "Class field or attribute counts do not match member records", classId,
                            classRecord.classFunctionId());
                }
                expectedMember += Math.toIntExact(classRecord.memberCount());
                if (fields > 0 && !hasConstructor(classId)) {
                    invalidateOop(PbcDiagnosticCodes.FUNCTION_INVALID,
                            "Class with fields has no __init__ in its inheritance chain", classId,
                            classRecord.classFunctionId());
                }
                validateClassBody(classId, classRecord);
            }
            if (expectedMember != module.members().size()) {
                invalidateOop(PbcDiagnosticCodes.METADATA_COUNT_MISMATCH,
                        "Class member ranges do not cover the member table", NO_FUNCTION, -1);
            }
            boolean typedSection = false;
            for (PbcModule.Section section : module.sections()) {
                if (section.id() == PbcModule.SECTION_OOP && section.flags() == 1) {
                    typedSection = true;
                }
            }
            boolean usesOop = instructions.stream().anyMatch(instruction -> instruction.opcode().isOop());
            if ((usesOop || !module.classes().isEmpty()) && !typedSection) {
                invalidateOop(PbcDiagnosticCodes.SECTION_MISSING, "OOP instructions require typed section 0x0102",
                        NO_FUNCTION, -1);
            }
            validateInheritedFieldNames();
        }

        private void validateMethodMember(int classId, int memberId, PbcModule.MemberRecord member) {
            int functionId = Math.toIntExact(member.functionId());
            PbcModule.Function function = module.functions().get(functionId);
            PbcModule.ClassRecord classRecord = module.classes().get(classId);
            if (classRecord == null || function.parentFunctionId() != classRecord.classFunctionId()) {
                invalidateOop(PbcDiagnosticCodes.FUNCTION_INVALID,
                        "Class method must be directly owned by its synthetic class body", functionId,
                        function.codeOffset());
            }
            String name = decodedName(member.nameIndex());
            boolean instance = member.kind() == PbcModule.MEMBER_INSTANCE_METHOD
                    || member.kind() == PbcModule.MEMBER_PROPERTY_GETTER
                    || member.kind() == PbcModule.MEMBER_PROPERTY_SETTER;
            int parameters = function.parameterCount();
            PbcModule.FunctionSignature signature = functionId < module.signatures().size()
                    ? module.signatures().get(functionId) : null;
            int declared = signature != null && signature.extended() ? signature.declaredParameterCount() : parameters;
            boolean self = parameters > 0 && function.localSlots().size() > 0
                    && "self".equals(decodedName(function.localSlots().get(0).nameIndex()));
            if (instance && !self || !instance && declared > 0 && function.localSlots().size() > 0
                    && "self".equals(decodedName(function.localSlots().get(0).nameIndex()))) {
                invalidateOop(PbcDiagnosticCodes.SIGNATURE_INVALID,
                        "Instance methods require explicit self; static methods do not", functionId,
                        function.codeOffset());
            }
            if (member.kind() == PbcModule.MEMBER_PROPERTY_GETTER && (declared != 1 || parameters != 1)
                    || member.kind() == PbcModule.MEMBER_PROPERTY_SETTER && (declared != 2 || parameters != 2)
                    || (member.kind() == PbcModule.MEMBER_PROPERTY_GETTER
                    || member.kind() == PbcModule.MEMBER_PROPERTY_SETTER)
                    && (signature == null || signature.defaultCount() != 0 || hasVariadicParameters(signature))) {
                invalidateOop(PbcDiagnosticCodes.SIGNATURE_INVALID, "Invalid property accessor signature", functionId,
                        function.codeOffset());
            }
            if (member.kind() == PbcModule.MEMBER_PROPERTY_SETTER && declared == 2
                    && function.localSlots().size() > 1
                    && !"value".equals(decodedName(function.localSlots().get(1).nameIndex()))) {
                invalidateOop(PbcDiagnosticCodes.SIGNATURE_INVALID, "Property setter second parameter must be value",
                        functionId, function.codeOffset());
            }
            if (name.equals("__init__") && (member.kind() != PbcModule.MEMBER_INSTANCE_METHOD
                    || member.visibility() != 0 || generatorFunctions.contains(functionId))) {
                invalidateOop(PbcDiagnosticCodes.FUNCTION_METADATA_INVALID,
                        "__init__ must be a public non-generator instance method", functionId, function.codeOffset());
            }
            if ((member.kind() == PbcModule.MEMBER_PROPERTY_GETTER
                    || member.kind() == PbcModule.MEMBER_PROPERTY_SETTER) && generatorFunctions.contains(functionId)) {
                invalidateOop(PbcDiagnosticCodes.FUNCTION_METADATA_INVALID,
                        "Property accessors cannot be generators", functionId, function.codeOffset());
            }
            if (name.equals("__eq__")) {
                if (member.kind() != PbcModule.MEMBER_INSTANCE_METHOD || member.visibility() != 0
                        || declared != 2 || parameters != 2
                        || signature == null || signature.defaultCount() != 0 || hasVariadicParameters(signature)) {
                    invalidateOop(PbcDiagnosticCodes.SIGNATURE_INVALID,
                            "__eq__ must be public (self, other) without defaults or variadics", functionId,
                            function.codeOffset());
                }
            }
            methodOwners.put(functionId, classId);
        }

        private boolean hasVariadicParameters(PbcModule.FunctionSignature signature) {
            for (int flags : signature.parameterFlags()) {
                if ((flags & (PbcModule.PARAM_VARIADIC_POSITIONAL | PbcModule.PARAM_VARIADIC_KEYWORD)) != 0) {
                    return true;
                }
            }
            return false;
        }

        private boolean hasConstructor(int classId) {
            Set<Integer> visited = new HashSet<>();
            int current = classId;
            int traversed = 0;
            while (current >= 0 && current < module.classes().size() && visited.add(current)
                    && traversed++ <= limits.maxFunctionParentDepth()) {
                PbcModule.ClassRecord classRecord = module.classes().get(current);
                if (classRecord == null) {
                    return false;
                }
                for (long memberId = classRecord.firstMemberIndex();
                        memberId < classRecord.firstMemberIndex() + classRecord.memberCount(); memberId++) {
                    if (memberId < 0 || memberId >= module.members().size()) {
                        return false;
                    }
                    PbcModule.MemberRecord member = module.members().get(Math.toIntExact(memberId));
                    if (member != null && member.kind() == PbcModule.MEMBER_INSTANCE_METHOD
                            && "__init__".equals(decodedName(member.nameIndex()))) {
                        return true;
                    }
                }
                if (classRecord.baseClassId() == PbcModule.NO_CLASS || classRecord.reserved() > 0) {
                    break;
                }
                current = boundedInt(classRecord.baseClassId());
            }
            return false;
        }

        private void validateClassBody(int classId, PbcModule.ClassRecord classRecord) {
            List<PbcInstruction> body = new ArrayList<>();
            for (PbcInstruction instruction : instructions) {
                if (instruction.functionId() == classRecord.classFunctionId()) {
                    body.add(instruction);
                }
            }
            if (body.isEmpty() || body.get(0).opcode() != PbcOpcode.BUILD_CLASS
                    || body.get(0).operand() != classId || body.get(body.size() - 1).opcode() != PbcOpcode.RETURN
                    || body.size() < 3 || body.get(body.size() - 2).opcode() != PbcOpcode.LOAD_CLASS) {
                invalidateOop(PbcDiagnosticCodes.CFG_INVALID,
                        "Class body must build, return its class, and use the verified frame contract", classId,
                        classRecord.classFunctionId());
            }
            for (int index = 0; index < body.size(); index++) {
                PbcInstruction instruction = body.get(index);
                if (instruction.opcode() == PbcOpcode.YIELD_VALUE || instruction.opcode() == PbcOpcode.YIELD
                        || instruction.opcode() == PbcOpcode.BUILD_CLASS && index != 0
                        || instruction.opcode() == PbcOpcode.LOAD_CLASS && index != body.size() - 2
                        || instruction.opcode() == PbcOpcode.RETURN && index != body.size() - 1) {
                    invalidateOop(PbcDiagnosticCodes.FUNCTION_METADATA_INVALID,
                            "Invalid instruction in synthetic class body", classId, instruction.offset());
                }
            }
        }

        private void validateInheritedFieldNames() {
            for (int classId = 0; classId < module.classes().size(); classId++) {
                PbcModule.ClassRecord classRecord = module.classes().get(classId);
                if (classRecord == null || classRecord.baseClassId() == PbcModule.NO_CLASS
                        || classRecord.reserved() > 0) {
                    continue;
                }
                int base = boundedInt(classRecord.baseClassId());
                if (base < 0 || base >= classId) {
                    continue;
                }
                Set<String> baseFields = new HashSet<>();
                collectFieldNames(base, baseFields);
                for (long memberId = classRecord.firstMemberIndex();
                        memberId < classRecord.firstMemberIndex() + classRecord.memberCount(); memberId++) {
                    PbcModule.MemberRecord member = module.members().get(Math.toIntExact(memberId));
                    if (member != null && member.kind() == PbcModule.MEMBER_FIELD && member.visibility() != 2
                            && !baseFields.add(decodedName(member.nameIndex()))) {
                        invalidateOop(PbcDiagnosticCodes.SLOT_INVALID,
                                "Public or protected field name is ambiguous across inheritance", classId, memberId);
                    }
                }
            }
        }

        private void collectFieldNames(int classId, Set<String> names) {
            Set<Integer> visited = new HashSet<>();
            int current = classId;
            int traversed = 0;
            while (current >= 0 && current < module.classes().size() && visited.add(current)
                    && traversed++ <= limits.maxFunctionParentDepth()) {
                PbcModule.ClassRecord classRecord = module.classes().get(current);
                if (classRecord == null) {
                    return;
                }
                for (long memberId = classRecord.firstMemberIndex();
                        memberId < classRecord.firstMemberIndex() + classRecord.memberCount(); memberId++) {
                    if (memberId < 0 || memberId >= module.members().size()) {
                        return;
                    }
                    PbcModule.MemberRecord member = module.members().get(Math.toIntExact(memberId));
                    if (member != null && member.kind() == PbcModule.MEMBER_FIELD && member.visibility() != 2) {
                        names.add(decodedName(member.nameIndex()));
                    }
                }
                if (classRecord.baseClassId() == PbcModule.NO_CLASS || classRecord.reserved() > 0) {
                    return;
                }
                current = boundedInt(classRecord.baseClassId());
            }
        }

        private void invalidateOop(String code, String message, int functionId, long offset) {
            v2MetadataValid = false;
            report(code, message, functionId, offset);
        }

        private void validateSignature(PbcModule.FunctionSignature signature, PbcModule.Function function,
                                       int functionId, long offset) {
            int flags = signature.signatureFlags();
            int declared = signature.declaredParameterCount();
            int positional = signature.positionalParameterCount();
            boolean valid = true;
            if ((flags & ~PbcModule.SIGNATURE_EXTENDED) != 0 || signature.reserved() != 0
                    || declared < 0 || positional < 0 || declared > limits.maxParameters()
                    || positional > limits.maxParameters() || declared < positional
                    || positional != function.parameterCount() || declared > function.localCount()
                    || declared > function.localSlots().size()) {
                valid = false;
            }
            if (functionId == 0 && (signature.extended() || declared != 0 || positional != 0)) {
                valid = false;
            }
            if (!signature.extended()) {
                if (declared != positional || !signature.parameterFlags().isEmpty()) {
                    valid = false;
                }
            } else {
                if (signature.parameterFlags().size() != declared) {
                    valid = false;
                } else {
                    valid &= validateParameterFlags(signature.parameterFlags(), declared, positional);
                }
            }
            if (!valid) {
                invalidateV2(PbcDiagnosticCodes.SIGNATURE_INVALID,
                        "Invalid function signature counts, flags, or parameter ordering", functionId, offset);
            }
        }

        private boolean validateParameterFlags(List<Integer> parameterFlags, int declared, int positional) {
            boolean valid = true;
            int variadicPositional = -1;
            int variadicKeyword = -1;
            boolean defaultSeen = false;
            for (int index = 0; index < declared; index++) {
                Integer boxed = parameterFlags.get(index);
                if (boxed == null || (boxed & ~0x001FL) != 0) {
                    valid = false;
                    continue;
                }
                int flags = boxed;
                boolean positionalOnly = (flags & PbcModule.PARAM_POSITIONAL_ONLY) != 0;
                boolean hasDefault = (flags & PbcModule.PARAM_HAS_DEFAULT) != 0;
                boolean variadicPos = (flags & PbcModule.PARAM_VARIADIC_POSITIONAL) != 0;
                boolean variadicKeywordFlag = (flags & PbcModule.PARAM_VARIADIC_KEYWORD) != 0;
                boolean keywordOnly = (flags & PbcModule.PARAM_KEYWORD_ONLY) != 0;
                if (positionalOnly && keywordOnly || variadicPos && variadicKeywordFlag) {
                    valid = false;
                }
                if (variadicPos) {
                    if (variadicPositional >= 0 || index != positional - 1 || positionalOnly || hasDefault
                            || keywordOnly || index >= positional) {
                        valid = false;
                    }
                    variadicPositional = index;
                }
                if (variadicKeywordFlag) {
                    if (variadicKeyword >= 0 || index != declared - 1 || declared <= positional || positionalOnly
                            || hasDefault || variadicPos || keywordOnly) {
                        valid = false;
                    }
                    variadicKeyword = index;
                }
                if (index < positional) {
                    if (keywordOnly || variadicKeywordFlag) {
                        valid = false;
                    }
                    if (!variadicPos) {
                        if (defaultSeen && !hasDefault) {
                            valid = false;
                        }
                        if (hasDefault) {
                            defaultSeen = true;
                        }
                    }
                } else {
                    if (positionalOnly || variadicPos || !keywordOnly && !variadicKeywordFlag) {
                        valid = false;
                    }
                }
                if (hasDefault && (variadicPos || variadicKeywordFlag)) {
                    valid = false;
                }
            }
            return valid;
        }

        private void validateCallDescriptor(PbcModule.CallDescriptor descriptor, int index) {
            if (descriptor == null) {
                invalidateV2(PbcDiagnosticCodes.CALL_DESCRIPTOR_INVALID, "Missing call descriptor", NO_FUNCTION, index);
                return;
            }
            boolean valid = (descriptor.flags() & ~0x0003) == 0 && descriptor.reserved() == 0
                    && descriptor.positionalCount() >= 0 && descriptor.keywordCount() >= 0
                    && descriptor.positionalCount() <= limits.maxCallArguments()
                    && descriptor.keywordCount() <= limits.maxCallArguments()
                    && descriptor.keywordCount() <= limits.maxParameters()
                    && descriptor.keywordNameIndexes().size() == descriptor.keywordCount();
            long argumentSlots = (long) descriptor.positionalCount() + descriptor.keywordCount()
                    + (descriptor.expandPositional() ? 1 : 0) + (descriptor.expandKeyword() ? 1 : 0);
            if (argumentSlots > limits.maxCallArguments()) {
                valid = false;
            }
            Set<Long> names = new HashSet<>();
            int scan = boundedSize(descriptor.keywordNameIndexes().size(), limits.maxParameters());
            for (int keyword = 0; keyword < scan; keyword++) {
                Long nameIndex = descriptor.keywordNameIndexes().get(keyword);
                if (nameIndex == null || !indexValid(nameIndex, module.names().size())
                        || decodedName(nameIndex) == null || !names.add(nameIndex)) {
                    valid = false;
                }
            }
            if (!valid) {
                invalidateV2(PbcDiagnosticCodes.CALL_DESCRIPTOR_INVALID,
                        "Invalid call descriptor flags, counts, or keyword references", NO_FUNCTION, index);
            }
        }

        private void invalidateV2(String code, String message, int functionId, long offset) {
            v2MetadataValid = false;
            report(code, message, functionId, offset);
        }

        private void validateFunctions() {
            if (module.functions().isEmpty()) {
                report(PbcDiagnosticCodes.FUNCTION_INVALID, "PBC module has no module function", NO_FUNCTION, -1);
                allFunctionsMetadataValid = false;
                return;
            }
            if (module.functions().size() > limits.maxFunctions()) {
                report(PbcDiagnosticCodes.FUNCTION_COUNT_LIMIT, "Function table exceeds the configured limit",
                        NO_FUNCTION, -1);
                allFunctionsMetadataValid = false;
            }
            int scan = boundedSize(module.functions().size(), limits.maxFunctions());
            long expectedCodeOffset = 0;
            for (int index = 0; index < scan; index++) {
                PbcModule.Function function = module.functions().get(index);
                FunctionInfo info = new FunctionInfo(function, index);
                functions.add(info);
                validateFunction(info);
                if (!info.metadataValid) {
                    allFunctionsMetadataValid = false;
                }
                if (!info.rangeValid) {
                    allRangesValid = false;
                } else {
                    if (function.codeOffset() != expectedCodeOffset) {
                        info.rangeValid = false;
                        allRangesValid = false;
                        report(PbcDiagnosticCodes.FUNCTION_RANGE_INVALID,
                                "Function code ranges are not contiguous in function-ID order", index,
                                function.codeOffset());
                    } else {
                        long end = saturatedAdd(expectedCodeOffset, function.codeLength());
                        if (end < 0) {
                            info.rangeValid = false;
                            allRangesValid = false;
                            report(PbcDiagnosticCodes.FUNCTION_RANGE_INVALID, "Function code range overflows",
                                    index, function.codeOffset());
                        } else {
                            expectedCodeOffset = end;
                        }
                    }
                }
            }
            if (scan == module.functions().size() && expectedCodeOffset != module.instructionStreamLength()) {
                report(PbcDiagnosticCodes.FUNCTION_RANGE_INVALID,
                        "Function code ranges do not cover the instruction stream", NO_FUNCTION,
                        expectedCodeOffset);
                allRangesValid = false;
            }
            for (FunctionInfo info : functions) {
                int depth = 0;
                int current = info.id;
                while (current > 0) {
                    int parent = captureParentFunction(current);
                    if (parent < 0) {
                        break;
                    }
                    depth++;
                    if (depth > limits.maxFunctionParentDepth()) {
                        invalidate(info, PbcDiagnosticCodes.CAPTURE_INVALID,
                                "Function parent chain exceeds the configured depth limit");
                        break;
                    }
                    current = parent;
                }
            }
        }

        private void validateFunction(FunctionInfo info) {
            PbcModule.Function function = info.function;
            int id = info.id;
            long offset = function.codeOffset();
            if ((function.flags() & ~3) != 0 || function.reserved() != 0 || function.reserved2() != 0) {
                invalidate(info, PbcDiagnosticCodes.FUNCTION_METADATA_INVALID, "Invalid function flags or reserved field");
            }
            if (id == 0) {
                if (function.flags() != 1 || function.parentFunctionId() != 0xFFFF || function.parameterCount() != 0
                        || function.localCount() != 0 || function.cellCount() != 0 || function.freeCount() != 0
                        || function.recursionLimit() != 0 || function.nameIndex() != NO_NAME) {
                    invalidate(info, PbcDiagnosticCodes.FUNCTION_INVALID, "Invalid module function metadata");
                }
            } else {
                if ((function.flags() != 0 && function.flags() != 2) || function.parentFunctionId() < 0
                        || function.parentFunctionId() >= id || function.parentFunctionId() == 0xFFFF
                        || !indexValid(function.nameIndex(), module.names().size())
                        || function.recursionLimit() < 1 || function.recursionLimit() > limits.maxRecursionDeclaration()
                        || function.recursionLimit() > limits.maxCallDepth()) {
                    invalidate(info, PbcDiagnosticCodes.FUNCTION_INVALID, "Invalid nested function metadata");
                }
                if (function.globalCount() != 0 || function.builtinCount() != 0
                        || !function.globalSlots().isEmpty() || !function.builtinSlots().isEmpty()) {
                    invalidate(info, PbcDiagnosticCodes.FUNCTION_METADATA_INVALID,
                            "Non-module function contains global or built-in descriptors");
                }
            }
            if ((function.flags() & 2) != 0 && (module.header().formatVersion() != PbcModule.FORMAT_V2
                    || module.header().languageVersion() != PbcModule.FORMAT_V2
                    && module.header().languageVersion() != PbcModule.LANGUAGE_OOP)) {
                invalidate(info, PbcDiagnosticCodes.FUNCTION_METADATA_INVALID,
                        "Async functions require PBC V2 language semantics");
            }
            if (id == 0 && (!function.localSlots().isEmpty() || !function.cellSlots().isEmpty()
                    || !function.freeVariables().isEmpty() || function.parameterCount() != 0)) {
                invalidate(info, PbcDiagnosticCodes.FUNCTION_METADATA_INVALID,
                        "Module function contains local or capture slots");
            }
            if (!u32(function.codeOffset()) || !u32(function.codeLength()) || function.codeLength() <= 0
                    || function.codeLength() > limits.maxFunctionCodeSize()
                    || saturatedAdd(function.codeOffset(), function.codeLength()) < 0
                    || saturatedAdd(function.codeOffset(), function.codeLength()) > module.instructionStreamLength()) {
                info.rangeValid = false;
                report(PbcDiagnosticCodes.FUNCTION_RANGE_INVALID, "Invalid function code range", id, offset);
            }
            if (function.maxStack() < 0 || function.maxStack() > limits.maxStack()) {
                invalidate(info, PbcDiagnosticCodes.STACK_LIMIT, "Declared maximum stack exceeds the limit", id,
                        offset);
            }
            validateFunctionCounts(info);
            validateLocalSlots(info);
            validateFreeDescriptors(info);
            if (id == 0) {
                validateGlobalAndBuiltinSlots(info);
            }
            validateFunctionExceptionReference(info);
        }

        private void validateFunctionCounts(FunctionInfo info) {
            PbcModule.Function function = info.function;
            if (function.localCount() != function.localSlots().size()
                    || function.cellCount() != function.cellSlots().size()
                    || function.freeCount() != function.freeVariables().size()
                    || function.globalCount() != function.globalSlots().size()
                    || function.builtinCount() != function.builtinSlots().size()) {
                invalidate(info, PbcDiagnosticCodes.FUNCTION_METADATA_INVALID,
                        "Function count does not match descriptor list size");
            }
            if (function.localCount() < 0 || function.localCount() > limits.maxSlots()
                    || function.cellCount() < 0 || function.cellCount() > limits.maxSlots()
                    || function.freeCount() < 0 || function.freeCount() > limits.maxSlots()
                    || function.globalCount() < 0 || function.globalCount() > limits.maxSlots()
                    || function.builtinCount() < 0 || function.builtinCount() > limits.maxSlots()) {
                invalidate(info, PbcDiagnosticCodes.COUNT_LIMIT, "Function descriptor count exceeds the limit",
                        info.id, function.codeOffset());
            }
            if (function.parameterCount() < 0 || function.parameterCount() > limits.maxParameters()
                    || function.parameterCount() > function.localCount()) {
                invalidate(info, PbcDiagnosticCodes.FUNCTION_METADATA_INVALID, "Invalid parameter count", info.id,
                        function.codeOffset());
            }
            if (function.exceptionCount() < 0 || function.exceptionCount() > limits.maxExceptionRecords()) {
                invalidate(info, PbcDiagnosticCodes.COUNT_LIMIT, "Too many exception records for function", info.id,
                        function.codeOffset());
            }
        }

        private void validateLocalSlots(FunctionInfo info) {
            PbcModule.Function function = info.function;
            int scan = boundedSize(function.localSlots().size(), limits.maxSlots());
            boolean[] cellBacked = new boolean[scan];
            int[] cellForLocal = new int[scan];
            Arrays.fill(cellForLocal, -1);
            Set<Long> names = new HashSet<>();
            int parameterCount = Math.max(0, Math.min(function.parameterCount(), scan));
            for (int index = 0; index < scan; index++) {
                PbcModule.LocalSlot slot = function.localSlots().get(index);
                if (slot == null || !indexValid(slot.nameIndex(), module.names().size())
                        || (slot.flags() & ~3) != 0 || !names.add(slot.nameIndex())) {
                    invalidate(info, PbcDiagnosticCodes.SLOT_INVALID, "Invalid or duplicate local descriptor", info.id,
                            function.codeOffset());
                    continue;
                }
                boolean parameter = (slot.flags() & 1) != 0;
                if (parameter != (index < parameterCount)) {
                    invalidate(info, PbcDiagnosticCodes.SLOT_INVALID, "Parameter flag does not match slot order",
                            info.id, function.codeOffset());
                }
                cellBacked[index] = (slot.flags() & 2) != 0;
            }
            int cellScan = boundedSize(function.cellSlots().size(), limits.maxSlots());
            int previousLocal = -1;
            for (int index = 0; index < cellScan; index++) {
                PbcModule.CellSlot cell = function.cellSlots().get(index);
                if (cell == null || cell.reserved() != 0 || cell.localSlot() < 0 || cell.localSlot() >= scan
                        || !cellBacked[cell.localSlot()] || cellForLocal[cell.localSlot()] != -1
                        || cell.localSlot() <= previousLocal) {
                    invalidate(info, PbcDiagnosticCodes.SLOT_INVALID, "Invalid cell descriptor or cell mapping",
                            info.id, function.codeOffset());
                    continue;
                }
                cellForLocal[cell.localSlot()] = index;
                previousLocal = cell.localSlot();
            }
            for (int index = 0; index < scan; index++) {
                if (cellBacked[index] != (cellForLocal[index] >= 0)) {
                    invalidate(info, PbcDiagnosticCodes.SLOT_INVALID,
                            "Cell-backed local and cell descriptor counts differ", info.id, function.codeOffset());
                }
            }
            long captured = 0;
            for (int index = 0; index < scan; index++) {
                PbcModule.LocalSlot slot = function.localSlots().get(index);
                if (slot != null && (slot.flags() & 2) != 0) {
                    captured++;
                }
            }
            if (function.cellCount() != captured) {
                invalidate(info, PbcDiagnosticCodes.SLOT_INVALID, "Cell count does not match captured locals", info.id,
                        function.codeOffset());
            }
        }

        private void validateFreeDescriptors(FunctionInfo info) {
            PbcModule.Function function = info.function;
            int scan = boundedSize(function.freeVariables().size(), limits.maxSlots());
            Set<Long> names = new HashSet<>();
            for (int index = 0; index < scan; index++) {
                PbcModule.FreeVariable free = function.freeVariables().get(index);
                if (free == null || !indexValid(free.nameIndex(), module.names().size()) || free.depth() < 1
                        || free.depth() > limits.maxFunctionParentDepth() || free.cellSlot() < 0
                        || !names.add(free.nameIndex())) {
                    invalidate(info, PbcDiagnosticCodes.CAPTURE_INVALID, "Invalid free-variable descriptor", info.id,
                            function.codeOffset());
                }
            }
        }

        private void validateGlobalAndBuiltinSlots(FunctionInfo info) {
            PbcModule.Function function = info.function;
            int globalScan = boundedSize(function.globalSlots().size(), limits.maxSlots());
            Set<Long> globalNames = new HashSet<>();
            long previousGlobal = -1;
            for (int index = 0; index < globalScan; index++) {
                PbcModule.GlobalSlot slot = function.globalSlots().get(index);
                if (slot == null || !indexValid(slot.nameIndex(), module.names().size()) || (slot.flags() & ~3) != 0
                        || !globalNames.add(slot.nameIndex()) || slot.nameIndex() <= previousGlobal) {
                    invalidate(info, PbcDiagnosticCodes.GLOBAL_INVALID, "Invalid or unordered global descriptor",
                            info.id, function.codeOffset());
                }
                previousGlobal = slot == null ? previousGlobal : slot.nameIndex();
            }
            int builtinScan = boundedSize(function.builtinSlots().size(), limits.maxSlots());
            Set<Long> builtinNames = new HashSet<>();
            long previousBuiltin = -1;
            for (int index = 0; index < builtinScan; index++) {
                PbcModule.BuiltinSlot slot = function.builtinSlots().get(index);
                if (slot == null || !indexValid(slot.nameIndex(), module.names().size()) || slot.flags() != 0
                        || !builtinNames.add(slot.nameIndex()) || slot.nameIndex() <= previousBuiltin) {
                    invalidate(info, PbcDiagnosticCodes.BUILTIN_INVALID, "Invalid or unordered built-in descriptor",
                            info.id, function.codeOffset());
                } else if (decodedName(slot.nameIndex()) == null
                        || !profile.builtinNames().contains(decodedName(slot.nameIndex()))) {
                    invalidate(info, PbcDiagnosticCodes.BUILTIN_INVALID, "Built-in is not in the active registry",
                            info.id, function.codeOffset());
                }
                previousBuiltin = slot == null ? previousBuiltin : slot.nameIndex();
            }
        }

        private void validateFunctionExceptionReference(FunctionInfo info) {
            PbcModule.Function function = info.function;
            if (function.exceptionCount() == 0) {
                if (function.exceptionStart() != NO_NAME) {
                    invalidate(info, PbcDiagnosticCodes.EXCEPTION_INVALID,
                            "Empty exception range must use the no-record sentinel", info.id, function.codeOffset());
                }
                return;
            }
            int scan = boundedSize(module.exceptionRecords().size(), limits.maxExceptionRecords());
            if (function.exceptionCount() < 0 || function.exceptionCount() > scan || !u32(function.exceptionStart())
                    || function.exceptionStart() < 0 || function.exceptionStart() >= scan
                    || function.exceptionCount() > scan - function.exceptionStart()) {
                invalidate(info, PbcDiagnosticCodes.EXCEPTION_INVALID, "Invalid function exception-table range",
                        info.id, function.codeOffset());
                return;
            }
            int start = (int) function.exceptionStart();
            int end = start + function.exceptionCount();
            for (int index = start; index < end; index++) {
                PbcModule.ExceptionRecord record = module.exceptionRecords().get(index);
                if (record == null || record.functionId() != info.id) {
                    invalidate(info, PbcDiagnosticCodes.EXCEPTION_INVALID,
                            "Function exception range contains another function's record", info.id,
                            function.codeOffset());
                }
            }
        }

        private void validateCaptureRelationships() {
            for (FunctionInfo info : functions) {
                PbcModule.Function function = info.function;
                int scan = boundedSize(function.freeVariables().size(), limits.maxSlots());
                for (int index = 0; index < scan; index++) {
                    PbcModule.FreeVariable free = function.freeVariables().get(index);
                    if (free == null || !indexValid(free.nameIndex(), module.names().size())) {
                        continue;
                    }
                    CaptureKey key = new CaptureKey(info.id, free.nameIndex());
                    freeByFunctionAndName.put(key, free);
                    int declaring = declaringFunction(info.id, free.depth());
                    if (declaring < 0 || !validDeclaringCell(declaring, free)) {
                        invalidate(info, PbcDiagnosticCodes.CAPTURE_INVALID,
                                "Free descriptor does not reference a declaring cell", info.id,
                                function.codeOffset());
                        continue;
                    }
                    declaringByFunctionAndName.put(key, declaring);
                }
            }
            for (FunctionInfo info : functions) {
                PbcModule.Function function = info.function;
                int scan = boundedSize(function.freeVariables().size(), limits.maxSlots());
                for (int index = 0; index < scan; index++) {
                    PbcModule.FreeVariable free = function.freeVariables().get(index);
                    if (free == null || free.depth() <= 1 || !indexValid(free.nameIndex(), module.names().size())) {
                        continue;
                    }
                    int declaring = declaringFunction(info.id, free.depth());
                    if (declaring < 0) {
                        continue;
                    }
                    int current = info.id;
                    for (int traveled = 1; traveled < free.depth(); traveled++) {
                        int parent = captureParentFunction(current);
                        if (parent < 0 || parent == declaring) {
                            break;
                        }
                        CaptureKey key = new CaptureKey(parent, free.nameIndex());
                        PbcModule.FreeVariable forwarding = freeByFunctionAndName.get(key);
                        if (forwarding == null || forwarding.depth() != free.depth() - traveled
                                || forwarding.cellSlot() != free.cellSlot()
                                || declaringByFunctionAndName.get(key) == null
                                || declaringByFunctionAndName.get(key) != declaring) {
                            invalidate(info, PbcDiagnosticCodes.CAPTURE_INVALID,
                                    "Missing or inconsistent multi-level capture forwarding", info.id,
                                    function.codeOffset());
                            break;
                        }
                        current = parent;
                    }
                }
            }
        }

        private boolean validDeclaringCell(int declaring, PbcModule.FreeVariable free) {
            if (declaring < 0 || declaring >= functions.size()) {
                return false;
            }
            PbcModule.Function function = functions.get(declaring).function;
            if (free.cellSlot() >= function.cellSlots().size()) {
                return false;
            }
            PbcModule.CellSlot cell = function.cellSlots().get(free.cellSlot());
            if (cell == null || cell.localSlot() < 0 || cell.localSlot() >= function.localSlots().size()) {
                return false;
            }
            PbcModule.LocalSlot local = function.localSlots().get(cell.localSlot());
            return local != null && local.nameIndex() == free.nameIndex() && (local.flags() & 2) != 0;
        }

        private int declaringFunction(int functionId, int depth) {
            int current = functionId;
            for (int step = 0; step < depth; step++) {
                int parent = captureParentFunction(current);
                if (parent < 0) {
                    return -1;
                }
                current = parent;
            }
            return current;
        }

        private int captureParentFunction(int functionId) {
            int parent = parentFunction(functionId);
            if (parent > 0 && isClassFunction(parent)) {
                return parentFunction(parent);
            }
            return parent;
        }

        private int parentFunction(int functionId) {
            if (functionId <= 0 || functionId >= functions.size()) {
                return -1;
            }
            int parent = functions.get(functionId).function.parentFunctionId();
            return parent >= 0 && parent < functionId ? parent : -1;
        }

        private void validateModuleRequirements() {
            if (module.moduleRequirements().size() > limits.maxModules()) {
                report(PbcDiagnosticCodes.COUNT_LIMIT, "Too many module requirements", NO_FUNCTION, -1);
            }
            int scan = boundedSize(module.moduleRequirements().size(), limits.maxModules());
            Set<Long> moduleNames = new HashSet<>();
            PbcModule.ModuleRequirement previous = null;
            for (int index = 0; index < scan; index++) {
                PbcModule.ModuleRequirement requirement = module.moduleRequirements().get(index);
                if (requirement == null || !indexValid(requirement.nameIndex(), module.names().size())
                        || requirement.apiMajor() <= 0 || requirement.apiMajor() >= 0xFFFF
                        || requirement.apiMinor() < 0 || requirement.apiMinor() >= 0xFFFF
                        || (requirement.flags() & ~PbcModule.REQUIREMENT_USER_MODULE) != 0
                        || requirement.reserved() != 0
                        || requirement.capabilityCount() != requirement.capabilityNameIndexes().size()
                        || requirement.capabilityCount() < 0
                        || requirement.capabilityCount() > limits.maxCapabilitiesPerModule()) {
                    report(PbcDiagnosticCodes.MODULE_INVALID, "Invalid module requirement record", NO_FUNCTION,
                            index);
                    continue;
                }
                String moduleName = decodedName(requirement.nameIndex());
                if (moduleName == null || !moduleNames.add(requirement.nameIndex())) {
                    report(PbcDiagnosticCodes.MODULE_INVALID, "Invalid or duplicate module name", NO_FUNCTION,
                            index);
                    continue;
                }
                if (previous != null && compareModuleRequirements(previous, requirement) > 0) {
                    report(PbcDiagnosticCodes.MODULE_INVALID, "Module requirements are not canonically ordered",
                            NO_FUNCTION, index);
                }
                previous = requirement;
                boolean userModule = (requirement.flags() & PbcModule.REQUIREMENT_USER_MODULE) != 0;
                PbcModuleRegistration registration = null;
                if (!userModule) {
                    registration = profile.moduleRegistry().get(moduleName);
                    if (registration == null) {
                        report(PbcDiagnosticCodes.MODULE_UNKNOWN, "Module is not in the verification registry",
                                NO_FUNCTION, index);
                    } else if (registration.apiMajor() != requirement.apiMajor()
                            || registration.apiMinor() != requirement.apiMinor()) {
                        report(PbcDiagnosticCodes.MODULE_VERSION_UNSUPPORTED, "Module API version is not supported",
                                NO_FUNCTION, index);
                    }
                }
                Set<Long> capabilities = new HashSet<>();
                long previousCapability = -1;
                for (long capabilityIndex : requirement.capabilityNameIndexes()) {
                    if (!indexValid(capabilityIndex, module.names().size()) || !capabilities.add(capabilityIndex)
                            || capabilityIndex <= previousCapability) {
                        report(PbcDiagnosticCodes.MODULE_INVALID, "Invalid or duplicate capability reference",
                                NO_FUNCTION, index);
                        continue;
                    }
                    previousCapability = capabilityIndex;
                    String capability = decodedName(capabilityIndex);
                    if (userModule) {
                        report(PbcDiagnosticCodes.MODULE_INVALID,
                                "User modules cannot declare capabilities", NO_FUNCTION, index);
                        continue;
                    }
                    if (capability == null || registration == null
                            || !registration.capabilities().contains(capability)) {
                        report(PbcDiagnosticCodes.CAPABILITY_UNAVAILABLE,
                                "Module does not provide a required capability", NO_FUNCTION, index);
                    } else if (!profile.grantedCapabilities().contains(capability)) {
                        report(PbcDiagnosticCodes.CAPABILITY_NOT_GRANTED,
                                "Required capability is not granted by the verification profile", NO_FUNCTION,
                                index);
                    }
                }
            }
        }

        private int compareModuleRequirements(PbcModule.ModuleRequirement left,
                PbcModule.ModuleRequirement right) {
            int comparison = compareUtf8(module.names().get((int) left.nameIndex()),
                    module.names().get((int) right.nameIndex()));
            if (comparison != 0) {
                return comparison;
            }
            int major = Integer.compare(left.apiMajor(), right.apiMajor());
            return major != 0 ? major : Integer.compare(left.apiMinor(), right.apiMinor());
        }

        private void validateExceptionRecords() {
            if (module.exceptionRecords().size() > limits.maxExceptionRecords()) {
                report(PbcDiagnosticCodes.COUNT_LIMIT, "Exception table exceeds the configured limit", NO_FUNCTION,
                        -1);
            }
            int scan = boundedSize(module.exceptionRecords().size(), limits.maxExceptionRecords());
            PbcModule.ExceptionRecord previous = null;
            int[] assigned = new int[scan];
            Arrays.fill(assigned, -1);
            for (FunctionInfo info : functions) {
                PbcModule.Function function = info.function;
                if (function.exceptionCount() <= 0 || function.exceptionStart() < 0
                        || function.exceptionStart() >= scan) {
                    continue;
                }
                long start = function.exceptionStart();
                long end = start + function.exceptionCount();
                if (end <= scan) {
                    for (int index = (int) start; index < (int) end; index++) {
                        if (assigned[index] >= 0) {
                            report(PbcDiagnosticCodes.EXCEPTION_INVALID,
                                    "Exception-table ranges overlap between functions", info.id, index);
                        } else {
                            assigned[index] = info.id;
                        }
                    }
                }
            }
            for (int index = 0; index < scan; index++) {
                PbcModule.ExceptionRecord record = module.exceptionRecords().get(index);
                if (record == null) {
                    report(PbcDiagnosticCodes.EXCEPTION_INVALID, "Null exception record", NO_FUNCTION, index);
                    continue;
                }
                if (assigned[index] < 0) {
                    report(PbcDiagnosticCodes.EXCEPTION_INVALID,
                            "Exception record is not referenced by exactly one function", record.functionId(), index);
                }
                if (record.functionId() < 0 || record.functionId() >= functions.size()) {
                    report(PbcDiagnosticCodes.EXCEPTION_INVALID, "Invalid exception owner function", record.functionId(),
                            index);
                }
                if (record.kind() < 0 || record.kind() > 1 || record.reserved() != 0) {
                    report(PbcDiagnosticCodes.EXCEPTION_INVALID, "Invalid exception kind or reserved field",
                            record.functionId(), index);
                }
                if (record.protectedLength() <= 0 || !u32(record.protectedStart())
                        || !u32(record.protectedLength()) || saturatedAdd(record.protectedStart(),
                        record.protectedLength()) < 0) {
                    report(PbcDiagnosticCodes.EXCEPTION_RANGE_INVALID, "Invalid protected exception range",
                            record.functionId(), record.protectedStart());
                }
                if (!u32(record.handlerOffset()) || (record.kind() == 0 && record.cleanupOffset() != NO_OFFSET)
                        || (record.kind() == 1 && (record.cleanupOffset() == NO_OFFSET
                        || !u32(record.cleanupOffset())))) {
                    report(PbcDiagnosticCodes.EXCEPTION_INVALID, "Invalid exception handler or cleanup offset",
                            record.functionId(), record.handlerOffset());
                }
                if (record.kind() == 1 && record.exceptionNameIndex() != NO_NAME) {
                    report(PbcDiagnosticCodes.EXCEPTION_INVALID, "FINALLY record must use NO_NAME", record.functionId(),
                            index);
                }
                if (record.exceptionNameIndex() != NO_NAME) {
                    if (!indexValid(record.exceptionNameIndex(), module.names().size())
                            || decodedName(record.exceptionNameIndex()) == null
                            || !profile.exceptionNames().contains(decodedName(record.exceptionNameIndex()))) {
                        report(PbcDiagnosticCodes.EXCEPTION_INVALID, "Unknown language exception class",
                                record.functionId(), index);
                    }
                }
                if (previous != null && compareExceptionRecords(previous, record) > 0) {
                    report(PbcDiagnosticCodes.EXCEPTION_INVALID, "Exception records are not canonically ordered",
                            record.functionId(), index);
                }
                previous = record;
            }
        }

        private int compareExceptionRecords(PbcModule.ExceptionRecord left, PbcModule.ExceptionRecord right) {
            int comparison = Integer.compare(left.functionId(), right.functionId());
            if (comparison != 0) {
                return comparison;
            }
            comparison = Long.compare(left.protectedStart(), right.protectedStart());
            if (comparison != 0) {
                return comparison;
            }
            comparison = Integer.compare(left.kind(), right.kind());
            return comparison != 0 ? comparison : Long.compare(left.handlerOffset(), right.handlerOffset());
        }

        private void decodeInstructions() {
            PbcInstructionDecoder.DecodeResult result = PbcInstructionDecoder.decode(module, limits, diagnostics);
            int length = module.instructionStreamLength();
            for (PbcInstruction instruction : result.instructions()) {
                int functionId = functionAtOffset(instruction.offset());
                PbcInstruction owned = instruction.inFunction(functionId);
                instructions.add(owned);
                instructionBoundaries.add(instruction.offset());
                instructionByOffset.put(instruction.offset(), owned);
                if (functionId < 0) {
                    report(PbcDiagnosticCodes.FUNCTION_RANGE_INVALID,
                            "Instruction is outside every function code range", NO_FUNCTION, instruction.offset());
                    allRangesValid = false;
                }
            }
            decodeComplete = result.complete() && result.nextOffset() == length && instructions.size() == module.instructionCount();
            if (result.nextOffset() != length && decodeComplete) {
                decodeComplete = false;
            }
            for (FunctionInfo info : functions) {
                PbcModule.Function function = info.function;
                if (!info.rangeValid) {
                    continue;
                }
                long end = saturatedAdd(function.codeOffset(), function.codeLength());
                if (!isCodeBoundary(function.codeOffset()) || !isCodeBoundary(end)) {
                    info.rangeValid = false;
                    allRangesValid = false;
                    report(PbcDiagnosticCodes.FUNCTION_RANGE_INVALID,
                            "Function code-range endpoint is not an instruction boundary", info.id,
                            function.codeOffset());
                }
            }
        }

        private boolean isCodeBoundary(long offset) {
            return offset == module.instructionStreamLength() || instructionBoundaries.contains(offset);
        }

        private int functionAtOffset(long offset) {
            for (FunctionInfo info : functions) {
                PbcModule.Function function = info.function;
                long start = function.codeOffset();
                long end = saturatedAdd(start, function.codeLength());
                if (start >= 0 && function.codeLength() > 0 && end >= start && offset >= start && offset < end) {
                    return info.id;
                }
            }
            return NO_FUNCTION;
        }

        private void validateInstructionReferences() {
            for (PbcInstruction instruction : instructions) {
                int functionId = instruction.functionId();
                if (functionId < 0 || functionId >= functions.size()) {
                    report(PbcDiagnosticCodes.REFERENCE_INVALID, "Instruction has no valid owning function",
                            functionId, instruction.offset());
                    continue;
                }
                PbcModule.Function function = functions.get(functionId).function;
                long operand = instruction.operand();
                switch (instruction.opcode()) {
                    case LOAD_CONST -> {
                        if (!indexValid(operand, module.constants().size())
                                || (int) operand < constantValid.length && !constantValid[(int) operand]) {
                            invalidReference(instruction, "Invalid constant-pool reference");
                        }
                    }
                    case LOAD_LOCAL, STORE_LOCAL -> {
                        if (!indexValid(operand, function.localSlots().size()) || isCellBacked(function, (int) operand)) {
                            invalidReference(instruction, "Invalid uncaptured local slot or access category");
                        }
                    }
                    case LOAD_CELL, STORE_CELL -> {
                        if (!indexValid(operand, function.cellSlots().size())) {
                            invalidReference(instruction, "Invalid cell slot");
                        }
                    }
                    case LOAD_FREE -> {
                        if (!indexValid(operand, function.freeVariables().size())) {
                            invalidReference(instruction, "Invalid free-variable slot");
                        }
                    }
                    case LOAD_GLOBAL, STORE_GLOBAL -> {
                        PbcModule.Function moduleFunction = functions.get(0).function;
                        if (!indexValid(operand, moduleFunction.globalSlots().size())) {
                            invalidReference(instruction, "Invalid module global slot");
                        } else if (instruction.opcode() == PbcOpcode.STORE_GLOBAL
                                && (functionId != 0
                                || (moduleFunction.globalSlots().get((int) operand).flags() & 1) == 0)) {
                            invalidReference(instruction, "STORE_GLOBAL requires a declared module slot");
                        }
                    }
                    case LOAD_BUILTIN -> {
                        PbcModule.Function moduleFunction = functions.get(0).function;
                        if (!indexValid(operand, moduleFunction.builtinSlots().size())) {
                            invalidReference(instruction, "Invalid module built-in slot");
                        }
                    }
                    case BUILD_LIST -> {
                        if (operand > limits.maxCollectionItems()) {
                            report(PbcDiagnosticCodes.RESOURCE_LIMIT, "List construction exceeds the item limit",
                                    functionId, instruction.offset());
                        }
                    }
                    case BUILD_DICT -> {
                        if (operand > limits.maxCollectionItems()) {
                            report(PbcDiagnosticCodes.RESOURCE_LIMIT, "Dictionary construction exceeds the item limit",
                                    functionId, instruction.offset());
                        }
                    }
                    case CALL -> {
                        if (operand > limits.maxCallArguments()) {
                            report(PbcDiagnosticCodes.RESOURCE_LIMIT, "Call argument count exceeds the limit",
                                    functionId, instruction.offset());
                        }
                    }
                    case CALL_V2 -> {
                        if (module.header().languageVersion() == PbcModule.FORMAT_V1) {
                            report(PbcDiagnosticCodes.FEATURE_UNSUPPORTED,
                                    "CALL_V2 requires V2 language semantics", functionId, instruction.offset());
                        }
                        if (!indexValid(operand, module.callDescriptors().size())) {
                            report(PbcDiagnosticCodes.CALL_DESCRIPTOR_INVALID,
                                    "Invalid call descriptor reference", functionId, instruction.offset());
                        }
                    }
                    case UNPACK_SEQUENCE -> {
                        int starPosition = (int) (operand >>> 16) & 0xFFFF;
                        if (starPosition == UnpackPattern.NESTED_OPERAND_MARKER) {
                            long patternIndex = operand & 0xFFFF;
                            if (!unpackPatternsValid || !indexValid(patternIndex, unpackPatterns.size())) {
                                report(PbcDiagnosticCodes.UNPACK_PATTERN_INVALID, "Invalid unpack pattern reference",
                                        functionId, instruction.offset());
                            }
                        } else {
                            int count = (int) (operand & 0xFFFF);
                            if (count < 1 || starPosition != 0xFFFF && starPosition >= count
                                    || count > limits.maxStack()) {
                                report(PbcDiagnosticCodes.INSTRUCTION_INVALID, "Invalid unpack sequence operand",
                                        functionId, instruction.offset());
                            }
                        }
                    }
                    case YIELD_VALUE -> {
                        if (module.header().formatVersion() != PbcModule.FORMAT_V2
                                || module.header().languageVersion() != PbcModule.FORMAT_V2
                                && module.header().languageVersion() != PbcModule.LANGUAGE_OOP) {
                            report(PbcDiagnosticCodes.FEATURE_UNSUPPORTED,
                                    "YIELD_VALUE requires V2 language semantics", functionId, instruction.offset());
                        }
                        if (functionId == 0) {
                            report(PbcDiagnosticCodes.FUNCTION_METADATA_INVALID,
                                    "Module function cannot contain YIELD_VALUE", functionId, instruction.offset());
                        } else if ((functions.get(functionId).function.flags() & 2) != 0) {
                            report(PbcDiagnosticCodes.FUNCTION_METADATA_INVALID,
                                    "Async function cannot contain YIELD_VALUE", functionId, instruction.offset());
                        }
                    }
                    case AWAIT -> {
                        if (module.header().formatVersion() != PbcModule.FORMAT_V2
                                || module.header().languageVersion() != PbcModule.FORMAT_V2
                                && module.header().languageVersion() != PbcModule.LANGUAGE_OOP) {
                            report(PbcDiagnosticCodes.FEATURE_UNSUPPORTED,
                                    "AWAIT requires V2 language semantics", functionId, instruction.offset());
                        }
                        if (functionId > 0 && (functions.get(functionId).function.flags() & 2) == 0) {
                            report(PbcDiagnosticCodes.FUNCTION_METADATA_INVALID,
                                    "AWAIT requires an async function", functionId, instruction.offset());
                        }
                    }
                    case MAKE_FUNCTION -> {
                        if (operand <= 0 || operand >= functions.size()) {
                            invalidReference(instruction, "Invalid function reference");
                        } else if (functions.get((int) operand).function.parentFunctionId() != functionId) {
                            invalidReference(instruction,
                                    "MAKE_FUNCTION target is not lexically owned by the current function");
                        }
                    }
                    case BUILD_CLASS -> {
                        if (!indexValid(operand, module.classes().size())) {
                            invalidReference(instruction, "Invalid class identifier");
                        } else {
                            PbcModule.ClassRecord classRecord = module.classes().get((int) operand);
                            if (classRecord == null || classRecord.classFunctionId() != functionId) {
                                invalidReference(instruction, "BUILD_CLASS does not belong to the current class body");
                            }
                        }
                    }
                    case MAKE_METHOD -> {
                        if (!indexValid(operand, module.members().size())) {
                            invalidReference(instruction, "Invalid class member identifier");
                        } else {
                            Integer classId = classByFunction.get(functionId);
                            PbcModule.MemberRecord member = module.members().get((int) operand);
                            if (classId == null || member == null || !memberBelongs(module.classes().get(classId), (int) operand)
                                    || member.kind() < PbcModule.MEMBER_INSTANCE_METHOD) {
                                invalidReference(instruction, "MAKE_METHOD is outside its class body or targets a non-method");
                            }
                        }
                    }
                    case STORE_CLASS_MEMBER -> {
                        if (!indexValid(operand, module.members().size())) {
                            invalidReference(instruction, "Invalid class member identifier");
                        } else {
                            Integer classId = classByFunction.get(functionId);
                            PbcModule.MemberRecord member = module.members().get((int) operand);
                            if (classId == null || member == null || !memberBelongs(module.classes().get(classId), (int) operand)
                                    || member.kind() == PbcModule.MEMBER_FIELD) {
                                invalidReference(instruction, "Class member store is outside its class body or targets a field");
                            }
                        }
                    }
                    case LOAD_CLASS -> {
                        if (!classByFunction.containsKey(functionId)) {
                            invalidReference(instruction, "LOAD_CLASS requires a synthetic class body");
                        }
                    }
                    case LOAD_SUPER -> {
                        if (!isDirectInstanceFunction(functionId)) {
                            invalidReference(instruction, "LOAD_SUPER requires a direct instance method");
                        }
                    }
                    case LOAD_OBJECT_ATTR, STORE_OBJECT_ATTR -> {
                        if (!indexValid(operand, module.names().size())) {
                            invalidReference(instruction, "Invalid object attribute name reference");
                        }
                    }
                    case IMPORT_MODULE -> {
                        if (!indexValid(operand, module.moduleRequirements().size())) {
                            invalidReference(instruction, "Invalid module requirement slot");
                        }
                    }
                    case LOAD_ATTR -> {
                        if (!indexValid(operand, module.names().size())) {
                            invalidReference(instruction, "Invalid attribute name reference");
                        }
                    }
                    case SETUP_EXCEPT, SETUP_FINALLY -> validateExceptionSetup(instruction, functionId);
                    case ROT -> {
                        if (operand < 2 || operand > limits.maxStack()) {
                            invalidReference(instruction, "Invalid rotation depth");
                        }
                    }
                    case RETURN -> {
                        if (functionId == 0) {
                            report(PbcDiagnosticCodes.TERMINAL_INVALID, "Module function cannot use RETURN",
                                    functionId, instruction.offset());
                        }
                    }
                    case HALT -> {
                        if (functionId != 0) {
                            report(PbcDiagnosticCodes.TERMINAL_INVALID, "HALT is module-function only", functionId,
                                    instruction.offset());
                        }
                    }
                    case JUMP, JUMP_IF_FALSE, JUMP_IF_TRUE, FOR_ITER -> validateJump(instruction, function);
                    default -> {
                    }
                }
            }
        }

        private boolean isCellBacked(PbcModule.Function function, int localSlot) {
            if (localSlot < 0 || localSlot >= function.localSlots().size()) {
                return false;
            }
            PbcModule.LocalSlot local = function.localSlots().get(localSlot);
            return local != null && (local.flags() & 2) != 0;
        }

        private void invalidReference(PbcInstruction instruction, String message) {
            report(PbcDiagnosticCodes.REFERENCE_INVALID, message, instruction.functionId(), instruction.offset());
        }

        private void validateExceptionSetup(PbcInstruction instruction, int functionId) {
            long recordIndex = instruction.operand();
            if (!indexValid(recordIndex, module.exceptionRecords().size())) {
                exceptionStructureValid = false;
                report(PbcDiagnosticCodes.EXCEPTION_SETUP_INVALID, "Invalid exception-record reference", functionId,
                        instruction.offset());
                return;
            }
            PbcModule.ExceptionRecord record = module.exceptionRecords().get((int) recordIndex);
            int expectedKind = instruction.opcode() == PbcOpcode.SETUP_EXCEPT ? 0 : 1;
            if (record == null || record.kind() != expectedKind || record.functionId() != functionId
                    || record.protectedStart() != instruction.offset()) {
                exceptionStructureValid = false;
                report(PbcDiagnosticCodes.EXCEPTION_SETUP_INVALID,
                        "Setup instruction does not match its exception record", functionId, instruction.offset());
            }
        }

        private void validateJump(PbcInstruction instruction, PbcModule.Function function) {
            long next = instruction.offset() + instruction.length();
            long target = next + instruction.operand();
            if (next < 0 || next > UINT32_MAX || target > UINT32_MAX) {
                report(PbcDiagnosticCodes.JUMP_OVERFLOW, "Jump displacement overflows the instruction stream",
                        instruction.functionId(), instruction.offset());
                return;
            }
            long start = function.codeOffset();
            long end = saturatedAdd(start, function.codeLength());
            if (target < start || target >= end || !instructionBoundaries.contains(target)) {
                report(PbcDiagnosticCodes.JUMP_INVALID,
                        "Jump target is outside the function or not an instruction boundary",
                        instruction.functionId(), instruction.offset());
            }
        }

        private void validateExceptionControlFlow() {
            if (!decodeComplete) {
                return;
            }
            for (int index = 0; index < boundedSize(module.exceptionRecords().size(), limits.maxExceptionRecords());
                    index++) {
                PbcModule.ExceptionRecord record = module.exceptionRecords().get(index);
                if (record == null || record.functionId() < 0 || record.functionId() >= functions.size()) {
                    continue;
                }
                PbcModule.Function function = functions.get(record.functionId()).function;
                long start = record.protectedStart();
                long end = saturatedAdd(start, record.protectedLength());
                long functionEnd = saturatedAdd(function.codeOffset(), function.codeLength());
                if (start < function.codeOffset() || end > functionEnd || end < start
                        || !instructionBoundaries.contains(start)) {
                    report(PbcDiagnosticCodes.EXCEPTION_RANGE_INVALID,
                            "Protected range is not contained in instruction boundaries", record.functionId(), start);
                }
                if (!instructionBoundaries.contains(record.handlerOffset())
                        || record.handlerOffset() < function.codeOffset() || record.handlerOffset() >= functionEnd
                        || (record.handlerOffset() >= start && record.handlerOffset() < end)) {
                    report(PbcDiagnosticCodes.EXCEPTION_INVALID, "Invalid exception handler boundary",
                            record.functionId(), record.handlerOffset());
                }
                if (record.kind() == 1 && (record.cleanupOffset() == NO_OFFSET
                        || !instructionBoundaries.contains(record.cleanupOffset())
                        || record.cleanupOffset() < function.codeOffset() || record.cleanupOffset() >= functionEnd
                        || (record.cleanupOffset() >= start && record.cleanupOffset() < end))) {
                    report(PbcDiagnosticCodes.EXCEPTION_INVALID, "Invalid FINALLY cleanup boundary",
                            record.functionId(), record.cleanupOffset());
                }
                if (record.kind() == 1 && u32(record.cleanupOffset()) && u32(record.handlerOffset())
                        && record.cleanupOffset() <= record.handlerOffset()) {
                    report(PbcDiagnosticCodes.EXCEPTION_INVALID,
                            "FINALLY cleanup must follow the handler suite", record.functionId(),
                            record.cleanupOffset());
                }
            }
            validateExceptionOverlaps();
            validateExceptionNesting();
        }

        private void validateExceptionOverlaps() {
            int scan = boundedSize(module.exceptionRecords().size(), limits.maxExceptionRecords());
            for (int left = 0; left < scan; left++) {
                PbcModule.ExceptionRecord first = module.exceptionRecords().get(left);
                if (first == null) {
                    continue;
                }
                long firstStart = first.protectedStart();
                long firstEnd = saturatedAdd(firstStart, first.protectedLength());
                for (int right = left + 1; right < scan; right++) {
                    PbcModule.ExceptionRecord second = module.exceptionRecords().get(right);
                    if (second == null || second.functionId() != first.functionId()) {
                        continue;
                    }
                    long secondStart = second.protectedStart();
                    long secondEnd = saturatedAdd(secondStart, second.protectedLength());
                    if (firstStart < secondEnd && secondStart < firstEnd) {
                        boolean nested = (firstStart <= secondStart && firstEnd >= secondEnd
                                || secondStart <= firstStart && secondEnd >= firstEnd)
                                && (firstStart != secondStart || firstEnd != secondEnd);
                        if (!nested) {
                            report(PbcDiagnosticCodes.EXCEPTION_RANGE_INVALID,
                                    "Exception regions partially overlap", first.functionId(), secondStart);
                        }
                    }
                }
            }
        }

        private void validateExceptionNesting() {
            int scan = boundedSize(module.exceptionRecords().size(), limits.maxExceptionRecords());
            for (FunctionInfo info : functions) {
                List<Integer> regionIndexes = new ArrayList<>();
                for (int index = 0; index < scan; index++) {
                    PbcModule.ExceptionRecord record = module.exceptionRecords().get(index);
                    if (record != null && record.functionId() == info.id) {
                        regionIndexes.add(index);
                    }
                }
                regionIndexes.sort((left, right) -> {
                    PbcModule.ExceptionRecord first = module.exceptionRecords().get(left);
                    PbcModule.ExceptionRecord second = module.exceptionRecords().get(right);
                    int comparison = Long.compare(first.protectedStart(), second.protectedStart());
                    return comparison != 0 ? comparison : Integer.compare(left, right);
                });
                PriorityQueue<ActiveRegion> active = new PriorityQueue<>(
                        Comparator.comparingLong(ActiveRegion::end).thenComparingInt(ActiveRegion::index));
                int cursor = 0;
                for (PbcInstruction instruction : instructions) {
                    if (instruction.functionId() != info.id) {
                        continue;
                    }
                    long offset = instruction.offset();
                    while (cursor < regionIndexes.size()) {
                        int regionIndex = regionIndexes.get(cursor);
                        PbcModule.ExceptionRecord record = module.exceptionRecords().get(regionIndex);
                        if (record.protectedStart() > offset) {
                            break;
                        }
                        long end = saturatedAdd(record.protectedStart(), record.protectedLength());
                        if (record.protectedStart() >= 0 && end > offset && end >= record.protectedStart()) {
                            active.add(new ActiveRegion(end, regionIndex));
                        }
                        cursor++;
                    }
                    while (!active.isEmpty() && active.peek().end() <= offset) {
                        active.remove();
                    }
                    if (active.size() > limits.maxExceptionNesting()) {
                        report(PbcDiagnosticCodes.EXCEPTION_NESTING, "Exception nesting exceeds the configured limit",
                                info.id, offset);
                    }
                }
            }
        }

        private void validateFeatures() {
            long expected = 0;
            if (!module.exceptionRecords().isEmpty() || instructions.stream().anyMatch(Verifier::isExceptionInstruction)) {
                expected |= 1;
            }
            if (!module.moduleRequirements().isEmpty()
                    || instructions.stream().anyMatch(instruction -> instruction.opcode() == PbcOpcode.IMPORT_MODULE
                    || instruction.opcode() == PbcOpcode.LOAD_ATTR)) {
                expected |= 2;
            }
            if (instructions.stream().anyMatch(Verifier::isClosureInstruction)
                    || functions.stream().anyMatch(info -> info.function.cellCount() != 0
                    || info.function.freeCount() != 0)) {
                expected |= 4;
            }
            if (instructions.stream().anyMatch(instruction -> instruction.opcode() == PbcOpcode.YIELD)) {
                expected |= 8;
            }
            boolean sourceMap = hasSection(7);
            boolean debug = hasSection(8);
            if (sourceMap) {
                expected |= 0x10;
            }
            if (debug) {
                expected |= 0x20;
            }
            if (module.header().featureFlags() != expected) {
                report(PbcDiagnosticCodes.FEATURE_MISMATCH,
                        "Header feature flags do not match decoded module requirements", NO_FUNCTION, -1);
            }
            for (FunctionInfo info : functions) {
                long functionFeatures = 0;
                for (PbcInstruction instruction : instructions) {
                    if (instruction.functionId() != info.id) {
                        continue;
                    }
                    if (isExceptionInstruction(instruction)) {
                        functionFeatures |= 1;
                    }
                    if (instruction.opcode() == PbcOpcode.IMPORT_MODULE || instruction.opcode() == PbcOpcode.LOAD_ATTR) {
                        functionFeatures |= 2;
                    }
                    if (isClosureInstruction(instruction)) {
                        functionFeatures |= 4;
                    }
                    if (instruction.opcode() == PbcOpcode.YIELD) {
                        functionFeatures |= 8;
                    }
                }
                PbcModule.Function function = info.function;
                if (function.exceptionCount() != 0) {
                    functionFeatures |= 1;
                }
                if (function.cellCount() != 0 || function.freeCount() != 0) {
                    functionFeatures |= 4;
                }
                if (function.resourceFlags() < 0 || function.resourceFlags() > UINT32_MAX
                        || (function.resourceFlags() & ~0xFL) != 0 || function.resourceFlags() != functionFeatures) {
                    invalidate(info, PbcDiagnosticCodes.FEATURE_MISMATCH,
                            "Function resource flags do not match function metadata");
                }
            }
        }

        private static boolean isClosureInstruction(PbcInstruction instruction) {
            return instruction.opcode() == PbcOpcode.MAKE_FUNCTION || instruction.opcode() == PbcOpcode.LOAD_CELL
                    || instruction.opcode() == PbcOpcode.STORE_CELL || instruction.opcode() == PbcOpcode.LOAD_FREE;
        }

        private static boolean isExceptionInstruction(PbcInstruction instruction) {
            return instruction.opcode() == PbcOpcode.SETUP_EXCEPT || instruction.opcode() == PbcOpcode.SETUP_FINALLY
                    || instruction.opcode() == PbcOpcode.RAISE || instruction.opcode() == PbcOpcode.END_FINALLY;
        }

        private void verifyControlFlow() {
            for (FunctionInfo info : functions) {
                analyzeFunction(info);
            }
        }

        private void analyzeFunction(FunctionInfo info) {
            List<PbcInstruction> nodes = new ArrayList<>();
            for (PbcInstruction instruction : instructions) {
                if (instruction.functionId() == info.id) {
                    nodes.add(instruction);
                }
            }
            if (nodes.isEmpty()) {
                report(PbcDiagnosticCodes.CFG_INVALID, "Function has no decodable instructions", info.id,
                        info.function.codeOffset());
                return;
            }
            long functionEnd = saturatedAdd(info.function.codeOffset(), info.function.codeLength());
            if (nodes.get(0).offset() != info.function.codeOffset()) {
                report(PbcDiagnosticCodes.CFG_INVALID, "Function entry is not an instruction boundary", info.id,
                        info.function.codeOffset());
                return;
            }
            List<Edge> normalEdges = new ArrayList<>();
            Set<Long> fallOff = new HashSet<>();
            buildNormalEdges(info, nodes, functionEnd, normalEdges, fallOff);
            Analysis normal = analyzeGraph(info, nodes, normalEdges, false);
            Map<Long, Integer> heights = normal.heights();
            List<Edge> fullEdges = null;
            boolean stable = false;
            for (int iteration = 0; iteration <= nodes.size(); iteration++) {
                normalHeights = heights;
                fallOff = new HashSet<>();
                fullEdges = buildFullEdges(info, nodes, functionEnd, normalEdges, heights, fallOff, false);
                Analysis next = analyzeGraph(info, nodes, fullEdges, false);
                if (next.heights().equals(heights)) {
                    stable = true;
                    break;
                }
                heights = next.heights();
            }
            if (!stable) {
                report(PbcDiagnosticCodes.CFG_INVALID, "Exception control-flow analysis did not reach a fixpoint",
                        info.id, info.function.codeOffset());
                return;
            }
            normalHeights = heights;
            fullEdges = buildFullEdges(info, nodes, functionEnd, normalEdges, heights, fallOff, true);
            Analysis complete = analyzeGraph(info, nodes, fullEdges, true);
            for (Long offset : fallOff) {
                if (complete.reachable().contains(offset) && !isTerminal(nodes, offset)) {
                    report(PbcDiagnosticCodes.CFG_INVALID, "Reachable control flow falls off the function boundary",
                            info.id, offset);
                }
            }
        }

        private List<Edge> buildFullEdges(FunctionInfo info, List<PbcInstruction> nodes, long functionEnd,
                List<Edge> normalEdges, Map<Long, Integer> heights, Set<Long> fallOff, boolean reportDiagnostics) {
            List<Edge> fullEdges = new ArrayList<>(normalEdges);
            convertFinallyExits(info, nodes, functionEnd, fullEdges, normalEdges, fallOff);
            addExceptionEdges(info, nodes, fullEdges, heights, reportDiagnostics);
            addFinallyContinuations(info, nodes, fullEdges, reportDiagnostics);
            return fullEdges;
        }

        private void buildNormalEdges(FunctionInfo info, List<PbcInstruction> nodes, long functionEnd,
                List<Edge> edges, Set<Long> fallOff) {
            for (int index = 0; index < nodes.size(); index++) {
                PbcInstruction instruction = nodes.get(index);
                long next = saturatedAdd(instruction.offset(), instruction.length());
                boolean hasNext = next < functionEnd && instructionByOffset.containsKey(next);
                boolean terminal = instruction.opcode() == PbcOpcode.RETURN || instruction.opcode() == PbcOpcode.RAISE
                        || instruction.opcode() == PbcOpcode.HALT;
                boolean unconditional = instruction.opcode() == PbcOpcode.JUMP
                        || instruction.opcode() == PbcOpcode.END_FINALLY;
                if (terminal) {
                    continue;
                }
                if (instruction.opcode() == PbcOpcode.JUMP) {
                    addJumpEdge(instruction, edges, EdgeKind.NORMAL);
                    continue;
                }
                if (instruction.opcode() == PbcOpcode.END_FINALLY) {
                    continue;
                }
                if (instruction.opcode() == PbcOpcode.JUMP_IF_FALSE
                        || instruction.opcode() == PbcOpcode.JUMP_IF_TRUE) {
                    addJumpEdge(instruction, edges, EdgeKind.NORMAL);
                } else if (instruction.opcode() == PbcOpcode.FOR_ITER) {
                    addJumpEdge(instruction, edges, EdgeKind.FOR_EXHAUSTION);
                }
                if (hasNext) {
                    EdgeKind kind = instruction.opcode() == PbcOpcode.FOR_ITER ? EdgeKind.FOR_SUCCESS : EdgeKind.NORMAL;
                    edges.add(new Edge(instruction.offset(), next, kind, -1));
                } else if (!unconditional) {
                    fallOff.add(instruction.offset());
                }
            }
        }

        private void addJumpEdge(PbcInstruction instruction, List<Edge> edges, EdgeKind kind) {
            long next = saturatedAdd(instruction.offset(), instruction.length());
            long target = saturatedAdd(next, instruction.operand());
            PbcModule.Function function = instruction.functionId() >= 0
                    && instruction.functionId() < functions.size()
                    ? functions.get(instruction.functionId()).function : null;
            long functionEnd = function == null ? -1 : saturatedAdd(function.codeOffset(), function.codeLength());
            if (function != null && target >= function.codeOffset() && target < functionEnd
                    && instructionBoundaries.contains(target)) {
                edges.add(new Edge(instruction.offset(), target, kind, -1));
            }
        }

        private void convertFinallyExits(FunctionInfo info, List<PbcInstruction> nodes, long functionEnd,
                List<Edge> fullEdges, List<Edge> normalEdges, Set<Long> fallOff) {
            int scan = boundedSize(module.exceptionRecords().size(), limits.maxExceptionRecords());
            for (int region = 0; region < scan; region++) {
                PbcModule.ExceptionRecord record = module.exceptionRecords().get(region);
                if (record == null || record.kind() != 1 || record.functionId() != info.id) {
                    continue;
                }
                long protectedEnd = saturatedAdd(record.protectedStart(), record.protectedLength());
                for (int edgeIndex = 0; edgeIndex < normalEdges.size(); edgeIndex++) {
                    Edge edge = normalEdges.get(edgeIndex);
                    if (fullEdges.get(edgeIndex).equals(edge) && edge.from() >= record.protectedStart()
                            && edge.from() < protectedEnd && edge.to() == protectedEnd
                            && edge.kind() != EdgeKind.EXCEPTION) {
                        fullEdges.set(edgeIndex, new Edge(edge.from(), record.handlerOffset(),
                                EdgeKind.FINALLY_NORMAL, region, edge.kind()));
                        fallOff.remove(edge.from());
                    }
                }
                if (protectedEnd == functionEnd) {
                    for (PbcInstruction instruction : nodes) {
                        if (instruction.offset() < record.protectedStart()
                                || instruction.offset() >= protectedEnd || isTerminal(nodes, instruction.offset())) {
                            continue;
                        }
                        long next = saturatedAdd(instruction.offset(), instruction.length());
                        if (next == functionEnd && instruction.opcode() != PbcOpcode.JUMP
                                && instruction.opcode() != PbcOpcode.END_FINALLY) {
                            EdgeKind sourceKind = instruction.opcode() == PbcOpcode.FOR_ITER
                                    ? EdgeKind.FOR_SUCCESS : EdgeKind.NORMAL;
                            fullEdges.add(new Edge(instruction.offset(), record.handlerOffset(),
                                    EdgeKind.FINALLY_NORMAL, region, sourceKind));
                            fallOff.remove(instruction.offset());
                        }
                    }
                }
            }
        }

        private void addExceptionEdges(FunctionInfo info, List<PbcInstruction> nodes, List<Edge> edges,
                Map<Long, Integer> normalHeights, boolean reportDiagnostics) {
            int scan = boundedSize(module.exceptionRecords().size(), limits.maxExceptionRecords());
            for (int region = 0; region < scan; region++) {
                PbcModule.ExceptionRecord record = module.exceptionRecords().get(region);
                if (record == null || record.functionId() != info.id) {
                    continue;
                }
                Integer entryHeight = normalHeights.get(record.protectedStart());
                if (entryHeight == null) {
                    if (reportDiagnostics) {
                        report(PbcDiagnosticCodes.CFG_INVALID, "Exception region entry is unreachable", info.id,
                                record.protectedStart());
                    }
                    continue;
                }
                for (PbcInstruction instruction : nodes) {
                    if (instruction.offset() < record.protectedStart()
                            || instruction.offset() >= saturatedAdd(record.protectedStart(), record.protectedLength())) {
                        continue;
                    }
                    if (record.kind() == 0 && (instruction.opcode() == PbcOpcode.RETURN
                            || instruction.opcode() == PbcOpcode.HALT)) {
                        continue;
                    }
                    edges.add(new Edge(instruction.offset(), record.handlerOffset(), EdgeKind.EXCEPTION, region));
                    if (reportDiagnostics && (entryHeight < 0
                            || entryHeight + (record.kind() == 0 ? 1 : 0) > limits.maxStack())) {
                        report(PbcDiagnosticCodes.EXCEPTION_HANDLER_STACK,
                                "Exception handler entry exceeds the stack limit", info.id, record.handlerOffset());
                    }
                }
            }
        }

        private void addFinallyContinuations(FunctionInfo info, List<PbcInstruction> nodes, List<Edge> edges,
                boolean reportDiagnostics) {
            for (PbcInstruction instruction : nodes) {
                if (instruction.opcode() != PbcOpcode.END_FINALLY) {
                    continue;
                }
                PbcModule.ExceptionRecord selected = null;
                int selectedRegion = -1;
                int scan = boundedSize(module.exceptionRecords().size(), limits.maxExceptionRecords());
                for (int region = 0; region < scan; region++) {
                    PbcModule.ExceptionRecord record = module.exceptionRecords().get(region);
                    if (record == null || record.kind() != 1 || record.functionId() != info.id
                            || record.cleanupOffset() == NO_OFFSET
                            || instruction.offset() < record.handlerOffset()
                            || instruction.offset() >= record.cleanupOffset()) {
                        continue;
                    }
                    if (selected == null || record.handlerOffset() > selected.handlerOffset()) {
                        selected = record;
                        selectedRegion = region;
                    }
                }
                if (selected == null) {
                    if (reportDiagnostics) {
                        report(PbcDiagnosticCodes.CFG_INVALID, "END_FINALLY has no verified finally continuation", info.id,
                                instruction.offset());
                    }
                } else {
                    edges.add(new Edge(instruction.offset(), selected.cleanupOffset(), EdgeKind.END_FINALLY,
                            selectedRegion));
                }
            }
        }

        private boolean hasEdgeFrom(List<Edge> edges, long offset) {
            for (Edge edge : edges) {
                if (edge.from() == offset) {
                    return true;
                }
            }
            return false;
        }

        private boolean memberBelongs(PbcModule.ClassRecord classRecord, int memberId) {
            return classRecord != null && memberId >= classRecord.firstMemberIndex()
                    && memberId < classRecord.firstMemberIndex() + classRecord.memberCount();
        }

        private boolean isDirectInstanceFunction(int functionId) {
            for (PbcModule.MemberRecord member : module.members()) {
                if (member != null && member.functionId() == functionId
                        && (member.kind() == PbcModule.MEMBER_INSTANCE_METHOD
                        || member.kind() == PbcModule.MEMBER_PROPERTY_GETTER
                        || member.kind() == PbcModule.MEMBER_PROPERTY_SETTER)) {
                    PbcModule.Function function = functionId >= 0 && functionId < module.functions().size()
                            ? module.functions().get(functionId) : null;
                    return function != null && function.parameterCount() > 0 && !function.localSlots().isEmpty()
                            && "self".equals(decodedName(function.localSlots().get(0).nameIndex()));
                }
            }
            return false;
        }

        private boolean isClassFunction(int functionId) {
            for (PbcModule.ClassRecord classRecord : module.classes()) {
                if (classRecord != null && classRecord.classFunctionId() == functionId) {
                    return true;
                }
            }
            return false;
        }

        private boolean isTerminal(List<PbcInstruction> nodes, long offset) {
            for (PbcInstruction instruction : nodes) {
                if (instruction.offset() == offset) {
                    return instruction.opcode() == PbcOpcode.RETURN || instruction.opcode() == PbcOpcode.RAISE
                            || instruction.opcode() == PbcOpcode.HALT;
                }
            }
            return false;
        }

        private Analysis analyzeGraph(FunctionInfo info, List<PbcInstruction> nodes, List<Edge> edges,
                boolean reportDiagnostics) {
            Map<Long, List<Edge>> bySource = new HashMap<>();
            for (Edge edge : edges) {
                bySource.computeIfAbsent(edge.from(), ignored -> new ArrayList<>()).add(edge);
            }
            Map<Long, Integer> heights = new HashMap<>();
            Set<Long> reachable = new HashSet<>();
            Map<Long, Integer> maximums = new HashMap<>();
            ArrayDeque<Long> work = new ArrayDeque<>();
            int entryHeight = isClassFunction(info.id) ? 1 : 0;
            int[] maximumStack = {entryHeight};
            long entry = info.function.codeOffset();
            heights.put(entry, entryHeight);
            work.add(entry);
            while (!work.isEmpty()) {
                long offset = work.removeFirst();
                Integer height = heights.get(offset);
                PbcInstruction instruction = instructionByOffset.get(offset);
                if (height == null || instruction == null) {
                    continue;
                }
                reachable.add(offset);
                maximumStack[0] = Math.max(maximumStack[0], height);
                int resultHeight = instructionResultHeight(instruction, height);
                if (resultHeight >= 0) {
                    maximumStack[0] = Math.max(maximumStack[0], resultHeight);
                    maximums.merge(offset, resultHeight, Math::max);
                }
                if (reportDiagnostics) {
                    validateInstructionStack(info, instruction, height, resultHeight);
                }
                List<Edge> outgoing = bySource.get(offset);
                if (outgoing == null) {
                    continue;
                }
                for (Edge edge : outgoing) {
                    int targetHeight = targetHeight(edge, instruction, height, resultHeight);
                    if (targetHeight == -2 && reportDiagnostics) {
                        report(PbcDiagnosticCodes.EXCEPTION_HANDLER_STACK,
                                "Protected region normal exit does not preserve its entry stack height", info.id,
                                offset);
                        continue;
                    }
                    if (targetHeight < 0) {
                        if (reportDiagnostics) {
                            report(PbcDiagnosticCodes.STACK_UNDERFLOW, "Operand stack underflow", info.id, offset);
                        }
                        continue;
                    }
                    if (targetHeight > limits.maxStack()) {
                        if (reportDiagnostics) {
                            report(PbcDiagnosticCodes.STACK_LIMIT, "Computed operand stack exceeds the limit", info.id,
                                    edge.to());
                        }
                    }
                    maximumStack[0] = Math.max(maximumStack[0], targetHeight);
                    Integer previous = heights.get(edge.to());
                    if (previous == null) {
                        heights.put(edge.to(), targetHeight);
                        reachable.add(edge.to());
                        work.addLast(edge.to());
                    } else if (previous != targetHeight && reportDiagnostics) {
                        String code = edge.kind() == EdgeKind.EXCEPTION || edge.kind() == EdgeKind.FINALLY_NORMAL
                                ? PbcDiagnosticCodes.EXCEPTION_HANDLER_STACK : PbcDiagnosticCodes.STACK_MERGE;
                        report(code, "Inconsistent operand-stack height at control-flow merge", info.id, edge.to());
                    }
                }
            }
            if (reportDiagnostics) {
                for (PbcInstruction instruction : nodes) {
                    if (!reachable.contains(instruction.offset())) {
                        report(PbcDiagnosticCodes.UNREACHABLE_INSTRUCTION, "Unreachable instruction in PBC v1.0",
                                info.id, instruction.offset());
                    }
                }
                if (maximumStack[0] > limits.maxStack()) {
                    report(PbcDiagnosticCodes.STACK_LIMIT, "Computed maximum stack exceeds the configured limit",
                            info.id, info.function.codeOffset());
                }
                if (maximumStack[0] != info.function.maxStack()) {
                    report(PbcDiagnosticCodes.MAX_STACK_MISMATCH,
                            "Declared max_stack does not equal the computed maximum", info.id,
                            info.function.codeOffset());
                }
                boolean hasTerminal = false;
                for (PbcInstruction instruction : nodes) {
                    if (!reachable.contains(instruction.offset())) {
                        continue;
                    }
                    if (instruction.opcode() == PbcOpcode.RAISE
                            || info.id == 0 && instruction.opcode() == PbcOpcode.HALT
                            || info.id != 0 && instruction.opcode() == PbcOpcode.RETURN) {
                        hasTerminal = true;
                    }
                }
                if (!hasTerminal) {
                    report(PbcDiagnosticCodes.TERMINAL_INVALID,
                            info.id == 0 ? "Module function has no reachable HALT or RAISE"
                                    : "Function has no reachable RETURN or RAISE",
                            info.id, info.function.codeOffset());
                }
            }
            return new Analysis(Map.copyOf(heights), Set.copyOf(reachable), Map.copyOf(maximums), maximumStack[0]);
        }

        private int targetHeight(Edge edge, PbcInstruction instruction, int height, int resultHeight) {
            return switch (edge.kind()) {
                case NORMAL, FOR_SUCCESS, END_FINALLY -> resultHeight;
                case FOR_EXHAUSTION -> height >= 1 ? height - 1 : -1;
                case EXCEPTION -> {
                    PbcModule.ExceptionRecord record = exceptionRecord(edge.region());
                    if (record == null) {
                        yield -1;
                    }
                    Integer entry = normalHeights.get(record.protectedStart());
                    if (entry == null) {
                        yield -1;
                    }
                    yield entry + (record.kind() == 0 ? 1 : 0);
                }
                case FINALLY_NORMAL -> {
                    PbcModule.ExceptionRecord record = exceptionRecord(edge.region());
                    if (record == null) {
                        yield -1;
                    }
                    Integer entry = normalHeights.get(record.protectedStart());
                    int sourceResult = edge.sourceKind() == EdgeKind.FOR_EXHAUSTION
                            ? height >= 1 ? height - 1 : -1 : resultHeight;
                    if (entry == null || sourceResult != entry) {
                        yield -2;
                    }
                    yield entry;
                }
            };
        }

        private PbcModule.ExceptionRecord exceptionRecord(int index) {
            if (index < 0 || index >= module.exceptionRecords().size()) {
                return null;
            }
            return module.exceptionRecords().get(index);
        }

        private void validateInstructionStack(FunctionInfo info, PbcInstruction instruction, int height,
                int resultHeight) {
            if (resultHeight == -2) {
                report(PbcDiagnosticCodes.EXCEPTION_HANDLER_STACK,
                        "Protected region normal exit does not preserve its entry stack height", info.id,
                        instruction.offset());
                return;
            }
            if (instruction.opcode() == PbcOpcode.RETURN && height > 1) {
                report(PbcDiagnosticCodes.TERMINAL_INVALID, "RETURN requires exactly one frame value", info.id,
                        instruction.offset());
                return;
            }
            if (resultHeight < 0) {
                report(PbcDiagnosticCodes.STACK_UNDERFLOW, "Operand stack underflow or invalid stack operand count",
                        info.id, instruction.offset());
            }
            if (instruction.opcode() == PbcOpcode.HALT && height != 0) {
                report(PbcDiagnosticCodes.TERMINAL_INVALID, "HALT requires an empty operand stack", info.id,
                        instruction.offset());
            }
            if (resultHeight > limits.maxStack()) {
                report(PbcDiagnosticCodes.STACK_LIMIT, "Instruction exceeds the operand-stack limit", info.id,
                        instruction.offset());
            }
        }

        private int instructionResultHeight(PbcInstruction instruction, int height) {
            long operand = instruction.operand();
            return switch (instruction.opcode()) {
                case LOAD_CONST, LOAD_NONE, LOAD_LOCAL, LOAD_CELL, LOAD_FREE, LOAD_GLOBAL, LOAD_BUILTIN,
                        IMPORT_MODULE, LOAD_CLASS, LOAD_SUPER -> increment(height, 1);
                case MAKE_FUNCTION -> {
                    if (module.header().formatVersion() != PbcModule.FORMAT_V2) {
                        yield increment(height, 1);
                    }
                    if (!indexValid(operand, module.signatures().size())) {
                        yield -1;
                    }
                    PbcModule.FunctionSignature signature = module.signatures().get((int) operand);
                    if (signature == null) {
                        yield -1;
                    }
                    int defaults = signature.defaultCount();
                    yield height >= defaults ? height - defaults + 1 : -1;
                }
                case POP, STORE_LOCAL, STORE_CELL, STORE_GLOBAL, STORE_CLASS_MEMBER -> decrement(height, 1);
                case BUILD_CLASS -> decrement(height, 1);
                case MAKE_METHOD -> {
                    if (!indexValid(operand, module.members().size())) {
                        yield -1;
                    }
                    PbcModule.MemberRecord member = module.members().get((int) operand);
                    if (member == null || member.functionId() < 0
                            || !indexValid(member.functionId(), module.signatures().size())) {
                        yield -1;
                    }
                    PbcModule.FunctionSignature signature = module.signatures().get((int) member.functionId());
                    if (signature == null) {
                        yield -1;
                    }
                    int defaults = signature.defaultCount();
                    yield height >= defaults ? height - defaults + 1 : -1;
                }
                case STORE_OBJECT_ATTR -> height >= 2 ? height - 2 : -1;
                case LOAD_OBJECT_ATTR -> height;
                case YIELD_VALUE -> {
                    if (module.header().formatVersion() != PbcModule.FORMAT_V2
                            || module.header().languageVersion() != PbcModule.FORMAT_V2
                            && module.header().languageVersion() != PbcModule.LANGUAGE_OOP) {
                        yield -1;
                    }
                    yield decrement(height, 1);
                }
                case AWAIT -> height >= 1 ? height : -1;
                case DUP -> height >= 1 ? increment(height, 1) : -1;
                case ROT -> height >= 2 && operand >= 2 && operand <= height ? height : -1;
                case ADD, SUB, MUL, DIV, FLOOR_DIV, MOD, POW, COMPARE_EQ, COMPARE_NE, COMPARE_LT, COMPARE_LE,
                        COMPARE_GT, COMPARE_GE, IS, IS_NOT, GET_ITEM, REMOVE_ITEM ->
                        height >= 2 ? decrement(height, 1) : -1;
                case GET_SLICE ->
                        height >= 4 ? (int) (height - 3) : -1;
                case UNPACK_SEQUENCE -> {
                    int starPosition = (int) (operand >>> 16) & 0xFFFF;
                    if (starPosition == UnpackPattern.NESTED_OPERAND_MARKER) {
                        long patternIndex = operand & 0xFFFF;
                        int count = indexValid(patternIndex, unpackLeafCounts.length)
                                ? unpackLeafCounts[(int) patternIndex] : -1;
                        yield height >= 1 && count >= 1 && height - 1 <= Integer.MAX_VALUE - count
                                ? height - 1 + count : -1;
                    }
                    int count = (int) (operand & 0xFFFF);
                    yield height >= 1 && count >= 1 && count <= 0xFFFF
                            && (starPosition == 0xFFFF || starPosition < count) ? height - 1 + count : -1;
                }
                case NEGATE, NOT, GET_ITER, ITER_NEXT -> height >= 1 ? height : -1;
                case JUMP_IF_FALSE, JUMP_IF_TRUE -> height >= 1 ? decrement(height, 1) : -1;
                case BUILD_LIST -> {
                    long needed = operand;
                    yield height >= needed ? (int) (height - needed + 1) : -1;
                }
                case BUILD_DICT -> {
                    long needed = operand * 2;
                    yield height >= needed ? (int) (height - needed + 1) : -1;
                }
                case SET_ITEM -> height >= 3 ? (int) (height - 3) : -1;
                case APPEND_LIST -> height >= 2 ? (int) (height - 2) : -1;
                case BUILD_SLICE -> height >= 3 ? (int) (height - 2) : -1;
                case FOR_ITER -> height >= 1 ? increment(height, 1) : -1;
                case CALL -> {
                    long needed = operand + 1;
                    yield height >= needed ? (int) (height - operand) : -1;
                }
                case CALL_V2 -> {
                    if (module.header().formatVersion() != PbcModule.FORMAT_V2
                            || !indexValid(operand, module.callDescriptors().size())) {
                        yield -1;
                    }
                    PbcModule.CallDescriptor descriptor = module.callDescriptors().get((int) operand);
                    if (descriptor == null) {
                        yield -1;
                    }
                    long slots = (long) descriptor.positionalCount() + descriptor.keywordCount()
                            + (descriptor.expandPositional() ? 1 : 0) + (descriptor.expandKeyword() ? 1 : 0);
                    long needed = slots + 1;
                    yield height >= needed ? (int) (height - slots) : -1;
                }
                case RETURN -> height == 1 ? 0 : -1;
                case RAISE -> height >= 1 ? decrement(height, 1) : -1;
                case HALT -> height == 0 ? 0 : -1;
                case JUMP, SETUP_EXCEPT, SETUP_FINALLY, END_FINALLY, YIELD, LOAD_ATTR -> height;
            };
        }

        private int increment(int height, int amount) {
            long result = (long) height + amount;
            return result <= Integer.MAX_VALUE ? (int) result : -1;
        }

        private int decrement(int height, int amount) {
            return height >= amount ? height - amount : -1;
        }

        private void report(String code, String message, int functionId, long offset) {
            diagnostics.report(code, message, functionId < -1 ? -1 : functionId, offset < -1 ? -1 : offset);
        }

        private void invalidate(FunctionInfo info, String code, String message, Object... ignoredLocation) {
            info.metadataValid = false;
            allFunctionsMetadataValid = false;
            report(code, message, info.id, info.function.codeOffset());
        }

        private static long saturatedAdd(long left, long right) {
            long result = left + right;
            return ((left ^ result) & (right ^ result)) < 0 ? -1 : result;
        }

        private static long saturatedMultiply(long left, long right) {
            if (left < 0 || right < 0) {
                return -1;
            }
            if (left != 0 && right > Long.MAX_VALUE / left) {
                return -1;
            }
            return left * right;
        }

        private static int boundedInt(long value) {
            return value >= 0 && value <= Integer.MAX_VALUE ? (int) value : -1;
        }

        private static boolean u32(long value) {
            return value >= 0 && value <= UINT32_MAX;
        }

        private static boolean indexValid(long index, int size) {
            return index >= 0 && index < size;
        }

        private String decodedName(long index) {
            return index >= 0 && index < decodedNames.size() ? decodedNames.get((int) index) : null;
        }

        private static int boundedSize(int actual, long limit) {
            if (actual <= 0 || limit <= 0) {
                return 0;
            }
            return (int) Math.min(actual, limit);
        }

        private int compareUtf8(PbcModule.Text left, PbcModule.Text right) {
            if (left == right) {
                return 0;
            }
            if (left == null) {
                return -1;
            }
            if (right == null) {
                return 1;
            }
            byte[] leftBytes = left.utf8View();
            byte[] rightBytes = right.utf8View();
            int common = Math.min(leftBytes.length, rightBytes.length);
            for (int index = 0; index < common; index++) {
                int comparison = Integer.compare(leftBytes[index] & 0xFF, rightBytes[index] & 0xFF);
                if (comparison != 0) {
                    return comparison;
                }
            }
            return Integer.compare(leftBytes.length, rightBytes.length);
        }

        private static final class FunctionInfo {
            private final PbcModule.Function function;
            private final int id;
            private boolean metadataValid = true;
            private boolean rangeValid = true;

            private FunctionInfo(PbcModule.Function function, int id) {
                this.function = function;
                this.id = id;
            }
        }

        private record TextInfo(String value, boolean valid) {
        }

        private record CaptureKey(int functionId, long nameIndex) {
        }

        private enum EdgeKind {
            NORMAL,
            FOR_SUCCESS,
            FOR_EXHAUSTION,
            EXCEPTION,
            FINALLY_NORMAL,
            END_FINALLY
        }

        private record Edge(long from, long to, EdgeKind kind, int region, EdgeKind sourceKind) {
            private Edge(long from, long to, EdgeKind kind, int region) {
                this(from, to, kind, region, kind);
            }
        }

        private record ActiveRegion(long end, int index) {
        }

        private record Analysis(Map<Long, Integer> heights, Set<Long> reachable, Map<Long, Integer> maximums,
                                int maximumStack) {
        }
    }
}
