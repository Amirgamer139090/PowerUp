package dev.powerup.blueprint;

import dev.powerup.language.ast.Ast;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record BlueprintCompilationResult(Optional<Ast.Program> program, List<BlueprintDiagnostic> diagnostics,
                                         List<BlueprintSourceMapping> sourceMappings) {
    public BlueprintCompilationResult {
        program = Objects.requireNonNull(program, "program");
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
        sourceMappings = List.copyOf(Objects.requireNonNull(sourceMappings, "sourceMappings"));
    }

    public static BlueprintCompilationResult success(Ast.Program program,
                                                      List<BlueprintSourceMapping> sourceMappings) {
        return new BlueprintCompilationResult(Optional.of(Objects.requireNonNull(program, "program")), List.of(),
                sourceMappings);
    }

    public static BlueprintCompilationResult failure(List<BlueprintDiagnostic> diagnostics,
                                                      List<BlueprintSourceMapping> sourceMappings) {
        return new BlueprintCompilationResult(Optional.empty(), diagnostics, sourceMappings);
    }

    public boolean isSuccess() {
        return program.isPresent() && diagnostics.isEmpty();
    }

    public boolean hasErrors() {
        return !isSuccess();
    }

    public Ast.Program programOrThrow() {
        return program.orElseThrow(() -> new IllegalStateException("Blueprint compilation did not produce an AST"));
    }
}
