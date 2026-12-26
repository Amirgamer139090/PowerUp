package dev.powerup.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.language.ast.Ast.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class ValidatorTest {
    @Test
    void topLevelReturnIsRejected() {
        ValidationResult result = validate("return\n");

        assertEquals(List.of("RETURN_OUTSIDE_FUNCTION"), codes(result));
        assertLocation(result.diagnostics().get(0), 1, 1);
    }

    @Test
    void returnInsideFunctionIsAccepted() {
        assertValid("def f():\n    return 1\n");
    }

    @Test
    void returnNestedInsideIfInFunctionIsAccepted() {
        assertValid("def f():\n    if True:\n        return 1\n");
    }

    @Test
    void breakOutsideLoopIsRejected() {
        ValidationResult result = validate("break\n");

        assertEquals(List.of("BREAK_OUTSIDE_LOOP"), codes(result));
        assertLocation(result.diagnostics().get(0), 1, 1);
    }

    @Test
    void continueOutsideLoopIsRejected() {
        ValidationResult result = validate("continue\n");

        assertEquals(List.of("CONTINUE_OUTSIDE_LOOP"), codes(result));
        assertLocation(result.diagnostics().get(0), 1, 1);
    }

    @Test
    void breakInsideWhileIsAccepted() {
        assertValid("while True:\n    break\n");
    }

    @Test
    void continueInsideWhileIsAccepted() {
        assertValid("while True:\n    continue\n");
    }

    @Test
    void breakInsideForIsAccepted() {
        assertValid("for item in items:\n    break\n");
    }

    @Test
    void continueInsideForIsAccepted() {
        assertValid("for item in items:\n    continue\n");
    }

    @Test
    void nestedLoopsPreserveLoopContext() {
        assertValid("while True:\n    for item in items:\n        while False:\n            continue\n        break\n    continue\n");
    }

    @Test
    void functionInsideLoopDoesNotInheritOuterLoopContext() {
        ValidationResult result = validate("while True:\n    def f():\n        break\n        continue\n");

        assertEquals(List.of("BREAK_OUTSIDE_LOOP", "CONTINUE_OUTSIDE_LOOP"), codes(result));
        assertLocation(result.diagnostics().get(0), 3, 9);
        assertLocation(result.diagnostics().get(1), 4, 9);
    }

    @Test
    void nestedFunctionEstablishesOwnReturnContext() {
        assertValid("def outer():\n    def inner():\n        return 1\n    return 2\n");
    }

    @Test
    void multipleIndependentDiagnosticsAreDeterministic() {
        ValidationResult result = validate("return\nbreak\ncontinue\n");

        assertEquals(List.of("RETURN_OUTSIDE_FUNCTION", "BREAK_OUTSIDE_LOOP", "CONTINUE_OUTSIDE_LOOP"),
                codes(result));
        assertLocation(result.diagnostics().get(0), 1, 1);
        assertLocation(result.diagnostics().get(1), 2, 1);
        assertLocation(result.diagnostics().get(2), 3, 1);
    }

    @Test
    void diagnosticLocationsMatchOffendingNodes() {
        ValidationResult result = validate("if True:\n    return\nwhile True:\n    def f():\n        break\n");

        assertEquals(List.of("RETURN_OUTSIDE_FUNCTION", "BREAK_OUTSIDE_LOOP"), codes(result));
        assertLocation(result.diagnostics().get(0), 2, 5);
        assertLocation(result.diagnostics().get(1), 5, 9);
    }

    @Test
    void validProgramProducesNoDiagnostics() {
        assertValid("x = 1\ndef add(a, b):\n    return a + b\nwhile x > 0:\n    break\nfor item in items:\n    continue\n");
    }

    @Test
    void returnInsideTopLevelLoopIsStillRejected() {
        ValidationResult result = validate("while True:\n    return\n");

        assertEquals(List.of("RETURN_OUTSIDE_FUNCTION"), codes(result));
        assertLocation(result.diagnostics().get(0), 2, 5);
    }

    @Test
    void functionWithOwnLoopAcceptsBreakAndContinue() {
        assertValid("while True:\n    def f():\n        for item in items:\n            break\n            continue\n");
    }

    @Test
    void nestedIfInsideLoopPreservesLoopContext() {
        assertValid("while True:\n    if False:\n        pass\n    elif True:\n        break\n    else:\n        continue\n");
    }

    @Test
    void validationDoesNotMutateAstAndDiagnosticsAreImmutable() {
        Program program = program("return\n");
        List<Statement> statements = program.statements();

        ValidationResult result = Validator.validate(program);

        assertEquals(statements, program.statements());
        ValidationDiagnostic diagnostic = result.diagnostics().get(0);
        assertThrows(UnsupportedOperationException.class,
                () -> result.diagnostics().add(new ValidationDiagnostic(diagnostic.location(), "X", "message")));
    }

    @Test
    void repeatedValidationIsDeterministic() {
        Program program = program("return\nbreak\n");

        ValidationResult first = Validator.validate(program);
        ValidationResult second = Validator.validate(program);

        assertEquals(first.diagnostics(), second.diagnostics());
        assertEquals(List.of("RETURN_OUTSIDE_FUNCTION", "BREAK_OUTSIDE_LOOP"), codes(first));
        assertFalse(first.isValid());
    }

    private static ValidationResult validate(String source) {
        return Validator.validate(program(source));
    }

    private static Program program(String source) {
        LexerResult lexerResult = Lexer.lex(source);
        assertFalse(lexerResult.hasErrors(), lexerResult.diagnostics().toString());
        ParseResult parseResult = Parser.parse(lexerResult.tokens());
        assertFalse(parseResult.hasErrors(), parseResult.diagnostics().toString());
        return parseResult.program();
    }

    private static void assertValid(String source) {
        ValidationResult result = validate(source);
        assertTrue(result.isValid(), result.diagnostics().toString());
        assertFalse(result.hasErrors());
    }

    private static List<String> codes(ValidationResult result) {
        return result.diagnostics().stream().map(ValidationDiagnostic::code).toList();
    }

    private static void assertLocation(ValidationDiagnostic diagnostic, int line, int column) {
        assertEquals(line, diagnostic.location().line());
        assertEquals(column, diagnostic.location().column());
    }
}
