package dev.powerup.hardware.desktop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public record DesktopPostResult(DesktopReadinessState state, DesktopValidationResult validation,
                                List<DesktopDiagnostic> diagnostics) {
    public DesktopPostResult {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(validation, "validation");
        List<DesktopDiagnostic> sorted = new ArrayList<>(Objects.requireNonNull(diagnostics, "diagnostics"));
        sorted.sort(Comparator.comparing((DesktopDiagnostic value) -> value.dimension().ordinal())
                .thenComparing(DesktopDiagnostic::code).thenComparing(DesktopDiagnostic::message));
        diagnostics = List.copyOf(sorted);
        if (diagnostics.size() > DesktopLimits.MAX_DIAGNOSTICS) {
            throw new IllegalArgumentException("Desktop POST diagnostics exceed their bound");
        }
    }
}
