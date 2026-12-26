package dev.powerup.hardware;

import java.util.List;
import java.util.Objects;

public final class HardwareModelDefinitionException extends IllegalArgumentException {
    private final List<HardwareDiagnostic> diagnostics;

    public HardwareModelDefinitionException(List<HardwareDiagnostic> diagnostics) {
        super(diagnostics.isEmpty() ? "Invalid hardware model" : diagnostics.get(0).message());
        this.diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }

    public HardwareModelDefinitionException(String code, String message) {
        this(List.of(new HardwareDiagnostic(code, message)));
    }

    public List<HardwareDiagnostic> diagnostics() {
        return diagnostics;
    }
}
