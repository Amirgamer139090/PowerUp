package dev.powerup.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.language.ast.Ast.*;
import org.junit.jupiter.api.Test;

class CollectionParserTest {
    private static Program parseValid(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertTrue(!parsed.hasErrors(), parsed.diagnostics().toString());
        return parsed.program();
    }

    private static ParseResult parse(String source) {
        LexerResult lexed = Lexer.lex(source);
        return Parser.parse(lexed.tokens());
    }

    private static Statement onlyStatement(Program program) {
        assertEquals(1, program.statements().size());
        return program.statements().get(0);
    }

    @Test
    void emptyListLiteralParses() {
        Assignment assignment = assertInstanceOf(Assignment.class, onlyStatement(parseValid("a = []\n")));
        ListLiteral list = assertInstanceOf(ListLiteral.class, assignment.value());
        assertTrue(list.elements().isEmpty());
    }

    @Test
    void listLiteralParsesElementsInOrder() {
        Assignment assignment = assertInstanceOf(Assignment.class, onlyStatement(parseValid("a = [1, 2, 3]\n")));
        ListLiteral list = assertInstanceOf(ListLiteral.class, assignment.value());
        assertEquals(3, list.elements().size());
        assertEquals("1", ((Literal) list.elements().get(0)).value());
        assertEquals("2", ((Literal) list.elements().get(1)).value());
        assertEquals("3", ((Literal) list.elements().get(2)).value());
    }

    @Test
    void nestedListLiteralParses() {
        Assignment assignment = assertInstanceOf(Assignment.class, onlyStatement(parseValid("a = [[1], [2, 3]]\n")));
        ListLiteral outer = assertInstanceOf(ListLiteral.class, assignment.value());
        assertEquals(2, outer.elements().size());
        assertInstanceOf(ListLiteral.class, outer.elements().get(0));
        assertInstanceOf(ListLiteral.class, outer.elements().get(1));
    }

    @Test
    void listLiteralAllowsTrailingComma() {
        Assignment assignment = assertInstanceOf(Assignment.class, onlyStatement(parseValid("a = [1, 2,]\n")));
        ListLiteral list = assertInstanceOf(ListLiteral.class, assignment.value());
        assertEquals(2, list.elements().size());
    }

    @Test
    void emptyDictLiteralParses() {
        Assignment assignment = assertInstanceOf(Assignment.class, onlyStatement(parseValid("d = {}\n")));
        DictLiteral dict = assertInstanceOf(DictLiteral.class, assignment.value());
        assertTrue(dict.entries().isEmpty());
    }

    @Test
    void dictLiteralParsesKeyValuePairs() {
        Assignment assignment = assertInstanceOf(Assignment.class,
                onlyStatement(parseValid("d = {\"a\": 1, \"b\": 2}\n")));
        DictLiteral dict = assertInstanceOf(DictLiteral.class, assignment.value());
        assertEquals(2, dict.entries().size());
        assertInstanceOf(Literal.class, dict.entries().get(0).key());
        assertEquals("1", ((Literal) dict.entries().get(0).value()).value());
        assertEquals("2", ((Literal) dict.entries().get(1).value()).value());
    }

    @Test
    void subscriptReadParses() {
        Assignment assignment = assertInstanceOf(Assignment.class, onlyStatement(parseValid("b = a[0]\n")));
        Subscript subscript = assertInstanceOf(Subscript.class, assignment.value());
        assertEquals("a", ((Name) subscript.object()).name());
        assertEquals("0", ((Literal) subscript.index()).value());
    }

    @Test
    void subscriptWriteParses() {
        SubscriptAssignment statement = assertInstanceOf(SubscriptAssignment.class,
                onlyStatement(parseValid("a[1] = 9\n")));
        assertEquals("a", ((Name) statement.target().object()).name());
        assertEquals("1", ((Literal) statement.target().index()).value());
        assertEquals("9", ((Literal) statement.value()).value());
    }

    @Test
    void nestedSubscriptParses() {
        Assignment assignment = assertInstanceOf(Assignment.class, onlyStatement(parseValid("b = m[0][1]\n")));
        Subscript outer = assertInstanceOf(Subscript.class, assignment.value());
        assertInstanceOf(Subscript.class, outer.object());
    }

    @Test
    void subscriptOnCallResultParses() {
        Assignment assignment = assertInstanceOf(Assignment.class,
                onlyStatement(parseValid("b = make()[0]\n")));
        Subscript subscript = assertInstanceOf(Subscript.class, assignment.value());
        assertInstanceOf(FunctionCall.class, subscript.object());
    }

    @Test
    void unterminatedListLiteralIsRejected() {
        ParseResult result = parse("a = [1, 2\n");
        assertTrue(result.hasErrors());
    }

    @Test
    void unterminatedDictLiteralIsRejected() {
        ParseResult result = parse("d = {\"a\": 1\n");
        assertTrue(result.hasErrors());
    }

    @Test
    void dictLiteralMissingColonIsRejected() {
        ParseResult result = parse("d = {\"a\"}\n");
        assertTrue(result.hasErrors());
    }

    @Test
    void subscriptMissingCloseIsRejected() {
        ParseResult result = parse("b = a[0\n");
        assertTrue(result.hasErrors());
    }

    @Test
    void attributeAssignmentIsSupported() {
        AttributeAssignment assignment = assertInstanceOf(AttributeAssignment.class,
                onlyStatement(parseValid("a.b = 1\n")));
        assertInstanceOf(AttributeAccess.class, assignment.target());
        assertEquals("b", assignment.target().attribute().name());
    }

    @Test
    void augmentedSubscriptAssignmentIsRejected() {
        ParseResult result = parse("a[0] += 1\n");
        assertTrue(result.hasErrors());
    }

    @Test
    void plainNameAssignmentStillWorks() {
        Assignment assignment = assertInstanceOf(Assignment.class, onlyStatement(parseValid("x = 10\n")));
        assertEquals("x", assignment.target().name());
    }

    @Test
    void listLiteralAsStatementIsExpressionStatement() {
        ExpressionStatement statement = assertInstanceOf(ExpressionStatement.class,
                onlyStatement(parseValid("[1, 2, 3]\n")));
        assertInstanceOf(ListLiteral.class, statement.expression());
    }

    @Test
    void subscriptInExpressionContextParses() {
        Assignment assignment = assertInstanceOf(Assignment.class,
                onlyStatement(parseValid("total = a[0] + a[1]\n")));
        BinaryExpression binary = assertInstanceOf(BinaryExpression.class, assignment.value());
        assertInstanceOf(Subscript.class, binary.left());
        assertInstanceOf(Subscript.class, binary.right());
    }

    @Test
    void forLoopOverListLiteralParses() {
        Program program = parseValid("for x in [1, 2]:\n    pass\n");
        ForStatement loop = assertInstanceOf(ForStatement.class, program.statements().get(0));
        assertInstanceOf(ListLiteral.class, loop.iterable());
    }

    @Test
    void forLoopOverDictLiteralParses() {
        Program program = parseValid("for k in {\"a\": 1}:\n    pass\n");
        ForStatement loop = assertInstanceOf(ForStatement.class, program.statements().get(0));
        assertInstanceOf(DictLiteral.class, loop.iterable());
    }

    @Test
    void listElementsCanBeArbitraryExpressions() {
        Assignment assignment = assertInstanceOf(Assignment.class,
                onlyStatement(parseValid("a = [1 + 2, len([3]), -4]\n")));
        ListLiteral list = assertInstanceOf(ListLiteral.class, assignment.value());
        assertEquals(3, list.elements().size());
        assertInstanceOf(BinaryExpression.class, list.elements().get(0));
        assertInstanceOf(FunctionCall.class, list.elements().get(1));
        assertInstanceOf(UnaryExpression.class, list.elements().get(2));
    }

    @Test
    void dictKeysAndValuesCanBeArbitraryExpressions() {
        Assignment assignment = assertInstanceOf(Assignment.class,
                onlyStatement(parseValid("d = {1 + 1: [2], \"k\": len([1])}\n")));
        DictLiteral dict = assertInstanceOf(DictLiteral.class, assignment.value());
        assertEquals(2, dict.entries().size());
        assertInstanceOf(BinaryExpression.class, dict.entries().get(0).key());
        assertInstanceOf(ListLiteral.class, dict.entries().get(0).value());
    }

    @Test
    void subscriptIndexCanBeArbitraryExpression() {
        Assignment assignment = assertInstanceOf(Assignment.class,
                onlyStatement(parseValid("b = a[1 + 1]\n")));
        Subscript subscript = assertInstanceOf(Subscript.class, assignment.value());
        assertInstanceOf(BinaryExpression.class, subscript.index());
    }

    @Test
    void locationsAreRecordedForCollectionNodes() {
        Assignment assignment = assertInstanceOf(Assignment.class, onlyStatement(parseValid("a = [1]\n")));
        ListLiteral list = assertInstanceOf(ListLiteral.class, assignment.value());
        assertEquals(1, list.location().line());
        SubscriptAssignment write = assertInstanceOf(SubscriptAssignment.class,
                onlyStatement(parseValid("a[0] = 1\n")));
        assertEquals(1, write.target().location().line());
    }

    @Test
    void manyElementsParse() {
        StringBuilder source = new StringBuilder("a = [");
        for (int i = 0; i < 50; i++) {
            if (i > 0) {
                source.append(", ");
            }
            source.append(i);
        }
        source.append("]\n");
        Assignment assignment = assertInstanceOf(Assignment.class, onlyStatement(parseValid(source.toString())));
        ListLiteral list = assertInstanceOf(ListLiteral.class, assignment.value());
        assertEquals(50, list.elements().size());
    }
}
