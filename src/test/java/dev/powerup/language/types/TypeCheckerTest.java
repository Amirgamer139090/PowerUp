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
                "def foo(x: int):\n    return x\nfoo(42)\n");
        assertFalse(result.hasErrors(), "Valid call should pass: "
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

    @Test
    void correctReturnTypePasses() {
        TypeChecker.TypeCheckResult result = check("def foo() -> int:\n    return 42\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
    }

    @Test
    void wrongReturnTypeIsReported() {
        TypeChecker.TypeCheckResult result = check("def foo() -> int:\n    return \"hello\"\n");
        assertTrue(result.hasErrors(), "Expected return type mismatch");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("RETURN_TYPE_MISMATCH")));
    }

    @Test
    void implicitNoneReturnWithNoneAnnotationPasses() {
        TypeChecker.TypeCheckResult result = check("def foo() -> None:\n    pass\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
    }

    @Test
    void implicitNoneReturnWithIntAnnotationFails() {
        TypeChecker.TypeCheckResult result = check("def foo() -> int:\n    pass\n");
        assertTrue(result.hasErrors(), "Expected return type mismatch for implicit None");
    }

    @Test
    void correctCallArgumentsPass() {
        TypeChecker.TypeCheckResult result = check(
                "def foo(x: int):\n    return x\nfoo(42)\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
    }

    @Test
    void wrongCallArgumentIsReported() {
        TypeChecker.TypeCheckResult result = check(
                "def foo(x: int):\n    return x\nfoo(\"hello\")\n");
        assertTrue(result.hasErrors(), "Expected argument type mismatch");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("ARGUMENT_TYPE_MISMATCH")));
    }

    @Test
    void unionCallArgumentAcceptsEitherType() {
        TypeChecker.TypeCheckResult result = check(
                "def foo(x: int | str):\n    return x\nfoo(42)\nfoo(\"hello\")\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
    }

    @Test
    void unionCallArgumentRejectsWrongType() {
        TypeChecker.TypeCheckResult result = check(
                "def foo(x: int | str):\n    return x\nfoo(True)\n");
        assertTrue(result.hasErrors(), "Expected argument type mismatch for union");
    }

    @Test
    void unknownFunctionCallDoesNotCauseFalsePositive() {
        TypeChecker.TypeCheckResult result = check("result = unknownFunc(\"hello\")\n");
        assertFalse(result.hasErrors(), "Unknown function calls should not cause errors: "
                + result.diagnostics());
    }

    @Test
    void keywordArgumentMatchingPasses() {
        TypeChecker.TypeCheckResult result = check(
                "def foo(a: int, b: str):\n    return a\nfoo(a=42, b=\"hello\")\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
    }

    @Test
    void keywordArgumentTypeMismatchFails() {
        TypeChecker.TypeCheckResult result = check(
                "def foo(a: int):\n    return a\nfoo(a=\"hello\")\n");
        assertTrue(result.hasErrors(), "Expected keyword argument type mismatch");
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.code().equals("ARGUMENT_TYPE_MISMATCH")));
    }

    @Test
    void unexpectedKeywordArgumentFails() {
        TypeChecker.TypeCheckResult result = check(
                "def foo(a: int):\n    return a\nfoo(b=42)\n");
        assertTrue(result.hasErrors(), "Expected unexpected keyword argument error");
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.code().equals("UNEXPECTED_KEYWORD_ARGUMENT")));
    }

    @Test
    void positionalAndKeywordDuplicateFails() {
        TypeChecker.TypeCheckResult result = check(
                "def foo(a: int):\n    return a\nfoo(42, a=42)\n");
        assertTrue(result.hasErrors(), "Expected duplicate argument error");
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.code().equals("DUPLICATE_ARGUMENT")));
    }

    @Test
    void methodOverrideReturnTypeMismatchFails() {
        TypeChecker.TypeCheckResult result = check(
                "class Base:\n    def get(self) -> int:\n        return 1\n"
                + "class Child(Base):\n    def get(self) -> str:\n        return \"hi\"\n");
        assertTrue(result.hasErrors(), "Expected override return type mismatch");
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.code().equals("OVERRIDE_RETURN_TYPE_MISMATCH")));
    }

    @Test
    void methodOverrideParameterCountMismatchFails() {
        TypeChecker.TypeCheckResult result = check(
                "class Base:\n    def compute(self, x: int) -> int:\n        return x\n"
                + "class Child(Base):\n    def compute(self, x: int, y: int) -> int:\n        return x\n");
        assertTrue(result.hasErrors(), "Expected override parameter count mismatch");
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.code().equals("OVERRIDE_PARAMETER_COUNT_MISMATCH")));
    }

    @Test
    void methodOverrideCompatiblePasses() {
        TypeChecker.TypeCheckResult result = check(
                "class Base:\n    def get(self) -> int:\n        return 1\n"
                + "class Child(Base):\n    def get(self) -> int:\n        return 2\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
    }

    @Test
    void initOverrideWithDifferentSignaturePasses() {
        TypeChecker.TypeCheckResult result = check(
                "class Base:\n    def __init__(self, x):\n        pass\n"
                + "class Child(Base):\n    def __init__(self, x, y):\n        pass\n");
        assertFalse(result.hasErrors(), "Constructors may have different signatures: "
                + result.diagnostics());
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
