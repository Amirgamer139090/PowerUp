package dev.powerup.hardware.engineering;

import java.util.List;
import java.util.Objects;

public record EngineeringRuleResult(EngineeringValidationStatus status, List<EngineeringDiagnostic> diagnostics) {
    public EngineeringRuleResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(diagnostics, "diagnostics");
        if (diagnostics.size() > EngineeringLimits.MAX_DIAGNOSTICS) {
            throw new IllegalArgumentException("Too many engineering rule diagnostics");
        }
        diagnostics = EngineeringSupport.sortedList(diagnostics, EngineeringDiagnostic.ORDER);
    }

    public static EngineeringRuleResult of(EngineeringValidationStatus status,
                                           List<EngineeringDiagnostic> diagnostics) {
        return new EngineeringRuleResult(status, diagnostics);
    }

    public static EngineeringRuleResult compatible() {
        return new EngineeringRuleResult(EngineeringValidationStatus.COMPATIBLE, List.of());
    }
}
