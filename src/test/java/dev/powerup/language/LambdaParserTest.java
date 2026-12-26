package dev.powerup.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.language.ast.Ast.*;
import org.junit.jupiter.api.Test;

class LambdaParserTest {
    private static Program parseValid(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertTrue(!parsed.hasErrors(), parsed.diagnostics().toString());
        return parsed.program();
    }

    private static ParseResult parse(String source) {
        return Parser.parse(Lexer.lex(source).tokens());
    }

    private static Statement onlyStatement(Program program) {
        assertEquals(1, program.statements().size());
        return program.statements().get(0);
    }

    private static LambdaExpression lambdaOf(Assignment assignment) {
        return assertInstanceOf(LambdaExpression.class, assignment.value());
    }

    @Test
    void lambdaWithSingleParameterParses() {
        Assignment assignment = assertInstanceOf(Assignment.class,
                onlyStatement(parseValid("double = lambda x: x * 2\n")));
        LambdaExpression lambda = lambdaOf(assignment);
        FunctionDefinition definition = lambda.definition();
        assertEquals(1, definition.parameters().size());
        assertEquals("x", definition.parameters().get(0).name());
        assertEquals(1, definition.body().size());
        assertInstanceOf(ReturnStatement.class, definition.body().get(0));
    }

    @Test
    void lambdaWithNoParametersParses() {
        Assignment assignment = assertInstanceOf(Assignment.class,
                onlyStatement(parseValid("answer = lambda: 42\n")));
        LambdaExpression lambda = lambdaOf(assignment);
        assertEquals(0, lambda.definition().parameters().size());
    }

    @Test
    void lambdaWithMultipleParametersParses() {
        Assignment assignment = assertInstanceOf(Assignment.class,
                onlyStatement(parseValid("add = lambda a, b: a + b\n")));
        LambdaExpression lambda = lambdaOf(assignment);
        assertEquals(2, lambda.definition().parameters().size());
        assertEquals("a", lambda.definition().parameters().get(0).name());
        assertEquals("b", lambda.definition().parameters().get(1).name());
    }

    @Test
    void lambdaBodyIsSingleReturnOfExpression() {
        Assignment assignment = assertInstanceOf(Assignment.class,
                onlyStatement(parseValid("f = lambda x: x + 1\n")));
        ReturnStatement returnStatement = assertInstanceOf(ReturnStatement.class,
                lambdaOf(assignment).definition().body().get(0));
        assertInstanceOf(BinaryExpression.class, returnStatement.value().orElseThrow());
    }

    @Test
    void lambdaSyntheticNameIsGeneratedAndUnique() {
        Program program = parseValid("a = lambda: 1\nb = lambda: 2\n");
        LambdaExpression first = lambdaOf((Assignment) program.statements().get(0));
        LambdaExpression second = lambdaOf((Assignment) program.statements().get(1));
        String firstName = first.definition().name().name();
        String secondName = second.definition().name().name();
        assertTrue(firstName.startsWith("<lambda:"), firstName);
        assertTrue(secondName.startsWith("<lambda:"), secondName);
        assertTrue(!firstName.equals(secondName), "lambda synthetic names must be unique");
    }

    @Test
    void lambdaAsCallArgumentParses() {
        Assignment assignment = assertInstanceOf(Assignment.class,
                onlyStatement(parseValid("result = apply(lambda x: x, 5)\n")));
        FunctionCall call = assertInstanceOf(FunctionCall.class, assignment.value());
        assertInstanceOf(LambdaExpression.class, call.arguments().get(0));
    }

    @Test
    void lambdaInListLiteralParses() {
        Assignment assignment = assertInstanceOf(Assignment.class,
                onlyStatement(parseValid("fs = [lambda x: x, lambda x: x + 1]\n")));
        ListLiteral list = assertInstanceOf(ListLiteral.class, assignment.value());
        assertEquals(2, list.elements().size());
        assertInstanceOf(LambdaExpression.class, list.elements().get(0));
        assertInstanceOf(LambdaExpression.class, list.elements().get(1));
    }

    @Test
    void nestedLambdaParses() {
        Assignment assignment = assertInstanceOf(Assignment.class,
                onlyStatement(parseValid("f = lambda x: lambda y: x + y\n")));
        LambdaExpression outer = lambdaOf(assignment);
        ReturnStatement outerReturn = assertInstanceOf(ReturnStatement.class, outer.definition().body().get(0));
        assertInstanceOf(LambdaExpression.class, outerReturn.value().orElseThrow());
    }

    @Test
    void lambdaDuplicateParameterIsRejected() {
        ParseResult result = parse("f = lambda x, x: x\n");
        assertTrue(result.hasErrors());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("INVALID_PARAMETER")));
    }

    @Test
    void lambdaMissingColonIsRejected() {
        ParseResult result = parse("f = lambda x\n");
        assertTrue(result.hasErrors());
    }

    @Test
    void lambdaNonIdentifierParameterIsRejected() {
        ParseResult result = parse("f = lambda 1: 1\n");
        assertTrue(result.hasErrors());
    }

    @Test
    void lambdaMissingBodyIsRejected() {
        ParseResult result = parse("f = lambda x:\n");
        assertTrue(result.hasErrors());
    }

    @Test
    void lambdaLocationsAreRecorded() {
        Assignment assignment = assertInstanceOf(Assignment.class,
                onlyStatement(parseValid("f = lambda x: x\n")));
        LambdaExpression lambda = lambdaOf(assignment);
        assertEquals(1, lambda.location().line());
        assertEquals(1, lambda.definition().location().line());
    }
}
