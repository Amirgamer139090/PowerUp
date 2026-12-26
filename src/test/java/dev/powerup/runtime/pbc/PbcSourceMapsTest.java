package dev.powerup.runtime.pbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilerOptions;
import dev.powerup.language.BuiltinRegistry;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.SourceSpan;
import dev.powerup.runtime.vm.VmExecutionResult;
import dev.powerup.runtime.vm.VirtualMachine;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PbcSourceMapsTest {
    private static final String SOURCE = "def add(a, b):\n    return a + b\nresult = add(20, 22)\n";

    private static PbcModule compile(String source, boolean sourceMaps) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        CompilerOptions options = sourceMaps
                ? CompilerOptions.defaultsWithSourceMaps("main")
                : new CompilerOptions(BuiltinRegistry.defaults(), PbcVerificationProfile.defaults(), 64);
        CompilationResult result = Compiler.compile(parsed.program(), options);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        return result.moduleOrThrow();
    }

    @Test
    void modulesWithoutSourceMapsAreUnchangedAndExecutable() {
        PbcModule module = compile(SOURCE, false);
        assertFalse(PbcSourceMaps.hasSourceMap(module));
        assertTrue(PbcSourceMaps.extract(module).isEmpty());
        assertTrue(PbcCodec.encode(module).isSuccess());
        VmExecutionResult result = VirtualMachine.execute(module);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
    }

    @Test
    void compilerEmitsSourceMapSectionForV1Modules() {
        PbcModule module = compile(SOURCE, true);
        assertEquals(PbcModule.FORMAT_V1, module.header().formatVersion());
        assertTrue(PbcSourceMaps.hasSourceMap(module));
        SourceMap map = PbcSourceMaps.extract(module).orElseThrow();
        assertEquals("main", map.sourceId());
        assertFalse(map.entries().isEmpty());
        assertTrue(map.lookup(0, 0).isPresent());
        assertEquals(1, map.lookup(0, 0).orElseThrow().span().startLine());
        assertTrue(PbcCodec.encode(module).isSuccess());
        VmExecutionResult result = VirtualMachine.execute(module);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
    }

    @Test
    void sourceMapsSurvivePbcEncodeDecodeRoundTrip() {
        PbcModule module = compile(SOURCE, true);
        PbcEncodingResult encoded = PbcCodec.encode(module);
        assertTrue(encoded.isSuccess(), encoded.diagnostics().toString());
        PbcDecodingResult decoded = PbcCodec.decode(encoded.bytesOrThrow());
        assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
        SourceMap map = PbcSourceMaps.extract(decoded.moduleOrThrow()).orElseThrow();
        assertEquals(PbcSourceMaps.extract(module).orElseThrow().entries().size(), map.entries().size());
        VmExecutionResult result = VirtualMachine.execute(decoded.moduleOrThrow());
        assertTrue(result.isSuccess(), result.diagnostics().toString());
    }

    @Test
    void v2ModulesCarrySourceMapsToo() {
        String asyncSource = "async def work():\n    return 1\nresult = await work()\n";
        PbcModule module = compile(asyncSource, true);
        assertEquals(PbcModule.FORMAT_V2, module.header().formatVersion());
        assertTrue(PbcSourceMaps.extract(module).isPresent());
        assertTrue(PbcCodec.encode(module).isSuccess());
        VmExecutionResult result = VirtualMachine.execute(module);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
    }

    @Test
    void stripRemovesMetadataAndPreservesExecution() {
        PbcModule module = compile(SOURCE, true);
        PbcModule stripped = PbcSourceMaps.strip(module);
        assertFalse(PbcSourceMaps.hasSourceMap(stripped));
        assertEquals(module.instructionStream().length, stripped.instructionStream().length);
        assertTrue(PbcCodec.encode(stripped).isSuccess());
        VmExecutionResult result = VirtualMachine.execute(stripped);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(stripped, PbcSourceMaps.strip(stripped));
    }

    @Test
    void attachExtractAndDuplicateProtection() {
        PbcModule module = compile(SOURCE, false);
        PbcModule.Function function = module.functions().get(0);
        byte[] code = module.instructionStream();
        int start = Math.toIntExact(function.codeOffset());
        PbcOpcode first = PbcOpcode.byId(code[start] & 0xFF, module.header().formatVersion(),
                module.header().languageVersion());
        int length = 1 + first.operandBytes();
        SourceSpan span = SourceSpan.fromLocation("main", 0,
                new dev.powerup.language.SourceLocation(0, 1, 1));
        SourceMap map = new SourceMap("main", List.of(new SourceMapEntry(0, function.codeOffset(),
                function.codeOffset() + length, span)));
        PbcModule attached = PbcSourceMaps.attach(module, map);
        assertTrue(PbcSourceMaps.extract(attached).isPresent());
        assertTrue(PbcCodec.encode(attached).isSuccess());
        assertThrows(SourceMapException.class, () -> PbcSourceMaps.attach(attached, map));
    }

    @Test
    void inconsistentEntriesAreRejected() {
        PbcModule module = compile(SOURCE, false);
        SourceSpan span = SourceSpan.fromLocation("main", 0,
                new dev.powerup.language.SourceLocation(0, 1, 1));
        SourceMap unknownFunction = new SourceMap("main",
                List.of(new SourceMapEntry(99, 0, 1, span)));
        assertThrows(SourceMapException.class, () -> PbcSourceMaps.attach(module, unknownFunction));
        PbcModule.Function function = module.functions().get(0);
        SourceMap outOfRange = new SourceMap("main", List.of(new SourceMapEntry(0,
                function.codeOffset() + function.codeLength(), function.codeOffset()
                        + function.codeLength() + 1, span)));
        assertThrows(SourceMapException.class, () -> PbcSourceMaps.attach(module, outOfRange));
    }

    @Test
    void misalignedBoundariesAreRejected() {
        PbcModule module = compile(SOURCE, false);
        PbcModule.Function function = module.functions().get(0);
        byte[] code = module.instructionStream();
        int start = Math.toIntExact(function.codeOffset());
        PbcOpcode first = PbcOpcode.byId(code[start] & 0xFF, module.header().formatVersion(),
                module.header().languageVersion());
        int length = 1 + first.operandBytes();
        org.junit.jupiter.api.Assumptions.assumeTrue(length > 1,
                "first instruction is a single byte; alignment case not applicable");
        SourceSpan span = SourceSpan.fromLocation("main", 0,
                new dev.powerup.language.SourceLocation(0, 1, 1));
        SourceMap misaligned = new SourceMap("main", List.of(new SourceMapEntry(0, start, start + 1,
                span)));
        assertThrows(SourceMapException.class, () -> PbcSourceMaps.attach(module, misaligned));
    }

    @Test
    void nestedFunctionsAndGeneratedNodesCarryProvenance() {
        String source = "def outer():\n"
                + "    def inner():\n"
                + "        return 1\n"
                + "    return inner\n"
                + "def gen():\n"
                + "    return\n"
                + "    yield 2\n";
        PbcModule module = compile(source, true);
        SourceMap map = PbcSourceMaps.extract(module).orElseThrow();
        assertTrue(map.functionIds().size() >= 3, "expected module and nested function entries");
        assertTrue(map.entries().stream().anyMatch(SourceMapEntry::synthetic),
                "expected synthetic generator-anchor entries");
        assertTrue(map.entries().stream().anyMatch(entry -> !entry.synthetic()));
    }

    @Test
    void malformedStoredSectionDoesNotBreakExtractionContract() {
        PbcModule module = compile(SOURCE, true);
        java.util.Map<Integer, byte[]> payloads = new java.util.HashMap<>(module.optionalSectionPayloads());
        payloads.put(PbcModule.SECTION_SOURCE_MAP, new byte[] {1, 2, 3});
        List<PbcModule.Section> sections = new java.util.ArrayList<>(module.sections());
        PbcModule corrupt = new PbcModule(module.header(), module.fileSize(), sections,
                module.constants(), module.names(), module.functions(), module.moduleRequirements(),
                module.exceptionRecords(), module.instructionStream(), module.instructionCount(),
                payloads, module.signatures(), module.callDescriptors(), module.classes(),
                module.members());
        assertThrows(SourceMapException.class, () -> PbcSourceMaps.extract(corrupt));
        Optional<SourceMap> valid = PbcSourceMaps.extract(module);
        assertTrue(valid.isPresent());
    }
}
