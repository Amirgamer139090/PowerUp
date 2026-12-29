package dev.powerup.compiler;

import dev.powerup.language.ast.Ast.Program;
import java.util.Objects;

public final class Compiler {
    private Compiler() {
    }

    public static CompilationResult compile(Program program) {
        return compile(program, CompilerOptions.defaults());
    }

    public static CompilationResult compile(Program program, CompilerOptions options) {
        Objects.requireNonNull(program, "program");
        Objects.requireNonNull(options, "options");
        return CompilerEngine.compile(program, options);
    }
}
