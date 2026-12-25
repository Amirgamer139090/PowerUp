package dev.powerup.language;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class Lexer {
    private static final Map<String, TokenType> KEYWORDS = Map.ofEntries(
            Map.entry("def", TokenType.DEF),
            Map.entry("class", TokenType.CLASS),
            Map.entry("return", TokenType.RETURN),
            Map.entry("if", TokenType.IF),
            Map.entry("elif", TokenType.ELIF),
            Map.entry("else", TokenType.ELSE),
            Map.entry("for", TokenType.FOR),
            Map.entry("while", TokenType.WHILE),
            Map.entry("break", TokenType.BREAK),
            Map.entry("continue", TokenType.CONTINUE),
            Map.entry("pass", TokenType.PASS),
            Map.entry("import", TokenType.IMPORT),
            Map.entry("from", TokenType.FROM),
            Map.entry("as", TokenType.AS),
            Map.entry("export", TokenType.EXPORT),
            Map.entry("and", TokenType.AND),
            Map.entry("or", TokenType.OR),
            Map.entry("not", TokenType.NOT),
            Map.entry("in", TokenType.IN),
            Map.entry("is", TokenType.IS),
            Map.entry("None", TokenType.NONE),
            Map.entry("True", TokenType.TRUE),
            Map.entry("False", TokenType.FALSE),
            Map.entry("try", TokenType.TRY),
            Map.entry("except", TokenType.EXCEPT),
            Map.entry("finally", TokenType.FINALLY),
            Map.entry("raise", TokenType.RAISE),
            Map.entry("with", TokenType.WITH),
            Map.entry("lambda", TokenType.LAMBDA),
            Map.entry("yield", TokenType.YIELD),
            Map.entry("async", TokenType.ASYNC),
            Map.entry("await", TokenType.AWAIT),
            Map.entry("global", TokenType.GLOBAL),
            Map.entry("nonlocal", TokenType.NONLOCAL),
            Map.entry("assert", TokenType.ASSERT),
            Map.entry("del", TokenType.DEL)
    );

    private static final Map<String, TokenType> OPERATORS = Map.ofEntries(
            Map.entry("+", TokenType.PLUS),
            Map.entry("-", TokenType.MINUS),
            Map.entry("*", TokenType.STAR),
            Map.entry("/", TokenType.SLASH),
            Map.entry("%", TokenType.PERCENT),
            Map.entry("@", TokenType.AT),
            Map.entry("&", TokenType.AMPERSAND),
            Map.entry("|", TokenType.PIPE),
            Map.entry("^", TokenType.CARET),
            Map.entry("~", TokenType.TILDE),
            Map.entry("**", TokenType.STAR_STAR),
            Map.entry("//", TokenType.SLASH_SLASH),
            Map.entry("<<", TokenType.LEFT_SHIFT),
            Map.entry(">>", TokenType.RIGHT_SHIFT),
            Map.entry("<", TokenType.LESS),
            Map.entry(">", TokenType.GREATER),
            Map.entry("<=", TokenType.LESS_EQUAL),
            Map.entry(">=", TokenType.GREATER_EQUAL),
            Map.entry("=", TokenType.ASSIGN),
            Map.entry("==", TokenType.EQUAL_EQUAL),
            Map.entry("!=", TokenType.NOT_EQUAL),
            Map.entry("+=", TokenType.PLUS_EQUAL),
            Map.entry("-=", TokenType.MINUS_EQUAL),
            Map.entry("*=", TokenType.STAR_EQUAL),
            Map.entry("/=", TokenType.SLASH_EQUAL),
            Map.entry("%=", TokenType.PERCENT_EQUAL),
            Map.entry("&=", TokenType.AMPERSAND_EQUAL),
            Map.entry("|=", TokenType.PIPE_EQUAL),
            Map.entry("^=", TokenType.CARET_EQUAL),
            Map.entry("**=", TokenType.STAR_STAR_EQUAL),
            Map.entry("//=", TokenType.SLASH_SLASH_EQUAL),
            Map.entry("<<=", TokenType.LEFT_SHIFT_EQUAL),
            Map.entry(">>=", TokenType.RIGHT_SHIFT_EQUAL),
            Map.entry("@=", TokenType.AT_EQUAL),
            Map.entry(":=", TokenType.WALRUS),
            Map.entry("->", TokenType.ARROW),
            Map.entry("(", TokenType.LPAREN),
            Map.entry(")", TokenType.RPAREN),
            Map.entry("[", TokenType.LBRACKET),
            Map.entry("]", TokenType.RBRACKET),
            Map.entry("{", TokenType.LBRACE),
            Map.entry("}", TokenType.RBRACE),
            Map.entry(",", TokenType.COMMA),
            Map.entry(":", TokenType.COLON),
            Map.entry(".", TokenType.DOT),
            Map.entry(";", TokenType.SEMICOLON)
    );

    private Lexer() {
    }

    public static LexerResult lex(String source) {
        Objects.requireNonNull(source, "source");
        return new Scan(source).run();
    }

    public static Set<String> keywords() {
        return Set.copyOf(KEYWORDS.keySet());
    }

    private record Line(int number, int startOffset, String text, String terminator) {
    }

    private record Delimiter(char expectedClosing, SourceLocation location) {
    }

    private static final class Scan {
        private final String source;
        private final List<Line> lines;
        private final List<Token> tokens = new ArrayList<>();
        private final List<LexicalDiagnostic> diagnostics = new ArrayList<>();
        private final List<Integer> indents = new ArrayList<>(List.of(0));
        private final Deque<Delimiter> delimiters = new ArrayDeque<>();
        private boolean lineHasCode;

        private Scan(String source) {
            this.source = source;
            this.lines = splitLines(source);
        }

        private LexerResult run() {
            for (Line line : lines) {
                scanLine(line);
            }

            SourceLocation eofLocation = eofLocation();
            while (!delimiters.isEmpty()) {
                Delimiter delimiter = delimiters.pop();
                addDiagnostic(delimiter.location(), "UNCLOSED_DELIMITER",
                        "Unclosed delimiter; expected '" + delimiter.expectedClosing() + "'.");
            }
            while (indents.size() > 1) {
                indents.remove(indents.size() - 1);
                addToken(TokenType.DEDENT, "", eofLocation);
            }
            addToken(TokenType.EOF, "", eofLocation);
            return new LexerResult(tokens, diagnostics);
        }

        private void scanLine(Line line) {
            lineHasCode = false;
            String text = line.text();
            int start = 0;

            if (delimiters.isEmpty()) {
                int codeStart = indentationEnd(text);
                if (codeStart == text.length() || text.charAt(codeStart) == '#') {
                    return;
                }
                processIndentation(line, codeStart);
                start = codeStart;
            }

            int index = start;
            while (index < text.length()) {
                char current = text.charAt(index);
                if (Character.isWhitespace(current)) {
                    index++;
                    continue;
                }
                if (current == '#') {
                    break;
                }
                index = scanToken(line, index);
            }

            if (delimiters.isEmpty() && lineHasCode) {
                addToken(TokenType.NEWLINE, line.terminator(), location(line, text.length()));
            }
        }

        private int scanToken(Line line, int index) {
            String text = line.text();
            char current = text.charAt(index);

            if (isIdentifierStart(current)) {
                return scanIdentifier(line, index);
            }
            if (Character.isDigit(current)
                    || current == '.' && index + 1 < text.length() && Character.isDigit(text.charAt(index + 1))) {
                return scanNumber(line, index);
            }
            if (current == '\'' || current == '"') {
                return scanString(line, index);
            }

            TokenType delimiterType = delimiterType(current);
            if (delimiterType != null) {
                SourceLocation location = location(line, index);
                addToken(delimiterType, String.valueOf(current), location);
                lineHasCode = true;
                if (isOpeningDelimiter(current)) {
                    delimiters.push(new Delimiter(expectedClosing(current), location));
                } else if (delimiters.isEmpty() || delimiters.peek().expectedClosing() != current) {
                    addDiagnostic(location, "UNMATCHED_DELIMITER", "Unmatched delimiter '" + current + "'.");
                } else {
                    delimiters.pop();
                }
                return index + 1;
            }

            for (int length = 3; length >= 1; length--) {
                if (index + length <= text.length()) {
                    String candidate = text.substring(index, index + length);
                    TokenType type = OPERATORS.get(candidate);
                    if (type != null) {
                        addToken(type, candidate, location(line, index));
                        lineHasCode = true;
                        return index + length;
                    }
                }
            }

            addDiagnostic(location(line, index), "ILLEGAL_CHARACTER", "Unexpected character '" + current + "'.");
            return index + 1;
        }

        private int scanIdentifier(Line line, int index) {
            String text = line.text();
            int end = index + 1;
            while (end < text.length() && isIdentifierPart(text.charAt(end))) {
                end++;
            }
            String lexeme = text.substring(index, end);
            TokenType type = KEYWORDS.getOrDefault(lexeme, TokenType.IDENTIFIER);
            addToken(type, lexeme, location(line, index));
            lineHasCode = true;
            return end;
        }

        private int scanNumber(Line line, int index) {
            String text = line.text();
            if (text.charAt(index) == '0' && index + 1 < text.length()
                    && "xXoObB".indexOf(text.charAt(index + 1)) >= 0) {
                return scanBaseNumber(line, index);
            }

            int start = index;
            int end = index;
            boolean floating = false;
            boolean valid = true;

            if (text.charAt(end) == '.') {
                floating = true;
                end++;
            }
            while (end < text.length() && isDecimalDigitOrUnderscore(text.charAt(end))) {
                end++;
            }
            if (end < text.length() && text.charAt(end) == '.') {
                floating = true;
                end++;
                while (end < text.length() && isDecimalDigitOrUnderscore(text.charAt(end))) {
                    end++;
                }
            }
            if (end < text.length() && (text.charAt(end) == 'e' || text.charAt(end) == 'E')) {
                floating = true;
                end++;
                if (end < text.length() && (text.charAt(end) == '+' || text.charAt(end) == '-')) {
                    end++;
                }
                int exponentStart = end;
                while (end < text.length() && isDecimalDigitOrUnderscore(text.charAt(end))) {
                    end++;
                }
                if (exponentStart == end) {
                    valid = false;
                }
            }

            valid &= hasValidUnderscores(text.substring(start, end), 10);
            if (end < text.length() && Character.isLetter(text.charAt(end))) {
                valid = false;
                while (end < text.length() && isIdentifierPart(text.charAt(end))) {
                    end++;
                }
            }

            SourceLocation location = location(line, start);
            if (valid) {
                addToken(floating ? TokenType.FLOAT : TokenType.INTEGER, text.substring(start, end), location);
                lineHasCode = true;
            } else {
                addDiagnostic(location, "INVALID_NUMBER", "Invalid numeric literal.");
            }
            return end;
        }

        private int scanBaseNumber(Line line, int index) {
            String text = line.text();
            char prefix = text.charAt(index + 1);
            int radix = switch (Character.toLowerCase(prefix)) {
                case 'x' -> 16;
                case 'o' -> 8;
                case 'b' -> 2;
                default -> throw new IllegalStateException("Unexpected base prefix");
            };

            int start = index;
            int digitsStart = index + 2;
            int end = digitsStart;
            while (end < text.length()
                    && (Character.digit(text.charAt(end), radix) >= 0 || text.charAt(end) == '_')) {
                end++;
            }

            boolean valid = end > digitsStart && hasValidUnderscores(text.substring(start, end), radix);
            if (end < text.length() && isIdentifierPart(text.charAt(end))) {
                valid = false;
                while (end < text.length() && isIdentifierPart(text.charAt(end))) {
                    end++;
                }
            }

            SourceLocation location = location(line, start);
            if (valid) {
                addToken(TokenType.INTEGER, text.substring(start, end), location);
                lineHasCode = true;
            } else {
                addDiagnostic(location, "INVALID_NUMBER", "Invalid base-prefixed integer literal.");
            }
            return end;
        }

        private int scanString(Line line, int index) {
            String text = line.text();
            char quote = text.charAt(index);
            int end = index + 1;
            boolean closed = false;

            while (end < text.length()) {
                char current = text.charAt(end);
                if (current == '\\') {
                    end = Math.min(end + 2, text.length());
                    continue;
                }
                if (current == quote) {
                    closed = true;
                    end++;
                    break;
                }
                end++;
            }

            SourceLocation location = location(line, index);
            if (!closed) {
                addDiagnostic(location, "UNTERMINATED_STRING", "Unterminated string literal.");
                return end;
            }

            addToken(TokenType.STRING, text.substring(index, end), location);
            lineHasCode = true;
            return end;
        }

        private void processIndentation(Line line, int codeStart) {
            String text = line.text();
            int width = 0;
            for (int index = 0; index < codeStart; index++) {
                char current = text.charAt(index);
                if (current == '\t') {
                    width = (width / 8 + 1) * 8;
                    addDiagnostic(location(line, index), "TAB_INDENTATION",
                            "Tabs are not allowed in indentation; use spaces.");
                } else {
                    width++;
                }
            }

            int currentWidth = indents.get(indents.size() - 1);
            SourceLocation location = location(line, codeStart);
            if (width > currentWidth) {
                indents.add(width);
                addToken(TokenType.INDENT, text.substring(0, codeStart), location);
            } else if (width < currentWidth) {
                if (!indents.contains(width)) {
                    addDiagnostic(location, "INCONSISTENT_DEDENT",
                            "Dedent does not match an outer indentation level.");
                    return;
                }
                while (indents.get(indents.size() - 1) > width) {
                    indents.remove(indents.size() - 1);
                    addToken(TokenType.DEDENT, "", location);
                }
            }
        }

        private static int indentationEnd(String text) {
            int index = 0;
            while (index < text.length() && (text.charAt(index) == ' ' || text.charAt(index) == '\t')) {
                index++;
            }
            return index;
        }

        private static boolean hasValidUnderscores(String lexeme, int radix) {
            for (int index = 0; index < lexeme.length(); index++) {
                if (lexeme.charAt(index) == '_'
                        && (index == 0 || index + 1 == lexeme.length()
                        || Character.digit(lexeme.charAt(index - 1), radix) < 0
                        || Character.digit(lexeme.charAt(index + 1), radix) < 0)) {
                    return false;
                }
            }
            return true;
        }

        private static boolean isDecimalDigitOrUnderscore(char current) {
            return Character.isDigit(current) || current == '_';
        }

        private static boolean isIdentifierStart(char current) {
            return Character.isLetter(current) || current == '_';
        }

        private static boolean isIdentifierPart(char current) {
            return Character.isLetterOrDigit(current) || current == '_';
        }

        private static TokenType delimiterType(char current) {
            return switch (current) {
                case '(' -> TokenType.LPAREN;
                case ')' -> TokenType.RPAREN;
                case '[' -> TokenType.LBRACKET;
                case ']' -> TokenType.RBRACKET;
                case '{' -> TokenType.LBRACE;
                case '}' -> TokenType.RBRACE;
                default -> null;
            };
        }

        private static boolean isOpeningDelimiter(char current) {
            return current == '(' || current == '[' || current == '{';
        }

        private static char expectedClosing(char current) {
            return switch (current) {
                case '(' -> ')';
                case '[' -> ']';
                case '{' -> '}';
                default -> throw new IllegalArgumentException("Not an opening delimiter");
            };
        }

        private static List<Line> splitLines(String source) {
            List<Line> lines = new ArrayList<>();
            int start = 0;
            int number = 1;
            int index = 0;
            while (index < source.length()) {
                char current = source.charAt(index);
                if (current == '\n' || current == '\r') {
                    String terminator = current == '\r' && index + 1 < source.length()
                            && source.charAt(index + 1) == '\n' ? "\r\n" : String.valueOf(current);
                    lines.add(new Line(number, start, source.substring(start, index), terminator));
                    index += terminator.length();
                    start = index;
                    number++;
                } else {
                    index++;
                }
            }
            lines.add(new Line(number, start, source.substring(start), ""));
            return lines;
        }

        private SourceLocation eofLocation() {
            Line last = lines.get(lines.size() - 1);
            return new SourceLocation(source.length(), last.number(), last.text().length() + 1);
        }

        private static SourceLocation location(Line line, int columnIndex) {
            return new SourceLocation(line.startOffset() + columnIndex, line.number(), columnIndex + 1);
        }

        private void addToken(TokenType type, String lexeme, SourceLocation location) {
            tokens.add(new Token(type, lexeme, location));
        }

        private void addDiagnostic(SourceLocation location, String code, String message) {
            diagnostics.add(new LexicalDiagnostic(location, code, message));
        }
    }
}
