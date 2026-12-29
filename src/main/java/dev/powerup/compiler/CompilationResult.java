package dev.powerup.compiler;

import dev.powerup.runtime.pbc.PbcModule;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record CompilationResult(Optional<PbcModule> module, List<CompilationDiagnostic> diagnostics) {
    public CompilationResult {
        module = Objects.requireNonNull(module, "module");
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }

    public static CompilationResult success(PbcModule module) {
        return new CompilationResult(Optional.of(Objects.requireNonNull(module, "module")), List.of());
    }

    public static CompilationResult failure(List<CompilationDiagnostic> diagnostics) {
        return new CompilationResult(Optional.empty(), diagnostics);
    }

    public boolean isSuccess() {
        return module.isPresent() && diagnostics.isEmpty();
    }

    public boolean hasErrors() {
        return !isSuccess();
    }

    public boolean isValid() {
        return isSuccess();
    }

    public PbcModule moduleOrThrow() {
        return module.orElseThrow(() -> new IllegalStateException("Compilation did not produce a module"));
    }
}
