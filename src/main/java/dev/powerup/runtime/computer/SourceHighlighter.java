package dev.powerup.runtime.computer;

import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.LexicalDiagnostic;
import dev.powerup.language.Token;
import dev.powerup.language.TokenType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class SourceHighlighter {
    private SourceHighlighter() {
    }

    public static List<Highlight> highlight(String source) {
        Objects.requireNonNull(source, "source");
        final LexerResult lexed;
        try {
            lexed = Lexer.lex(source);
        } catch (RuntimeException error) {
            return List.of();
        }
        List<Highlight> result = new ArrayList<>();
        for (Token token : lexed.tokens()) {
            if (token.lexeme().isEmpty() || token.type() == TokenType.NEWLINE || token.type() == TokenType.INDENT
                    || token.type() == TokenType.DEDENT || token.type() == TokenType.EOF) {
                continue;
            }
            int start = token.location().offset();
            int end = Math.min(source.length(), start + token.lexeme().length());
            if (start >= 0 && end > start) {
                result.add(new Highlight(start, end, category(token.type())));
            }
        }
        for (LexicalDiagnostic diagnostic : lexed.diagnostics()) {
            int start = diagnostic.location().offset();
            if (diagnostic.code().equals("UNTERMINATED_STRING")) {
                int end = lineEnd(source, start);
                if (end > start) {
                    result.add(new Highlight(start, end, "STRING"));
                }
            } else if (start >= 0 && start < source.length()) {
                result.add(new Highlight(start, start + 1, "ERROR"));
            }
        }
        addComments(source, result);
        result.sort(Comparator.comparingInt(Highlight::start).thenComparingInt(Highlight::end)
                .thenComparing(Highlight::category));
        return List.copyOf(result);
    }

    private static void addComments(String source, List<Highlight> result) {
        int lineStart = 0;
        for (int index = 0; index <= source.length(); index++) {
            if (index != source.length() && source.charAt(index) != '\n') {
                continue;
            }
            for (int cursor = lineStart; cursor < index; cursor++) {
                if (source.charAt(cursor) != '#' || inside(result, cursor)) {
                    continue;
                }
                result.add(new Highlight(cursor, index, "COMMENT"));
                break;
            }
            lineStart = index + 1;
        }
    }

    private static boolean inside(List<Highlight> spans, int offset) {
        for (Highlight span : spans) {
            if (span.start() <= offset && offset < span.end()) {
                return true;
            }
        }
        return false;
    }

    private static int lineEnd(String source, int offset) {
        int end = offset;
        while (end < source.length() && source.charAt(end) != '\n' && source.charAt(end) != '\r') {
            end++;
        }
        return end;
    }

    private static String category(TokenType type) {
        return switch (type) {
            case IDENTIFIER -> "IDENTIFIER";
            case INTEGER, FLOAT -> "NUMBER";
            case STRING -> "STRING";
            case NONE, TRUE, FALSE -> "LITERAL";
            case PLUS, MINUS, STAR, SLASH, PERCENT, AT, AMPERSAND, PIPE, CARET, TILDE, STAR_STAR,
                    SLASH_SLASH, LEFT_SHIFT, RIGHT_SHIFT, LESS, GREATER, LESS_EQUAL, GREATER_EQUAL,
                    ASSIGN, EQUAL_EQUAL, NOT_EQUAL, PLUS_EQUAL, MINUS_EQUAL, STAR_EQUAL, SLASH_EQUAL,
                    PERCENT_EQUAL, STAR_STAR_EQUAL, SLASH_SLASH_EQUAL, AMPERSAND_EQUAL, PIPE_EQUAL,
                    CARET_EQUAL, LEFT_SHIFT_EQUAL, RIGHT_SHIFT_EQUAL, AT_EQUAL, WALRUS, ARROW,
                    LPAREN, RPAREN, LBRACE, RBRACE, LBRACKET, RBRACKET, COMMA, COLON, DOT, SEMICOLON -> "OPERATOR";
            default -> "KEYWORD";
        };
    }

    public record Highlight(int start, int end, String category) {
        public Highlight {
            if (start < 0 || end < start || category == null || category.isBlank()) {
                throw new IllegalArgumentException("Invalid highlight span");
            }
        }
    }
}
