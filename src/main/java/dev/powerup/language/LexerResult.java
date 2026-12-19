package dev.powerup.language;

import java.util.List;
import java.util.Objects;

public record LexerResult(List<Token> tokens, List<LexicalDiagnostic> diagnostics) {
    public LexerResult {
        Objects.requireNonNull(tokens, "tokens");
        Objects.requireNonNull(diagnostics, "diagnostics");
        tokens = List.copyOf(tokens);
        diagnostics = List.copyOf(diagnostics);
    }

    public boolean hasErrors() {
        return !diagnostics.isEmpty();
    }
}
