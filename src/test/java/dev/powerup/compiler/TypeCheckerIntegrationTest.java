package dev.powerup.compiler;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import org.junit.jupiter.api.Test;

class TypeCheckerIntegrationTest {
    @Test
    void typeCheckerRunsThroughNormalCompilationPath() {
        CompilationResult result = compile("value: int = \"hello\"\n");
        assertTrue(result.hasErrors(), "Expected type check error through normal compilation");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("TYPE_CHECK_FAILED")),
                "Expected TYPE_CHECK_FAILED diagnostic, got: " + result.diagnostics());
    }

    @Test
    void correctAnnotatedProgramCompiles() {
        CompilationResult result = compile("value: int = 10\n");
        assertFalse(result.hasErrors(), "Expected successful compilation: " + result.diagnostics());
    }

    @Test
    void unannotatedDynamicProgramCompiles() {
        CompilationResult result = compile("value = 10\nvalue = \"hello\"\n");
        assertFalse(result.hasErrors(), "Unannotated dynamic program should compile: "
                + result.diagnostics());
    }

    @Test
    void unknownValueDoesNotCauseFalsePositive() {
        CompilationResult result = compile("def getDynamic():\n    return 42\n"
                + "value = getDynamic()\nvalue: int = value\n");
        assertFalse(result.hasErrors(), "Unknown values should not cause false positives: "
                + result.diagnostics());
    }

    @Test
    void unionTypeMismatchIsReported() {
        CompilationResult result = compile("value: int | str = True\n");
        assertTrue(result.hasErrors(), "Expected union type mismatch");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("TYPE_CHECK_FAILED")));
    }

    @Test
    void nullableTypeMismatchIsReported() {
        CompilationResult result = compile("value: int | None = \"hello\"\n");
        assertTrue(result.hasErrors(), "Expected nullable type mismatch");
    }

    @Test
    void correctUnionAssignmentCompiles() {
        CompilationResult result = compile("value: int | str = 42\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
    }

    private static CompilationResult compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertFalse(lexed.hasErrors(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        Program program = parsed.program();
        return Compiler.compile(program);
    }
}
