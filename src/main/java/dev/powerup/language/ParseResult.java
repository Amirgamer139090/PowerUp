package dev.powerup.language;

import dev.powerup.language.ast.Ast;
import java.util.List;
import java.util.Objects;

public record ParseResult(Ast.Program program, List<ParserDiagnostic> diagnostics) {
    public ParseResult {
        program = Objects.requireNonNull(program, "program");
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }

    public boolean hasErrors() {
        return !diagnostics.isEmpty();
    }
}
