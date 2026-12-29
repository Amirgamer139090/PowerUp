package dev.powerup.hardware;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public record HardwareCompatibilityRuleOutcome(HardwareCompatibilityStatus status,
                                                List<HardwareCompatibilityDiagnostic> diagnostics,
                                                List<HardwareCompatibilityNegotiation> negotiations) {
    private static final Comparator<HardwareCompatibilityDiagnostic> DIAGNOSTIC_ORDER = Comparator
            .comparing((HardwareCompatibilityDiagnostic value) -> value.dimension().name())
            .thenComparing(HardwareCompatibilityDiagnostic::code)
            .thenComparing(HardwareCompatibilityDiagnostic::message)
            .thenComparing(value -> value.components().toString())
            .thenComparing(value -> value.values().toString());

    public HardwareCompatibilityRuleOutcome {
        Objects.requireNonNull(status, "status");
        List<HardwareCompatibilityDiagnostic> sorted = new ArrayList<>(
                Objects.requireNonNull(diagnostics, "diagnostics"));
        sorted.sort(DIAGNOSTIC_ORDER);
        diagnostics = List.copyOf(sorted.stream().distinct().toList());
        negotiations = List.copyOf(Objects.requireNonNull(negotiations, "negotiations").stream().distinct().toList());
    }

    public static HardwareCompatibilityRuleOutcome of(HardwareCompatibilityStatus status) {
        return new HardwareCompatibilityRuleOutcome(status, List.of(), List.of());
    }

    public static HardwareCompatibilityRuleOutcome diagnostic(HardwareCompatibilityStatus status,
                                                               HardwareCompatibilityDiagnostic diagnostic) {
        return new HardwareCompatibilityRuleOutcome(status, List.of(diagnostic), List.of());
    }
}
