package dev.powerup.runtime.pbc;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;

class PbcCodecTest {
    @Test
    void compiledModuleRoundTripsCanonically() {
        PbcModule module = compile("x = 2\ndef add(a):\n    return a + x\nresult = add(3)\n");
        PbcEncodingResult encoded = PbcCodec.encode(module);
        assertTrue(encoded.isSuccess(), encoded.diagnostics().toString());
        byte[] bytes = encoded.bytesOrThrow();
        assertArrayEquals(bytes, PbcCodec.encode(module).bytesOrThrow());

        PbcDecodingResult decoded = PbcCodec.decode(bytes);
        assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
        assertArrayEquals(bytes, PbcCodec.encode(decoded.moduleOrThrow()).bytesOrThrow());
        assertArrayEquals(module.instructionStream(), decoded.moduleOrThrow().instructionStream());
        assertEquals(module.constants().size(), decoded.moduleOrThrow().constants().size());
        assertEquals(module.functions().size(), decoded.moduleOrThrow().functions().size());
    }

    @Test
    void optionalSectionsSurviveRoundTrip() {
        PbcModule module = withOptionalSections(compile("x = 1\n"));
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        byte[] bytes = PbcCodec.encode(module).bytesOrThrow();
        PbcDecodingResult decoded = PbcCodec.decode(bytes);
        assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
        PbcModule restored = decoded.moduleOrThrow();
        assertArrayEquals(new byte[] {1, 2, 3}, restored.optionalSectionPayloads().get(7));
        assertArrayEquals(new byte[] {4, 5}, restored.optionalSectionPayloads().get(0x100));
        assertArrayEquals(bytes, PbcCodec.encode(restored).bytesOrThrow());
    }

    @Test
    void crcAndTruncationAreRejected() {
        byte[] bytes = PbcCodec.encode(compile("x = 1\n")).bytesOrThrow();
        byte[] corrupted = bytes.clone();
        PbcModule module = PbcCodec.decode(bytes).moduleOrThrow();
        corrupted[(int) module.sections().get(0).offset()] ^= 1;
        PbcDecodingResult crcFailure = PbcCodec.decode(corrupted);
        assertFalse(crcFailure.isSuccess());
        assertTrue(crcFailure.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals(
                PbcDiagnosticCodes.CRC_MISMATCH)));

        PbcDecodingResult truncated = PbcCodec.decode(Arrays.copyOf(bytes, bytes.length - 1));
        assertFalse(truncated.isSuccess());
        assertFalse(truncated.diagnostics().isEmpty());
    }

    @Test
    void invalidUtf8IsRejectedAfterCrcRepair() {
        byte[] bytes = PbcCodec.encode(compile("x = 1\n")).bytesOrThrow();
        PbcModule module = PbcCodec.decode(bytes).moduleOrThrow();
        PbcModule.Section names = section(module, 2);
        bytes[(int) names.offset() + 4] = (byte) 0xFF;
        repairCrcs(bytes);
        PbcDecodingResult result = PbcCodec.decode(bytes);
        assertFalse(result.isSuccess());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals(
                PbcDiagnosticCodes.UTF8_INVALID)));
    }

    @Test
    void malformedInstructionIsRejectedAfterCrcRepair() {
        byte[] bytes = PbcCodec.encode(compile("x = 1\n")).bytesOrThrow();
        PbcModule module = PbcCodec.decode(bytes).moduleOrThrow();
        bytes[(int) section(module, 6).offset()] = 0;
        repairCrcs(bytes);
        PbcDecodingResult result = PbcCodec.decode(bytes);
        assertFalse(result.isSuccess());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals(
                PbcDiagnosticCodes.OPCODE_UNKNOWN)));
    }

    @Test
    void structurallyDecodedModuleStillRequiresVerifierSuccess() {
        byte[] bytes = PbcCodec.encode(compile("x = 1\n")).bytesOrThrow();
        PbcModule module = PbcCodec.decode(bytes).moduleOrThrow();
        putU32(bytes, (int) section(module, 3).offset() + 40, 999);
        repairCrcs(bytes);
        PbcDecodingResult result = PbcCodec.decode(bytes);
        assertFalse(result.isSuccess());
        assertTrue(result.module().isPresent());
        assertTrue(result.verification().isPresent());
        assertFalse(result.verification().orElseThrow().isValid());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().startsWith("PBC_")));
    }

    @Test
    void invalidSectionBoundsAreRejected() {
        byte[] bytes = PbcCodec.encode(compile("x = 1\n")).bytesOrThrow();
        int sectionCount = u16(bytes, 20);
        int firstDirectory = 32;
        putU32(bytes, firstDirectory + 4, 0xFFFFFFF0L);
        repairFooterCrc(bytes);
        PbcDecodingResult result = PbcCodec.decode(bytes);
        assertFalse(result.isSuccess());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals(
                PbcDiagnosticCodes.SECTION_INVALID)));
        assertTrue(sectionCount >= 6);
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        Program program = parsed.program();
        CompilationResult compiled = Compiler.compile(program);
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        return compiled.moduleOrThrow();
    }

    private static PbcModule withOptionalSections(PbcModule base) {
        List<PbcModule.Section> specifications = new ArrayList<>(base.sections());
        specifications.add(new PbcModule.Section(7, 2, 0, 3, 0, 0));
        specifications.add(new PbcModule.Section(0x100, 2, 0, 2, 0, 0));
        specifications.sort(Comparator.comparingInt(PbcModule.Section::id));
        long headerSize = 32L + 20L * specifications.size();
        long offset = headerSize;
        List<PbcModule.Section> sections = new ArrayList<>();
        for (PbcModule.Section section : specifications) {
            sections.add(new PbcModule.Section(section.id(), section.flags(), offset, section.length(),
                    section.elementCount(), 0));
            offset += section.length();
        }
        PbcModule.Header header = base.header();
        PbcModule.Header updated = new PbcModule.Header(header.formatVersion(), header.languageVersion(),
                header.compilerVersion(), header.reserved16(), header.featureFlags() | 0x10, headerSize,
                specifications.size(), header.directoryEntrySize(), header.reserved32a(), header.reserved32b());
        return new PbcModule(updated, offset + 8, sections, base.constants(), base.names(), base.functions(),
                base.moduleRequirements(), base.exceptionRecords(), base.instructionStream(), base.instructionCount(),
                Map.of(7, new byte[] {1, 2, 3}, 0x100, new byte[] {4, 5}));
    }

    private static PbcModule.Section section(PbcModule module, int id) {
        return module.sections().stream().filter(section -> section.id() == id).findFirst().orElseThrow();
    }

    private static void repairCrcs(byte[] bytes) {
        int sectionCount = u16(bytes, 20);
        for (int index = 0; index < sectionCount; index++) {
            int entry = 32 + index * 20;
            long offset = u32(bytes, entry + 4);
            long length = u32(bytes, entry + 8);
            CRC32 crc = new CRC32();
            crc.update(bytes, (int) offset, (int) length);
            putU32(bytes, entry + 16, crc.getValue());
        }
        repairFooterCrc(bytes);
    }

    private static void repairFooterCrc(byte[] bytes) {
        int footer = bytes.length - 8;
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, footer + 4);
        putU32(bytes, footer + 4, crc.getValue());
    }

    private static int u16(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF) << 8 | bytes[offset + 1] & 0xFF;
    }

    private static long u32(byte[] bytes, int offset) {
        return (long) (bytes[offset] & 0xFF) << 24 | (long) (bytes[offset + 1] & 0xFF) << 16
                | (long) (bytes[offset + 2] & 0xFF) << 8 | (long) (bytes[offset + 3] & 0xFF);
    }

    private static void putU32(byte[] bytes, int offset, long value) {
        bytes[offset] = (byte) (value >>> 24);
        bytes[offset + 1] = (byte) (value >>> 16);
        bytes[offset + 2] = (byte) (value >>> 8);
        bytes[offset + 3] = (byte) value;
    }
}
