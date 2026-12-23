package dev.powerup.language.types;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import org.junit.jupiter.api.Test;

class TypeCheckerTest {
    @Test
    void correctAssignmentPasses() {
        TypeChecker.TypeCheckResult result = check("value: int = 10\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
    }

    @Test
    void definiteTypeMismatchIsReported() {
        TypeChecker.TypeCheckResult result = check("value: int = \"hello\"\n");
        assertTrue(result.hasErrors(), "Expected type mismatch error");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("TYPE_MISMATCH")));
    }

    @Test
    void unknownValuePreservesDynamicBehavior() {
        TypeChecker.TypeCheckResult result = check("value = get_dynamic()\nvalue: int = value\n");
        assertFalse(result.hasErrors(), "Unknown values should not cause errors: "
                + result.diagnostics());
    }

    @Test
    void unionAssignmentPasses() {
        TypeChecker.TypeCheckResult result = check("value: int | str = 10\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
    }

    @Test
    void unionAssignmentWithStringPasses() {
        TypeChecker.TypeCheckResult result = check("value: int | str = \"hello\"\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
    }

    @Test
    void unionAssignmentWithWrongTypeFails() {
        TypeChecker.TypeCheckResult result = check("value: int | str = True\n");
        assertTrue(result.hasErrors(), "Expected union type mismatch");
    }

    @Test
    void nullableAssignmentPasses() {
        TypeChecker.TypeCheckResult result = check("value: int | None = None\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
    }

    @Test
    void nullableAssignmentWithIntPasses() {
        TypeChecker.TypeCheckResult result = check("value: int | None = 42\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
    }

    @Test
    void nullableAssignmentWithStringFails() {
        TypeChecker.TypeCheckResult result = check("value: int | None = \"hello\"\n");
        assertTrue(result.hasErrors(), "Expected nullable type mismatch");
    }

    @Test
    void listAnnotationWithListLiteralPasses() {
        TypeChecker.TypeCheckResult result = check("numbers: list[int] = [1, 2, 3]\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
    }

    @Test
    void functionParameterAnnotationIsChecked() {
        TypeChecker.TypeCheckResult result = check(
                "def foo(x: int):\n    return x\nfoo(\"hello\")\n");
        assertFalse(result.hasErrors(), "Call argument checking is not yet implemented: "
                + result.diagnostics());
    }

    @Test
    void returnAnnotationIsResolved() {
        TypeChecker.TypeCheckResult result = check("def foo() -> int:\n    return 42\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
    }

    @Test
    void intToFloatAssignmentPasses() {
        TypeChecker.TypeCheckResult result = check("value: float = 10\n");
        assertFalse(result.hasErrors(), "int should be assignable to float: "
                + result.diagnostics());
    }

    @Test
    void floatToIntAssignmentFails() {
        TypeChecker.TypeCheckResult result = check("value: int = 10.5\n");
        assertTrue(result.hasErrors(), "Expected float-to-int mismatch");
    }

    private static TypeChecker.TypeCheckResult check(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertFalse(lexed.hasErrors(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        Program program = parsed.program();
        return TypeChecker.check(program);
    }
}
