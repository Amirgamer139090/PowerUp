package dev.powerup.runtime.pbc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Attaches, extracts, and strips the optional source-map PBC section.
 *
 * <p>The source map travels in the generic optional-section mechanism ({@code flags = 2},
 * {@code elementCount = 0}), so PBC V1 and V2 decoding semantics are unchanged and modules without
 * the section execute exactly as before. Attaching and stripping rebuild the section directory in
 * canonical order with contiguous offsets, as required by {@link PbcVerifier}. Every entry is
 * validated against the module's instruction stream: the function must exist, the range must lie
 * inside the function's code range, and both range boundaries must be instruction boundaries.</p>
 */
public final class PbcSourceMaps {
    private PbcSourceMaps() {
    }

    public static boolean hasSourceMap(PbcModule module) {
        Objects.requireNonNull(module, "module");
        return module.optionalSectionPayloads().containsKey(PbcModule.SECTION_SOURCE_MAP);
    }

    public static PbcModule attach(PbcModule module, SourceMap map) {
        return attach(module, map, SourceMapLimits.defaults());
    }

    public static PbcModule attach(PbcModule module, SourceMap map, SourceMapLimits limits) {
        Objects.requireNonNull(module, "module");
        Objects.requireNonNull(map, "map");
        Objects.requireNonNull(limits, "limits");
        if (hasSourceMap(module)) {
            throw new SourceMapException("SOURCE_MAP_DUPLICATE",
                    "Module already carries a source-map section", -1);
        }
        validateAgainstInstructionStream(module, map);
        byte[] payload = SourceMapCodec.encode(map, limits);
        List<PbcModule.Section> sections = new ArrayList<>(module.sections());
        sections.add(new PbcModule.Section(PbcModule.SECTION_SOURCE_MAP, 2, 0, payload.length, 0, 0));
        Map<Integer, byte[]> payloads = new HashMap<>(module.optionalSectionPayloads());
        payloads.put(PbcModule.SECTION_SOURCE_MAP, payload);
        return rebuild(module, sections, payloads);
    }

    /**
     * Extracts and strictly validates the source map of a module.
     *
     * @return the decoded map, or empty when the module carries no source-map section
     * @throws SourceMapException when the section is malformed or inconsistent with the code
     */
    public static Optional<SourceMap> extract(PbcModule module) {
        Objects.requireNonNull(module, "module");
        return extract(module, SourceMapLimits.defaults());
    }

    public static Optional<SourceMap> extract(PbcModule module, SourceMapLimits limits) {
        Objects.requireNonNull(module, "module");
        Objects.requireNonNull(limits, "limits");
        byte[] payload = module.optionalSectionPayloads().get(PbcModule.SECTION_SOURCE_MAP);
        if (payload == null) {
            return Optional.empty();
        }
        SourceMap map = SourceMapCodec.decode(payload, limits);
        validateAgainstInstructionStream(module, map);
        return Optional.of(map);
    }

    /** Returns a copy of the module without source-map metadata, for release artifacts. */
    public static PbcModule strip(PbcModule module) {
        Objects.requireNonNull(module, "module");
        if (!hasSourceMap(module)) {
            return module;
        }
        List<PbcModule.Section> sections = new ArrayList<>();
        for (PbcModule.Section section : module.sections()) {
            if (section.id() != PbcModule.SECTION_SOURCE_MAP) {
                sections.add(section);
            }
        }
        Map<Integer, byte[]> payloads = new HashMap<>(module.optionalSectionPayloads());
        payloads.remove(PbcModule.SECTION_SOURCE_MAP);
        return rebuild(module, sections, payloads);
    }

    private static PbcModule rebuild(PbcModule module, List<PbcModule.Section> sections,
                                     Map<Integer, byte[]> payloads) {
        sections.sort(Comparator.comparingInt(PbcModule.Section::id));
        long headerSize = 32L + 20L * sections.size();
        long offset = headerSize;
        List<PbcModule.Section> laidOut = new ArrayList<>(sections.size());
        for (PbcModule.Section section : sections) {
            laidOut.add(new PbcModule.Section(section.id(), section.flags(), offset,
                    section.length(), section.elementCount(), section.crc32()));
            offset = Math.addExact(offset, section.length());
        }
        long fileSize = Math.addExact(offset, 8L);
        PbcModule.Header old = module.header();
        PbcModule.Header header = new PbcModule.Header(old.formatVersion(), old.languageVersion(),
                old.compilerVersion(), old.reserved16(), old.featureFlags(), headerSize,
                sections.size(), old.directoryEntrySize(), old.reserved32a(), old.reserved32b());
        return new PbcModule(header, fileSize, laidOut, module.constants(), module.names(),
                module.functions(), module.moduleRequirements(), module.exceptionRecords(),
                module.instructionStream(), module.instructionCount(), payloads, module.signatures(),
                module.callDescriptors(), module.classes(), module.members());
    }

    private static void validateAgainstInstructionStream(PbcModule module, SourceMap map) {
        Map<Integer, Set<Long>> boundaries = new HashMap<>();
        for (SourceMapEntry entry : map.entries()) {
            if (entry.functionId() >= module.functions().size()) {
                throw new SourceMapException("SOURCE_MAP_FUNCTION",
                        "Source-map entry references unknown function " + entry.functionId(),
                        entry.startOffset());
            }
            PbcModule.Function function = module.functions().get(entry.functionId());
            long codeStart = function.codeOffset();
            long codeEnd = codeStart + function.codeLength();
            if (entry.startOffset() < codeStart || entry.endOffset() > codeEnd) {
                throw new SourceMapException("SOURCE_MAP_RANGE", "Source-map entry range is outside "
                        + "function " + entry.functionId() + " code", entry.startOffset());
            }
            Set<Long> functionBoundaries = boundaries.computeIfAbsent(entry.functionId(),
                    id -> instructionBoundaries(module, function));
            if (!functionBoundaries.contains(entry.startOffset())
                    || !functionBoundaries.contains(entry.endOffset())) {
                throw new SourceMapException("SOURCE_MAP_ALIGNMENT", "Source-map entry boundaries "
                        + "are not instruction boundaries in function " + entry.functionId(),
                        entry.startOffset());
            }
        }
    }

    private static Set<Long> instructionBoundaries(PbcModule module, PbcModule.Function function) {
        byte[] code = module.instructionStreamView();
        int offset = Math.toIntExact(function.codeOffset());
        int end = Math.toIntExact(function.codeOffset() + function.codeLength());
        Set<Long> result = new HashSet<>();
        while (offset < end) {
            result.add((long) offset);
            PbcOpcode opcode = PbcOpcode.byId(code[offset] & 0xFF,
                    module.header().formatVersion(), module.header().languageVersion());
            if (opcode == null) {
                throw new SourceMapException("SOURCE_MAP_INVALID", "Unknown opcode while validating "
                        + "source-map boundaries", offset);
            }
            offset += 1 + opcode.operandBytes();
        }
        result.add((long) end);
        return result;
    }
}
