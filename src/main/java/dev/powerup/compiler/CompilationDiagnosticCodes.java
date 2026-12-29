package dev.powerup.compiler;

public final class CompilationDiagnosticCodes {
    public static final String VALIDATION_FAILED = "VALIDATION_FAILED";
    public static final String RESOLUTION_FAILED = "RESOLUTION_FAILED";
    public static final String UNSUPPORTED_AST = "UNSUPPORTED_AST";
    public static final String GENERATOR_EXECUTION_UNAVAILABLE = "GENERATOR_EXECUTION_UNAVAILABLE";
    public static final String INVALID_LITERAL = "INVALID_LITERAL";
    public static final String INVALID_NAME = "INVALID_NAME";
    public static final String INVALID_BINDING = "INVALID_BINDING";
    public static final String COMPILATION_LIMIT = "COMPILATION_LIMIT";
    public static final String INVALID_CONTROL_FLOW = "INVALID_CONTROL_FLOW";
    public static final String STACK_UNDERFLOW = "STACK_UNDERFLOW";
    public static final String STACK_MERGE = "STACK_MERGE";
    public static final String JUMP_RELOCATION_FAILED = "JUMP_RELOCATION_FAILED";
    public static final String VERIFICATION_FAILED = "VERIFICATION_FAILED";
    public static final String TYPE_CHECK_FAILED = "TYPE_CHECK_FAILED";
    public static final String INTERNAL_COMPILATION_ERROR = "INTERNAL_COMPILATION_ERROR";

    private CompilationDiagnosticCodes() {
    }
}
