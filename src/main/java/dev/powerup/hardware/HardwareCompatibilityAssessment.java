package dev.powerup.hardware;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

final class HardwareCompatibilityAssessment {
    private final HardwareCompatibilityDimension dimension;
    private final EnumMap<HardwareCompatibilityDimension, HardwareCompatibilityStatus> dimensionStatuses =
            new EnumMap<>(HardwareCompatibilityDimension.class);
    private HardwareCompatibilityStatus status = HardwareCompatibilityStatus.COMPATIBLE;
    private final List<HardwareCompatibilityDiagnostic> diagnostics = new ArrayList<>();
    private final List<HardwareCompatibilityNegotiation> negotiations = new ArrayList<>();

    HardwareCompatibilityAssessment() {
        this(null);
    }

    HardwareCompatibilityAssessment(HardwareCompatibilityDimension dimension) {
        this.dimension = dimension;
    }

    void add(HardwareCompatibilityStatus candidate, HardwareCompatibilityDiagnostic diagnostic) {
        add(candidate);
        diagnostics.add(diagnostic);
    }

    void add(HardwareCompatibilityStatus candidate, HardwareCompatibilityNegotiation negotiation) {
        add(candidate);
        negotiations.add(negotiation);
    }

    void add(HardwareCompatibilityStatus candidate) {
        status = HardwareCompatibilitySupport.stronger(status, candidate);
        if (dimension != null) {
            dimensionStatuses.merge(dimension, candidate, HardwareCompatibilityStatus::stronger);
        }
    }

    void addDimension(HardwareCompatibilityDimension dimension, HardwareCompatibilityStatus candidate) {
        status = HardwareCompatibilitySupport.stronger(status, candidate);
        dimensionStatuses.merge(dimension, candidate, HardwareCompatibilityStatus::stronger);
    }

    void addDiagnosticOnly(HardwareCompatibilityDiagnostic diagnostic) {
        diagnostics.add(diagnostic);
    }

    void addNegotiationOnly(HardwareCompatibilityNegotiation negotiation) {
        negotiations.add(negotiation);
    }

    Map<HardwareCompatibilityDimension, HardwareCompatibilityStatus> dimensionStatuses() {
        return dimensionStatuses;
    }

    HardwareCompatibilityRuleOutcome outcome() {
        return new HardwareCompatibilityRuleOutcome(status, diagnostics, negotiations);
    }
}
