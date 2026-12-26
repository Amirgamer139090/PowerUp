package dev.powerup.hardware;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public record HardwareCompatibilityResult(HardwareCompatibilityStatus overall,
                                           Map<HardwareCompatibilityDimension, HardwareCompatibilityStatus> dimensions,
                                           List<HardwareCompatibilityDiagnostic> diagnostics,
                                           List<HardwareCompatibilityNegotiation> negotiations) {
    private static final Comparator<HardwareCompatibilityDiagnostic> DIAGNOSTIC_ORDER = Comparator
            .comparing((HardwareCompatibilityDiagnostic value) -> value.dimension().ordinal())
            .thenComparing(HardwareCompatibilityDiagnostic::code)
            .thenComparing(HardwareCompatibilityDiagnostic::message)
            .thenComparing(value -> value.components().toString())
            .thenComparing(value -> value.values().toString());
    private static final Comparator<HardwareCompatibilityNegotiation> NEGOTIATION_ORDER = Comparator
            .comparing(HardwareCompatibilityNegotiation::connectionId)
            .thenComparing(value -> value.protocol().name())
            .thenComparingInt(HardwareCompatibilityNegotiation::version);

    public HardwareCompatibilityResult {
        Objects.requireNonNull(overall, "overall");
        Objects.requireNonNull(dimensions, "dimensions");
        EnumMap<HardwareCompatibilityDimension, HardwareCompatibilityStatus> copy =
                new EnumMap<>(HardwareCompatibilityDimension.class);
        dimensions.forEach((dimension, status) -> {
            copy.put(Objects.requireNonNull(dimension, "dimension"), Objects.requireNonNull(status, "status"));
        });
        dimensions = Collections.unmodifiableMap(copy);
        List<HardwareCompatibilityDiagnostic> sortedDiagnostics = new ArrayList<>(
                Objects.requireNonNull(diagnostics, "diagnostics"));
        sortedDiagnostics.sort(DIAGNOSTIC_ORDER);
        diagnostics = List.copyOf(sortedDiagnostics);
        List<HardwareCompatibilityNegotiation> sortedNegotiations = new ArrayList<>(
                Objects.requireNonNull(negotiations, "negotiations"));
        sortedNegotiations.sort(NEGOTIATION_ORDER);
        negotiations = List.copyOf(sortedNegotiations);
    }

    public HardwareCompatibilityStatus status(HardwareCompatibilityDimension dimension) {
        return dimensions.getOrDefault(dimension, HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION);
    }

    public Optional<HardwareCompatibilityDiagnostic> diagnostic(String code) {
        return diagnostics.stream().filter(value -> value.code().equals(code)).findFirst();
    }

    public static HardwareCompatibilityStatus overall(Iterable<HardwareCompatibilityStatus> statuses) {
        HardwareCompatibilityStatus result = HardwareCompatibilityStatus.COMPATIBLE;
        boolean seen = false;
        for (HardwareCompatibilityStatus status : statuses) {
            seen = true;
            result = HardwareCompatibilityStatus.stronger(result, status);
        }
        return seen ? result : HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION;
    }
}
