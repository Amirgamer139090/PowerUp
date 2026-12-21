package dev.powerup.compiler;

final class CompilationException extends Exception {
    private final CompilationDiagnostic diagnostic;

    CompilationException(CompilationDiagnostic diagnostic) {
        super(diagnostic.message());
        this.diagnostic = diagnostic;
    }

    CompilationDiagnostic diagnostic() {
        return diagnostic;
    }
}
