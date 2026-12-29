package dev.powerup.tooling.lang;

import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.Parser;
import java.util.Objects;

public final class SourceFormatter {
    private SourceFormatter() {
    }

    public static String format(String source) {
        Objects.requireNonNull(source, "source");
        if (source.length() > 1_000_000) {
            return source;
        }
        LexerResult lexed = Lexer.lex(source);
        if (!lexed.diagnostics().isEmpty() || Parser.parse(lexed.tokens()).hasErrors()) {
            return source;
        }
        StringBuilder result = new StringBuilder(source.length() + 1);
        int lineStart = 0;
        for (int index = 0; index <= source.length(); index++) {
            if (index == source.length() || source.charAt(index) == '\n') {
                int contentEnd = index;
                if (index < source.length() && index > lineStart && source.charAt(index - 1) == '\r') {
                    contentEnd = index - 1;
                }
                int trailing = contentEnd;
                if (!hasComment(source.substring(lineStart, contentEnd))) {
                    while (trailing > lineStart) {
                        char character = source.charAt(trailing - 1);
                        if (character != ' ' && character != '\t') {
                            break;
                        }
                        trailing--;
                    }
                }
                result.append(source, lineStart, trailing);
                if (index < source.length()) {
                    if (contentEnd < index) {
                        result.append('\r');
                    }
                    result.append('\n');
                }
                lineStart = index + 1;
            }
        }
        if (result.length() == 0 || result.charAt(result.length() - 1) != '\n') {
            result.append('\n');
        }
        return result.toString();
    }

    public static boolean isIdempotent(String source) {
        String once = format(source);
        return once.equals(format(once));
    }

    private static boolean hasComment(String line) {
        char quote = 0;
        boolean escaped = false;
        for (int index = 0; index < line.length(); index++) {
            char character = line.charAt(index);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (character == '\\' && quote != 0) {
                escaped = true;
                continue;
            }
            if (quote != 0) {
                if (character == quote) {
                    quote = 0;
                }
            } else if (character == '\'' || character == '"') {
                quote = character;
            } else if (character == '#') {
                return true;
            }
        }
        return false;
    }
}
