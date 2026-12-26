package dev.powerup.runtime.pbc;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilerOptions;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class SyntheticSourceMapTest {
    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult result = Compiler.compile(parsed.program(),
                CompilerOptions.defaultsWithSourceMaps("main"));
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        return result.moduleOrThrow();
    }

    private static SourceMap map(PbcModule module) {
        return PbcSourceMaps.extract(module).orElseThrow();
    }

    private static int functionId(PbcModule module, String name, boolean prefix) {
        for (int index = 0; index < module.functions().size(); index++) {
            PbcModule.Function function = module.functions().get(index);
            if (function.nameIndex() == PbcModule.NO_FUNCTION) {
                continue;
            }
            String candidate = new String(module.names().get((int) function.nameIndex()).utf8(),
                    StandardCharsets.UTF_8);
            if (prefix ? candidate.startsWith(name) : candidate.equals(name)) {
                return index;
            }
        }
        throw new AssertionError("function not found: " + name);
    }

    private static PbcOpcode opcode(PbcModule module, SourceMapEntry entry) {
        return PbcOpcode.byId(module.instructionStream()[(int) entry.startOffset()] & 0xFF,
                module.header().formatVersion(), module.header().languageVersion());
    }

    private static boolean hasEntry(PbcModule module, SourceMap map, int functionId, int line,
                                    boolean synthetic, PbcOpcode opcode) {
        return map.entries().stream().anyMatch(entry -> entry.functionId() == functionId
                && entry.span().startLine() == line && entry.synthetic() == synthetic
                && (opcode == null || opcode(module, entry) == opcode));
    }

    @Test
    void ordinaryInstructionsStayUserAuthoredWhileControlFlowIsSynthetic() {
        PbcModule module = compile("def t():\n    x = 1\n    if x:\n        y = 2\n    return y\n");
        SourceMap map = map(module);
        int function = functionId(module, "t", false);
        assertTrue(hasEntry(module, map, function, 2, false, null));
        assertTrue(hasEntry(module, map, function, 3, false, null));
        assertTrue(hasEntry(module, map, function, 3, true, PbcOpcode.JUMP_IF_FALSE));
        assertTrue(hasEntry(module, map, function, 5, false, null));
    }

    @Test
    void comprehensionGeneratedFunctionAndUserElementHaveDistinctProvenance() {
        PbcModule module = compile("def t():\n    values = [x * 2 for x in [1, 2]]\n    return values\n");
        SourceMap map = map(module);
        int generated = functionId(module, "<comprehension:", true);
        int outer = functionId(module, "t", false);
        assertTrue(hasEntry(module, map, generated, 2, true, PbcOpcode.FOR_ITER));
        assertTrue(hasEntry(module, map, generated, 2, false, PbcOpcode.MUL));
        assertTrue(hasEntry(module, map, outer, 2, true, PbcOpcode.MAKE_FUNCTION));
        assertTrue(map.entries().stream().filter(entry -> entry.functionId() == generated)
                .allMatch(entry -> entry.span().startLine() >= 2));
    }

    @Test
    void lambdaWrapperAndUserBodyAreDistinguished() {
        PbcModule module = compile("def t():\n    f = lambda x: x + 1\n    return f(2)\n");
        SourceMap map = map(module);
        int generated = functionId(module, "<lambda:", true);
        int outer = functionId(module, "t", false);
        assertTrue(hasEntry(module, map, generated, 2, true, PbcOpcode.RETURN));
        assertTrue(hasEntry(module, map, generated, 2, false, PbcOpcode.ADD));
        assertTrue(hasEntry(module, map, outer, 2, true, PbcOpcode.MAKE_FUNCTION));
    }

    @Test
    void generatorAnchorRetainsSyntheticSourceSpan() {
        PbcModule module = compile("def gen():\n    return\n    yield 2\n");
        SourceMap map = map(module);
        int generated = functionId(module, "gen", false);
        assertTrue(hasEntry(module, map, generated, 1, true, PbcOpcode.YIELD_VALUE));
        assertTrue(map.entries().stream().filter(entry -> entry.functionId() == generated)
                .filter(SourceMapEntry::synthetic)
                .allMatch(entry -> entry.span().startLine() == 1));
    }
}
