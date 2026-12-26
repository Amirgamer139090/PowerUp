package dev.powerup.tooling.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.tooling.lang.LanguageService.Analysis;
import dev.powerup.tooling.lang.LanguageService.CompletionResult;
import dev.powerup.tooling.lang.LanguageService.ToolEdit;
import dev.powerup.tooling.lsp.LspPositions;
import java.util.List;
import org.junit.jupiter.api.Test;

class LanguageServiceTest {
    private final LanguageService service = new LanguageService();

    private static Analysis analyze(String source) {
        return new LanguageService().analyze("file:///test.pu", source);
    }

    private static int offset(String source, int line, int character) {
        int result = LspPositions.offsetAt(source, new LspPositions.Position(line, character));
        assertTrue(result >= 0);
        return result;
    }

    @Test
    void frontendDiagnosticsCoverLexerParserAndValidation() {
        Analysis lexical = analyze("x = $\n");
        assertTrue(lexical.diagnostics().stream().anyMatch(item -> item.code().equals("ILLEGAL_CHARACTER")));
        Analysis parser = analyze("def broken(:\n");
        assertFalse(parser.diagnostics().isEmpty());
        assertTrue(parser.diagnostics().stream().anyMatch(item -> item.code().equals("INVALID_PARAMETER")));
        Analysis validation = analyze("return 1\n");
        assertTrue(validation.diagnostics().stream().anyMatch(item -> item.code().equals("RETURN_OUTSIDE_FUNCTION")
                || item.code().equals("VALIDATION_FAILED")));
    }

    @Test
    void definitionReferencesAndRenameRespectShadowing() {
        String source = "x = 1\ndef f(x):\n    return x\ny = x\n";
        Analysis analysis = analyze(source);
        assertTrue(analysis.isUsable(), analysis.diagnostics().toString());
        int parameterUse = source.indexOf("return x") + 7;
        assertEquals(2, service.rename(analysis, parameterUse, "renamed").size());
        List<ToolEdit> edits = service.rename(analysis, parameterUse, "renamed");
        assertTrue(edits.stream().allMatch(edit -> edit.newText().equals("renamed")));
        assertEquals(2, service.references(analysis, parameterUse).size());
        int moduleUse = source.lastIndexOf("x");
        assertEquals(1, service.definition(analysis, moduleUse).size());
        assertThrows(IllegalArgumentException.class, () -> service.rename(analysis, 0, "not valid"));
    }

    @Test
    void completionUsesVisibleScopeAndStandardExports() {
        String source = "def outer():\n"
                + "    visible = 1\n"
                + "    def inner():\n"
                + "        hidden = 2\n"
                + "    result = 0\n";
        Analysis analysis = analyze(source);
        CompletionResult outer = service.completion(analysis, offset(source, 4, 12));
        assertTrue(outer.items().stream().anyMatch(item -> item.label().equals("visible")));
        assertTrue(outer.items().stream().noneMatch(item -> item.label().equals("hidden")));
        CompletionResult members = service.completion(analysis, source.indexOf("result = ") + 9);
        assertTrue(members.items().stream().anyMatch(item -> item.label().equals("def") || item.label().equals("visible")));
        String math = "import math\nvalue = math.fl\n";
        CompletionResult mathCompletion = service.completion(analyze(math), math.indexOf("math.fl") + 7);
        assertTrue(mathCompletion.items().stream().anyMatch(item -> item.label().equals("floor")));
    }

    @Test
    void hoverAndSignatureHelpUseResolverMetadata() {
        String source = "def add(a, b):\n    return a + b\nresult = add(1, 2)\n";
        Analysis analysis = analyze(source);
        assertTrue(analysis.isUsable(), analysis.diagnostics().toString());
        int call = source.indexOf("add(1");
        assertTrue(service.hover(analysis, call).orElseThrow().markdown().contains("add(a, b)"));
        var signature = service.signatureHelp(analysis, source.indexOf("1, 2") + 3).orElseThrow();
        assertEquals("add(a, b)", signature.label());
        assertEquals(List.of("a", "b"), signature.parameters());
        assertEquals(1, signature.activeParameter());
    }

    @Test
    void documentSymbolsAndExportsAreDeterministic() {
        String source = "def second():\n    return 2\ndef first():\n    return 1\nexport second, first\n";
        Analysis analysis = analyze(source);
        var symbols = service.documentSymbols(analysis);
        assertEquals("second", symbols.get(0).name());
        assertEquals("first", symbols.get(1).name());
        assertEquals(java.util.Set.of("second", "first"), service.exportedSymbols(analysis));
    }

    @Test
    void formatterIsSafeAndIdempotent() {
        String source = "x = 1   \n# keep comment   \ny = \"a  b\"  \n";
        String formatted = SourceFormatter.format(source);
        assertEquals("x = 1\n# keep comment   \ny = \"a  b\"\n", formatted);
        assertEquals(formatted, SourceFormatter.format(formatted));
        assertTrue(SourceFormatter.isIdempotent(source));
        String malformed = "def broken(:   \n";
        assertEquals(malformed, SourceFormatter.format(malformed));
    }

    @Test
    void unicodePositionsUseUtf16Columns() {
        String source = "x = \"😀\"\ny = 2\n";
        LspPositions.Position position = LspPositions.positionAt(source, source.indexOf("😀") + 2);
        assertEquals(0, position.line());
        assertEquals(7, position.character());
        assertEquals(source.indexOf("😀") + 2,
                LspPositions.offsetAt(source, new LspPositions.Position(0, 7)));
        assertEquals(-1, LspPositions.offsetAt(source, new LspPositions.Position(0, 6)));
    }
}
