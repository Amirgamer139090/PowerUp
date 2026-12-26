package dev.powerup.blueprint.editor;

import dev.powerup.blueprint.BlueprintDiagnostic;
import java.util.List;
import java.util.Objects;

public final class BlueprintGraphCodecException extends RuntimeException {
    private final String code;
    private final List<BlueprintDiagnostic> diagnostics;

    public BlueprintGraphCodecException(String code, String message) {
        this(code, message, List.of(new BlueprintDiagnostic(code, message, "graph")));
    }

    public BlueprintGraphCodecException(String code, String message, List<BlueprintDiagnostic> diagnostics) {
        super(Objects.requireNonNull(message, "message"));
        this.code = Objects.requireNonNull(code, "code");
        this.diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
        if (this.diagnostics.isEmpty()) {
            throw new IllegalArgumentException("Codec diagnostics must not be empty");
        }
    }

    public String code() {
        return code;
    }

    public List<BlueprintDiagnostic> diagnostics() {
        return diagnostics;
    }
}
