package dev.powerup.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import dev.powerup.language.ast.Ast.*;
import org.junit.jupiter.api.Test;

class AstLocationTest {
    @Test
    void assignmentStartsAtTarget() {
        Assignment assignment = (Assignment) onlyStatement(parseValid("x = 10\n"));

        assertLocation(assignment, 1, 1);
        assertLocation(assignment.target(), 1, 1);
        assertLocation(assignment.value(), 1, 5);
    }

    @Test
    void binaryExpressionsStartAtLeftOperands() {
        ExpressionStatement statement = (ExpressionStatement) onlyStatement(parseValid("a + b * c\n"));
        BinaryExpression root = (BinaryExpression) statement.expression();
        BinaryExpression right = (BinaryExpression) root.right();

        assertLocation(statement, 1, 1);
        assertLocation(root, 1, 1);
        assertLocation(right, 1, 5);
    }

    @Test
    void unaryExpressionStartsAtOperator() {
        UnaryExpression unary = (UnaryExpression) expressionOnly(parseValid("-a ** b\n"));
        BinaryExpression power = (BinaryExpression) unary.operand();

        assertLocation(unary, 1, 1);
        assertLocation(power, 1, 2);
    }

    @Test
    void comparisonStartsAtLeftOperand() {
        ComparisonExpression comparison = (ComparisonExpression) expressionOnly(parseValid("a == b\n"));

        assertLocation(comparison, 1, 1);
    }

    @Test
    void functionCallStartsAtCallee() {
        FunctionCall call = (FunctionCall) expressionOnly(parseValid("add(1, 2)\n"));

        assertLocation(call, 1, 1);
        assertLocation(call.callee(), 1, 1);
        assertLocation(call.arguments().get(0), 1, 5);
    }

    @Test
    void attributeAccessStartsAtObject() {
        AttributeAccess access = (AttributeAccess) expressionOnly(parseValid("powerup.robot\n"));

        assertLocation(access, 1, 1);
        assertLocation(access.object(), 1, 1);
        assertLocation(access.attribute(), 1, 9);
    }

    @Test
    void nestedExpressionsStartAtFirstTokens() {
        FunctionCall outer = (FunctionCall) expressionOnly(parseValid("outer(inner(1) + 2)\n"));
        BinaryExpression addition = (BinaryExpression) outer.arguments().get(0);
        FunctionCall inner = (FunctionCall) addition.left();

        assertLocation(outer, 1, 1);
        assertLocation(addition, 1, 7);
        assertLocation(inner, 1, 7);
        assertLocation(addition.right(), 1, 18);
    }

    @Test
    void ifAndElifBranchesStartAtKeywordsAcrossLines() {
        IfStatement statement = (IfStatement) onlyStatement(parseValid(
                "if x:\n    pass\nelif y:\n    pass\nelse:\n    pass\n"));
        ElifBranch elif = statement.elifBranches().get(0);

        assertLocation(statement, 1, 1);
        assertLocation(elif, 3, 1);
        assertLocation(statement.thenBody().get(0), 2, 5);
        assertLocation(elif.body().get(0), 4, 5);
        assertLocation(statement.elseBody().get(0), 6, 5);
    }

    @Test
    void functionDefinitionAndBodyLocationsTrackLines() {
        FunctionDefinition function = (FunctionDefinition) onlyStatement(parseValid(
                "def add(a, b):\n    return a + b\n"));
        ReturnStatement returnStatement = (ReturnStatement) function.body().get(0);
        BinaryExpression addition = (BinaryExpression) returnStatement.value().orElseThrow();

        assertLocation(function, 1, 1);
        assertLocation(returnStatement, 2, 5);
        assertLocation(addition, 2, 12);
    }

    @Test
    void emptyProgramUsesEofLocation() {
        Program empty = parseValid("");
        Program blank = parseValid("\n\n");

        assertLocation(empty, 1, 1);
        assertLocation(blank, 3, 1);
    }

    @Test
    void compoundAndSimpleStatementsStartAtKeywords() {
        Program program = parseValid(
                "while x:\n    pass\nfor item in items:\n    pass\ndef f():\n    return\nbreak\ncontinue\n");
        WhileStatement whileStatement = (WhileStatement) program.statements().get(0);
        ForStatement forStatement = (ForStatement) program.statements().get(1);
        FunctionDefinition function = (FunctionDefinition) program.statements().get(2);
        ReturnStatement returnStatement = (ReturnStatement) function.body().get(0);

        assertLocation(whileStatement, 1, 1);
        assertLocation(forStatement, 3, 1);
        assertLocation(function, 5, 1);
        assertLocation(returnStatement, 6, 5);
        assertLocation(program.statements().get(3), 7, 1);
        assertLocation(program.statements().get(4), 8, 1);
    }

    @Test
    void programStartsAtFirstStatementAfterBlankLines() {
        Program program = parseValid("\n\nx = 1\n");
        Assignment assignment = (Assignment) program.statements().get(0);

        assertLocation(program, 3, 1);
        assertLocation(assignment, 3, 1);
    }

    private static Program parseValid(String source) {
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

    private static Expression expressionOnly(Program program) {
        return ((ExpressionStatement) onlyStatement(program)).expression();
    }

    private static void assertLocation(Node node, int line, int column) {
        assertEquals(line, node.location().line());
        assertEquals(column, node.location().column());
    }
}
