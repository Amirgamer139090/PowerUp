package dev.powerup.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class LexerTest {
    @Test
    void emptySourceProducesOnlyEof() {
        LexerResult result = Lexer.lex("");

        assertEquals(List.of(TokenType.EOF), types(result));
        assertFalse(result.hasErrors());
        assertEquals(new SourceLocation(0, 1, 1), result.tokens().get(0).location());
    }

    @Test
    void tokenizesFunctionDefinitionAndTracksLocations() {
        LexerResult result = Lexer.lex("def add(a, b):\n    return a + b\n");

        assertEquals(List.of(
                TokenType.DEF, TokenType.IDENTIFIER, TokenType.LPAREN, TokenType.IDENTIFIER,
                TokenType.COMMA, TokenType.IDENTIFIER, TokenType.RPAREN, TokenType.COLON,
                TokenType.NEWLINE, TokenType.INDENT, TokenType.RETURN, TokenType.IDENTIFIER,
                TokenType.PLUS, TokenType.IDENTIFIER, TokenType.NEWLINE, TokenType.DEDENT,
                TokenType.EOF
        ), types(result));
        assertEquals("def", result.tokens().get(0).lexeme());
        assertEquals("add", result.tokens().get(1).lexeme());
        assertEquals(2, result.tokens().get(10).location().line());
        assertEquals(5, result.tokens().get(10).location().column());
        assertEquals(3, result.tokens().get(15).location().line());
        assertFalse(result.hasErrors());
    }

    @Test
    void ignoresBlankAndCommentOnlyLinesForIndentation() {
        LexerResult result = Lexer.lex("# comment\n\n    # indented comment\nif True:\n    pass # comment\n");

        assertEquals(List.of(
                TokenType.IF, TokenType.TRUE, TokenType.COLON, TokenType.NEWLINE,
                TokenType.INDENT, TokenType.PASS, TokenType.NEWLINE, TokenType.DEDENT,
                TokenType.EOF
        ), types(result));
        assertFalse(result.hasErrors());
    }

    @Test
    void emitsNestedIndentsAndMatchingDedents() {
        LexerResult result = Lexer.lex("if a:\n    if b:\n        pass\n    pass\n");

        assertEquals(List.of(
                TokenType.IF, TokenType.IDENTIFIER, TokenType.COLON, TokenType.NEWLINE,
                TokenType.INDENT, TokenType.IF, TokenType.IDENTIFIER, TokenType.COLON,
                TokenType.NEWLINE, TokenType.INDENT, TokenType.PASS, TokenType.NEWLINE,
                TokenType.DEDENT, TokenType.PASS, TokenType.NEWLINE, TokenType.DEDENT,
                TokenType.EOF
        ), types(result));
        assertFalse(result.hasErrors());
    }

    @Test
    void reportsInconsistentDedentWithoutChangingIndentStack() {
        LexerResult result = Lexer.lex("if a:\n        pass\n    pass\n");

        LexicalDiagnostic diagnostic = onlyDiagnostic(result);
        assertEquals("INCONSISTENT_DEDENT", diagnostic.code());
        assertEquals(3, diagnostic.location().line());
        assertEquals(5, diagnostic.location().column());
        assertEquals(1, count(result, TokenType.INDENT));
        assertEquals(1, count(result, TokenType.DEDENT));
    }

    @Test
    void reportsTabIndentation() {
        LexerResult result = Lexer.lex("if a:\n\tpass\n");

        LexicalDiagnostic diagnostic = onlyDiagnostic(result);
        assertEquals("TAB_INDENTATION", diagnostic.code());
        assertEquals(2, diagnostic.location().line());
        assertEquals(1, diagnostic.location().column());
        assertEquals(1, count(result, TokenType.INDENT));
    }

    @Test
    void reportsIllegalCharacterWithSourceLocation() {
        LexerResult result = Lexer.lex("if a:\n    pass $\n");

        LexicalDiagnostic diagnostic = onlyDiagnostic(result);
        assertEquals("ILLEGAL_CHARACTER", diagnostic.code());
        assertEquals(2, diagnostic.location().line());
        assertEquals(10, diagnostic.location().column());
        assertEquals(15, diagnostic.location().offset());
    }

    @Test
    void reportsUnterminatedString() {
        LexerResult result = Lexer.lex("name = 'powerup\n");

        LexicalDiagnostic diagnostic = onlyDiagnostic(result);
        assertEquals("UNTERMINATED_STRING", diagnostic.code());
        assertEquals(1, diagnostic.location().line());
        assertEquals(8, diagnostic.location().column());
        assertEquals(0, count(result, TokenType.STRING));
    }

    @Test
    void tokenizesStringWithEscapedQuotes() {
        LexerResult result = Lexer.lex("message = \"a \\\"quoted\\\" value\"\n");

        Token string = result.tokens().stream()
                .filter(token -> token.type() == TokenType.STRING)
                .findFirst()
                .orElseThrow();
        assertEquals("\"a \\\"quoted\\\" value\"", string.lexeme());
        assertFalse(result.hasErrors());
    }

    @Test
    void tokenizesDecimalAndBasePrefixedNumbers() {
        LexerResult result = Lexer.lex("a = 42\nb = 3.14\nc = 1e3\nd = 0xFF\n");

        List<Token> numbers = result.tokens().stream()
                .filter(token -> token.type() == TokenType.INTEGER || token.type() == TokenType.FLOAT)
                .toList();
        assertEquals(List.of("42", "3.14", "1e3", "0xFF"), numbers.stream().map(Token::lexeme).toList());
        assertEquals(List.of(TokenType.INTEGER, TokenType.FLOAT, TokenType.FLOAT, TokenType.INTEGER),
                numbers.stream().map(Token::type).toList());
        assertFalse(result.hasErrors());
    }

    @Test
    void reportsInvalidExponent() {
        LexerResult result = Lexer.lex("value = 1e+\n");

        LexicalDiagnostic diagnostic = onlyDiagnostic(result);
        assertEquals("INVALID_NUMBER", diagnostic.code());
        assertEquals(1, diagnostic.location().line());
        assertEquals(9, diagnostic.location().column());
        assertEquals(0, count(result, TokenType.FLOAT));
    }

    @Test
    void continuesLogicalLinesInsideBrackets() {
        LexerResult result = Lexer.lex("values = [1,\n         2,\n         3]\n");

        assertEquals(List.of(
                TokenType.IDENTIFIER, TokenType.ASSIGN, TokenType.LBRACKET, TokenType.INTEGER,
                TokenType.COMMA, TokenType.INTEGER, TokenType.COMMA, TokenType.INTEGER,
                TokenType.RBRACKET, TokenType.NEWLINE, TokenType.EOF
        ), types(result));
        assertEquals(1, count(result, TokenType.NEWLINE));
        assertFalse(result.hasErrors());
    }

    @Test
    void reportsUnclosedDelimiterAtOpeningLocation() {
        LexerResult result = Lexer.lex("values = [1, 2\n");

        LexicalDiagnostic diagnostic = onlyDiagnostic(result);
        assertEquals("UNCLOSED_DELIMITER", diagnostic.code());
        assertEquals(1, diagnostic.location().line());
        assertEquals(10, diagnostic.location().column());
        assertEquals(0, count(result, TokenType.NEWLINE));
    }

    @Test
    void reportsMismatchedAndUnclosedDelimiters() {
        LexerResult result = Lexer.lex("values = [1, 2)\n");

        assertEquals(List.of("UNMATCHED_DELIMITER", "UNCLOSED_DELIMITER"),
                result.diagnostics().stream().map(LexicalDiagnostic::code).toList());
        assertEquals(15, result.diagnostics().get(0).location().column());
    }

    @Test
    void handlesCrLfLineEndings() {
        LexerResult result = Lexer.lex("if a:\r\n    pass\r\n");

        assertEquals(List.of(
                TokenType.IF, TokenType.IDENTIFIER, TokenType.COLON, TokenType.NEWLINE,
                TokenType.INDENT, TokenType.PASS, TokenType.NEWLINE, TokenType.DEDENT,
                TokenType.EOF
        ), types(result));
        assertEquals("\r\n", result.tokens().get(3).lexeme());
        assertEquals(3, result.tokens().get(result.tokens().size() - 1).location().line());
        assertFalse(result.hasErrors());
    }

    @Test
    void supportsUnicodeIdentifierLetters() {
        LexerResult result = Lexer.lex("π = 1\n");

        assertEquals(List.of(
                TokenType.IDENTIFIER, TokenType.ASSIGN, TokenType.INTEGER, TokenType.NEWLINE,
                TokenType.EOF
        ), types(result));
        assertEquals("π", result.tokens().get(0).lexeme());
        assertFalse(result.hasErrors());
    }

    @Test
    void tokenizesAssignmentSeparatelyFromEquality() {
        LexerResult result = Lexer.lex("x = 10\n");

        assertEquals(List.of(
                TokenType.IDENTIFIER, TokenType.ASSIGN, TokenType.INTEGER, TokenType.NEWLINE,
                TokenType.EOF
        ), types(result));
        assertFalse(result.hasErrors());
    }

    @Test
    void tokenizesEqualitySeparatelyFromAssignment() {
        LexerResult result = Lexer.lex("x == 10\n");

        assertEquals(List.of(
                TokenType.IDENTIFIER, TokenType.EQUAL_EQUAL, TokenType.INTEGER, TokenType.NEWLINE,
                TokenType.EOF
        ), types(result));
        assertFalse(result.hasErrors());
    }

    @Test
    void preservesNotEqualToken() {
        LexerResult result = Lexer.lex("x != 10\n");

        assertEquals(List.of(
                TokenType.IDENTIFIER, TokenType.NOT_EQUAL, TokenType.INTEGER, TokenType.NEWLINE,
                TokenType.EOF
        ), types(result));
        assertFalse(result.hasErrors());
    }

    private static List<TokenType> types(LexerResult result) {
        return result.tokens().stream().map(Token::type).toList();
    }

    private static long count(LexerResult result, TokenType type) {
        return result.tokens().stream().filter(token -> token.type() == type).count();
    }

    private static LexicalDiagnostic onlyDiagnostic(LexerResult result) {
        assertEquals(1, result.diagnostics().size());
        assertTrue(result.hasErrors());
        return result.diagnostics().get(0);
    }
}
