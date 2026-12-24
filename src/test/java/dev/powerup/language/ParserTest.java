package dev.powerup.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.language.ast.Ast.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ParserTest {
    @Test
    void emptyProgramHasNoStatements() {
        Program program = validProgram("");

        assertTrue(program.statements().isEmpty());
        assertEquals(1, program.location().line());
    }

    @Test
    void blankLinesAndCommentsProduceEmptyProgram() {
        Program program = validProgram("# comment\n\n    # indented comment\n");

        assertTrue(program.statements().isEmpty());
    }

    @Test
    void assignmentProducesAssignmentNode() {
        Assignment assignment = assignmentOnly(validProgram("x = 10\n"));

        assertEquals("x", assignment.target().name());
        Literal value = assertInstanceOf(Literal.class, assignment.value());
        assertEquals(LiteralKind.INTEGER, value.kind());
        assertEquals("10", value.value());
    }

    @Test
    void expressionStatementProducesExpressionNode() {
        ExpressionStatement statement = expressionStatementOnly(validProgram("process(item)\n"));

        FunctionCall call = assertInstanceOf(FunctionCall.class, statement.expression());
        assertEquals("process", ((Name) call.callee()).name());
        assertEquals("item", ((Name) call.arguments().get(0)).name());
    }

    @Test
    void integerLiteralProducesLiteralNode() {
        Literal literal = literalOnly(validProgram("42\n"));

        assertEquals(LiteralKind.INTEGER, literal.kind());
        assertEquals("42", literal.value());
    }

    @Test
    void floatingLiteralProducesLiteralNode() {
        Literal literal = literalOnly(validProgram("3.14\n"));

        assertEquals(LiteralKind.FLOAT, literal.kind());
        assertEquals("3.14", literal.value());
    }

    @Test
    void stringLiteralProducesLiteralNode() {
        Literal literal = literalOnly(validProgram("'hello'\n"));

        assertEquals(LiteralKind.STRING, literal.kind());
        assertEquals("'hello'", literal.value());
    }

    @Test
    void booleanAndNoneLiteralsProduceLiteralNodes() {
        Program program = validProgram("True\nFalse\nNone\n");

        List<LiteralKind> kinds = program.statements().stream()
                .map(statement -> ((ExpressionStatement) statement).expression())
                .map(expression -> ((Literal) expression).kind())
                .toList();
        assertEquals(List.of(LiteralKind.TRUE, LiteralKind.FALSE, LiteralKind.NONE), kinds);
    }

    @Test
    void functionCallContainsArgumentExpressions() {
        FunctionCall call = (FunctionCall) expressionStatementOnly(validProgram("add(1, 2)\n")).expression();

        assertEquals(2, call.arguments().size());
        assertEquals(LiteralKind.INTEGER, ((Literal) call.arguments().get(0)).kind());
        assertEquals(LiteralKind.INTEGER, ((Literal) call.arguments().get(1)).kind());
    }

    @Test
    void attributeAccessProducesNestedAttributeNodes() {
        FunctionCall call = (FunctionCall) expressionStatementOnly(validProgram("powerup.robot.move()\n"))
                .expression();
        AttributeAccess move = assertInstanceOf(AttributeAccess.class, call.callee());
        AttributeAccess robot = assertInstanceOf(AttributeAccess.class, move.object());

        assertEquals("move", move.attribute().name());
        assertEquals("robot", robot.attribute().name());
        assertEquals("powerup", ((Name) robot.object()).name());
    }

    @Test
    void nestedFunctionCallsProduceNestedCallNodes() {
        FunctionCall outer = (FunctionCall) expressionStatementOnly(validProgram("outer(inner(1))\n"))
                .expression();
        FunctionCall inner = assertInstanceOf(FunctionCall.class, outer.arguments().get(0));

        assertEquals("outer", ((Name) outer.callee()).name());
        assertEquals("inner", ((Name) inner.callee()).name());
        assertEquals("1", ((Literal) inner.arguments().get(0)).value());
    }

    @Test
    void ifElseProducesBranchNodes() {
        IfStatement statement = (IfStatement) onlyStatement(validProgram("if x:\n    pass\nelse:\n    pass\n"));

        assertEquals("x", ((Name) statement.condition()).name());
        assertInstanceOf(PassStatement.class, statement.thenBody().get(0));
        assertTrue(statement.elifBranches().isEmpty());
        assertInstanceOf(PassStatement.class, statement.elseBody().get(0));
    }

    @Test
    void ifElifElseProducesAllBranches() {
        IfStatement statement = (IfStatement) onlyStatement(validProgram(
                "if x:\n    pass\nelif y:\n    pass\nelse:\n    pass\n"));

        assertEquals(1, statement.elifBranches().size());
        assertEquals("y", ((Name) statement.elifBranches().get(0).condition()).name());
        assertInstanceOf(PassStatement.class, statement.elifBranches().get(0).body().get(0));
        assertEquals(1, statement.elseBody().size());
    }

    @Test
    void whileLoopProducesLoopNode() {
        WhileStatement statement = (WhileStatement) onlyStatement(validProgram(
                "while x > 0:\n    x = x - 1\n"));

        ComparisonExpression condition = assertInstanceOf(ComparisonExpression.class, statement.condition());
        assertEquals(ComparisonOperator.GREATER, condition.operator());
        assertInstanceOf(Assignment.class, statement.body().get(0));
    }

    @Test
    void forLoopProducesLoopNode() {
        ForStatement statement = (ForStatement) onlyStatement(validProgram(
                "for item in items:\n    process(item)\n"));

        assertEquals("item", statement.target().name());
        assertEquals("items", ((Name) statement.iterable()).name());
        assertInstanceOf(ExpressionStatement.class, statement.body().get(0));
    }

    @Test
    void functionDefinitionProducesParametersAndBody() {
        FunctionDefinition function = (FunctionDefinition) onlyStatement(validProgram(
                "def add(a, b):\n    return a + b\n"));

        assertEquals("add", function.name().name());
        assertEquals(List.of("a", "b"), function.parameters().stream().map(Name::name).toList());
        ReturnStatement returnStatement = assertInstanceOf(ReturnStatement.class, function.body().get(0));
        BinaryExpression value = assertInstanceOf(BinaryExpression.class, returnStatement.value().orElseThrow());
        assertEquals(BinaryOperator.PLUS, value.operator());
    }

    @Test
    void returnWithoutValueProducesEmptyOptional() {
        ReturnStatement statement = (ReturnStatement) onlyStatement(validProgram("return\n"));

        assertEquals(Optional.empty(), statement.value());
    }

    @Test
    void breakProducesBreakNode() {
        assertInstanceOf(BreakStatement.class, onlyStatement(validProgram("break\n")));
    }

    @Test
    void continueProducesContinueNode() {
        assertInstanceOf(ContinueStatement.class, onlyStatement(validProgram("continue\n")));
    }

    @Test
    void passProducesPassNode() {
        assertInstanceOf(PassStatement.class, onlyStatement(validProgram("pass\n")));
    }

    @Test
    void nestedBlocksProduceNestedStatements() {
        IfStatement ifStatement = (IfStatement) onlyStatement(validProgram("if x:\n    while y:\n        pass\n"));
        WhileStatement whileStatement = assertInstanceOf(WhileStatement.class, ifStatement.thenBody().get(0));

        assertInstanceOf(PassStatement.class, whileStatement.body().get(0));
    }

    @Test
    void nestedFunctionDefinitionsAreSupported() {
        FunctionDefinition outer = (FunctionDefinition) onlyStatement(validProgram(
                "def outer():\n    def inner():\n        return 1\n    return inner\n"));

        FunctionDefinition inner = assertInstanceOf(FunctionDefinition.class, outer.body().get(0));
        assertEquals("inner", inner.name().name());
        assertInstanceOf(ReturnStatement.class, outer.body().get(1));
    }

    @Test
    void multipleStatementsPreserveOrder() {
        Program program = validProgram("x = 1\ny = 2\n");

        assertEquals(2, program.statements().size());
        assertEquals("x", ((Assignment) program.statements().get(0)).target().name());
        assertEquals("y", ((Assignment) program.statements().get(1)).target().name());
    }

    @Test
    void multiplicationBindsTighterThanAddition() {
        BinaryExpression expression = (BinaryExpression) expressionStatementOnly(validProgram("a + b * c\n"))
                .expression();

        assertEquals(BinaryOperator.PLUS, expression.operator());
        assertEquals(BinaryOperator.STAR, ((BinaryExpression) expression.right()).operator());
    }

    @Test
    void subtractionIsLeftAssociative() {
        BinaryExpression expression = (BinaryExpression) expressionStatementOnly(validProgram("a - b - c\n"))
                .expression();

        assertEquals(BinaryOperator.MINUS, expression.operator());
        assertEquals(BinaryOperator.MINUS, ((BinaryExpression) expression.left()).operator());
        assertEquals("c", ((Name) expression.right()).name());
    }

    @Test
    void divisionIsLeftAssociative() {
        BinaryExpression expression = (BinaryExpression) expressionStatementOnly(validProgram("a / b / c\n"))
                .expression();

        assertEquals(BinaryOperator.SLASH, expression.operator());
        assertEquals(BinaryOperator.SLASH, ((BinaryExpression) expression.left()).operator());
    }

    @Test
    void exponentiationIsRightAssociative() {
        BinaryExpression expression = (BinaryExpression) expressionStatementOnly(validProgram("a ** b ** c\n"))
                .expression();

        assertEquals(BinaryOperator.STAR_STAR, expression.operator());
        assertEquals("a", ((Name) expression.left()).name());
        assertEquals(BinaryOperator.STAR_STAR, ((BinaryExpression) expression.right()).operator());
    }

    @Test
    void parenthesesOverridePrecedence() {
        BinaryExpression expression = (BinaryExpression) expressionStatementOnly(validProgram("(a + b) * c\n"))
                .expression();

        assertEquals(BinaryOperator.STAR, expression.operator());
        assertEquals(BinaryOperator.PLUS, ((BinaryExpression) expression.left()).operator());
    }

    @Test
    void unaryExpressionsProduceUnaryNodes() {
        BinaryExpression expression = (BinaryExpression) expressionStatementOnly(validProgram("-a + +b\n"))
                .expression();

        assertEquals(UnaryOperator.MINUS, ((UnaryExpression) expression.left()).operator());
        assertEquals(UnaryOperator.PLUS, ((UnaryExpression) expression.right()).operator());
    }

    @Test
    void exponentiationBindsTighterThanUnaryMinus() {
        UnaryExpression expression = (UnaryExpression) expressionStatementOnly(validProgram("-a ** b\n"))
                .expression();

        assertEquals(UnaryOperator.MINUS, expression.operator());
        assertEquals(BinaryOperator.STAR_STAR, ((BinaryExpression) expression.operand()).operator());
    }

    @Test
    void andBindsTighterThanOr() {
        BinaryExpression expression = (BinaryExpression) expressionStatementOnly(validProgram("a or b and c\n"))
                .expression();

        assertEquals(BinaryOperator.OR, expression.operator());
        assertEquals(BinaryOperator.AND, ((BinaryExpression) expression.right()).operator());
    }

    @Test
    void notAppliesToComparisonExpression() {
        UnaryExpression expression = (UnaryExpression) expressionStatementOnly(validProgram("not a == b\n"))
                .expression();

        assertEquals(UnaryOperator.NOT, expression.operator());
        assertEquals(ComparisonOperator.EQUAL_EQUAL,
                ((ComparisonExpression) expression.operand()).operator());
    }

    @Test
    void allComparisonOperatorsProduceComparisonNodes() {
        Program program = validProgram("a == b\na != b\na < b\na <= b\na > b\na >= b\n");

        List<ComparisonOperator> operators = program.statements().stream()
                .map(statement -> ((ExpressionStatement) statement).expression())
                .map(expression -> ((ComparisonExpression) expression).operator())
                .toList();
        assertEquals(List.of(ComparisonOperator.EQUAL_EQUAL, ComparisonOperator.NOT_EQUAL,
                ComparisonOperator.LESS, ComparisonOperator.LESS_EQUAL, ComparisonOperator.GREATER,
                ComparisonOperator.GREATER_EQUAL), operators);
    }

    @Test
    void astAndDiagnosticsUseImmutableCollections() {
        Program program = validProgram("x = 1\n");
        assertThrows(UnsupportedOperationException.class,
                () -> program.statements().add(new PassStatement(program.location())));

        ParseResult result = parse("x =\n");
        ParserDiagnostic diagnostic = result.diagnostics().get(0);
        assertThrows(UnsupportedOperationException.class,
                () -> result.diagnostics().add(new ParserDiagnostic(diagnostic.location(), "X", "message")));
    }

    @Test
    void parserDoesNotMutateSuppliedTokenList() {
        List<Token> tokens = new ArrayList<>(Lexer.lex("x = 1\n").tokens());
        List<Token> before = List.copyOf(tokens);

        Parser.parse(tokens);

        assertEquals(before, tokens);
    }

    @Test
    void missingColonIsReportedAndFollowingStatementIsRecovered() {
        ParseResult result = parse("if x\n    pass\ny = 1\n");

        assertTrue(hasDiagnostic(result, "EXPECTED_COLON"));
        assertTrue(result.program().statements().stream()
                .filter(Assignment.class::isInstance)
                .map(Assignment.class::cast)
                .anyMatch(assignment -> assignment.target().name().equals("y")));
    }

    @Test
    void missingExpressionIsReportedAndFollowingStatementIsRecovered() {
        ParseResult result = parse("x =\ny = 1\n");

        assertTrue(hasDiagnostic(result, "EXPECTED_EXPRESSION"));
        assertTrue(result.program().statements().stream()
                .filter(Assignment.class::isInstance)
                .map(Assignment.class::cast)
                .anyMatch(assignment -> assignment.target().name().equals("y")));
    }

    @Test
    void missingClosingParenthesisIsReported() {
        ParseResult result = parse("foo(1, 2\n");

        assertTrue(hasDiagnostic(result, "EXPECTED_CLOSING_PARENTHESIS"));
        assertTrue(result.hasErrors());
    }

    @Test
    void invalidFunctionParametersAreReported() {
        ParseResult result = parse("def f(a, 1):\n    pass\n");

        assertTrue(hasDiagnostic(result, "INVALID_PARAMETER"));
    }

    @Test
    void unexpectedIndentationIsReported() {
        ParseResult result = parse("    x = 1\n");

        assertTrue(hasDiagnostic(result, "UNEXPECTED_INDENT"));
    }

    @Test
    void unexpectedDedentationIsReported() {
        SourceLocation location = new SourceLocation(0, 1, 1);
        ParseResult result = Parser.parse(List.of(
                new Token(TokenType.DEDENT, "", location),
                new Token(TokenType.EOF, "", location)
        ));

        assertTrue(hasDiagnostic(result, "UNEXPECTED_DEDENT"));
    }

    @Test
    void multipleIndependentSyntaxErrorsAreReported() {
        ParseResult result = parse("x =\ny ==\nz = 1\n");

        assertTrue(result.diagnostics().stream()
                .filter(diagnostic -> diagnostic.code().equals("EXPECTED_EXPRESSION"))
                .count() >= 2);
        assertTrue(result.program().statements().stream()
                .filter(Assignment.class::isInstance)
                .map(Assignment.class::cast)
                .anyMatch(assignment -> assignment.target().name().equals("z")));
    }

    @Test
    void classDeclarationIsSupported() {
        ParseResult result = parse("class A:\n    pass\n");

        assertFalse(result.hasErrors(), result.diagnostics().toString());
        ClassDefinition declaration = assertInstanceOf(ClassDefinition.class, result.program().statements().get(0));
        assertEquals("A", declaration.name().name());
        assertInstanceOf(ClassPass.class, declaration.items().get(0));
    }

    @Test
    void listLiteralIsSupported() {
        ParseResult result = parse("x = [1, 2]\n");

        assertFalse(result.hasErrors(), result.diagnostics().toString());
        Assignment assignment = assertInstanceOf(Assignment.class, result.program().statements().get(0));
        assertInstanceOf(ListLiteral.class, assignment.value());
    }

    @Test
    void importStatementIsSupported() {
        ParseResult result = parse("import os\n");

        assertFalse(result.hasErrors(), result.diagnostics().toString());
        ImportStatement statement = assertInstanceOf(ImportStatement.class,
                result.program().statements().get(0));
        assertEquals(1, statement.modules().size());
        assertEquals("os", statement.modules().get(0).moduleName());
    }

    @Test
    void fromImportStatementIsSupported() {
        ParseResult result = parse("from math import add\n");

        assertFalse(result.hasErrors(), result.diagnostics().toString());
        FromImportStatement statement = assertInstanceOf(FromImportStatement.class,
                result.program().statements().get(0));
        assertEquals("math", statement.moduleName());
        assertEquals(1, statement.names().size());
        assertEquals("add", statement.names().get(0).name().name());
    }

    @Test
    void exportStatementIsSupported() {
        ParseResult result = parse("export foo\n");

        assertFalse(result.hasErrors(), result.diagnostics().toString());
        ExportStatement statement = assertInstanceOf(ExportStatement.class,
                result.program().statements().get(0));
        assertEquals(1, statement.names().size());
        assertEquals("foo", statement.names().get(0).name());
    }

    @Test
    void keywordArgumentIsSupported() {
        ParseResult result = parse("foo(x = 1)\n");

        assertFalse(result.hasErrors(), result.diagnostics().toString());
        ExpressionStatement statement = assertInstanceOf(ExpressionStatement.class,
                result.program().statements().get(0));
        FunctionCall call = assertInstanceOf(FunctionCall.class, statement.expression());
        assertEquals(1, call.keywords().size());
        assertEquals("x", call.keywords().get(0).name().name());
    }

    @Test
    void chainedComparisonIsRejected() {
        ParseResult result = parse("a < b < c\n");

        assertTrue(hasDiagnostic(result, "UNSUPPORTED_SYNTAX"));
    }

    @Test
    void invalidAssignmentTargetIsRejected() {
        ParseResult result = parse("1 = 2\n");

        assertTrue(result.hasErrors());
    }

    @Test
    void awaitExpressionIsSupported() {
        ParseResult result = parse("await foo()\n");

        assertFalse(result.hasErrors(), result.diagnostics().toString());
        ExpressionStatement statement = assertInstanceOf(ExpressionStatement.class, result.program().statements().get(0));
        assertInstanceOf(AwaitExpression.class, statement.expression());
    }

    @Test
    void asyncFunctionDefinitionIsSupported() {
        ParseResult result = parse("async def f():\n    pass\n");

        assertFalse(result.hasErrors(), result.diagnostics().toString());
        FunctionDefinition function = assertInstanceOf(FunctionDefinition.class, result.program().statements().get(0));
        assertTrue(function.async());
    }

    @Test
    void missingEofIsSuppliedWithoutMutatingInput() {
        List<Token> lexerTokens = Lexer.lex("x = 1\n").tokens();
        List<Token> withoutEof = new ArrayList<>(lexerTokens.subList(0, lexerTokens.size() - 1));

        ParseResult result = Parser.parse(withoutEof);

        assertFalse(result.hasErrors(), result.diagnostics().toString());
        assertEquals(1, result.program().statements().size());
        assertEquals(lexerTokens.size() - 1, withoutEof.size());
    }

    private static ParseResult parse(String source) {
        return Parser.parse(Lexer.lex(source).tokens());
    }

    private static Program validProgram(String source) {
        LexerResult lexerResult = Lexer.lex(source);
        assertFalse(lexerResult.hasErrors(), lexerResult.diagnostics().toString());
        ParseResult result = Parser.parse(lexerResult.tokens());
        assertFalse(result.hasErrors(), result.diagnostics().toString());
        return result.program();
    }

    private static Statement onlyStatement(Program program) {
        assertEquals(1, program.statements().size());
        return program.statements().get(0);
    }

    private static ExpressionStatement expressionStatementOnly(Program program) {
        return assertInstanceOf(ExpressionStatement.class, onlyStatement(program));
    }

    private static Assignment assignmentOnly(Program program) {
        return assertInstanceOf(Assignment.class, onlyStatement(program));
    }

    private static Literal literalOnly(Program program) {
        return assertInstanceOf(Literal.class, expressionStatementOnly(program).expression());
    }

    private static boolean hasDiagnostic(ParseResult result, String code) {
        return result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals(code));
    }
}
