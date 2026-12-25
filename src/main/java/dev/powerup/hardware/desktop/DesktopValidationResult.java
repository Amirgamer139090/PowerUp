package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareCompatibilityNegotiation;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public record DesktopValidationResult(DesktopValidationStatus overall,
                                      Map<DesktopValidationDimension, DesktopValidationStatus> dimensions,
                                      List<DesktopDiagnostic> diagnostics,
                                      List<HardwareCompatibilityNegotiation> negotiations) {
    private static final Comparator<DesktopDiagnostic> DIAGNOSTIC_ORDER = Comparator
            .comparing((DesktopDiagnostic value) -> value.dimension().ordinal())
            .thenComparing(DesktopDiagnostic::code)
            .thenComparing(value -> value.slot().map(DesktopSlotKey::id).orElse(""))
            .thenComparing(value -> value.componentId().map(Object::toString).orElse(""))
            .thenComparing(DesktopDiagnostic::message);
    private static final Comparator<HardwareCompatibilityNegotiation> NEGOTIATION_ORDER = Comparator
            .comparing(HardwareCompatibilityNegotiation::connectionId)
            .thenComparing(value -> value.protocol().name())
            .thenComparingInt(HardwareCompatibilityNegotiation::version);

    public DesktopValidationResult {
        Objects.requireNonNull(overall, "overall");
        Objects.requireNonNull(dimensions, "dimensions");
        EnumMap<DesktopValidationDimension, DesktopValidationStatus> copy = new EnumMap<>(DesktopValidationDimension.class);
        dimensions.forEach((dimension, status) -> copy.put(Objects.requireNonNull(dimension), Objects.requireNonNull(status)));
        dimensions = Collections.unmodifiableMap(copy);
        List<DesktopDiagnostic> sorted = new ArrayList<>(Objects.requireNonNull(diagnostics, "diagnostics"));
        sorted.sort(DIAGNOSTIC_ORDER);
        if (sorted.size() > DesktopLimits.MAX_DIAGNOSTICS) {
            throw new IllegalArgumentException("Desktop validation exceeds its diagnostic bound");
        }
        diagnostics = List.copyOf(sorted);
        List<HardwareCompatibilityNegotiation> sortedNegotiations = new ArrayList<>(
                Objects.requireNonNull(negotiations, "negotiations"));
        sortedNegotiations.sort(NEGOTIATION_ORDER);
        negotiations = List.copyOf(sortedNegotiations);
        if (negotiations.size() > DesktopLimits.MAX_DATA_CONNECTIONS) {
            throw new IllegalArgumentException("Desktop validation exceeds its negotiation bound");
        }
    }

    public static DesktopValidationResult of(Collection<DesktopDiagnostic> diagnostics,
                                             List<HardwareCompatibilityNegotiation> negotiations,
                                             Map<DesktopValidationDimension, DesktopValidationStatus> baseDimensions) {
        EnumMap<DesktopValidationDimension, DesktopValidationStatus> dimensions =
                new EnumMap<>(DesktopValidationDimension.class);
        dimensions.putAll(baseDimensions);
        for (DesktopDiagnostic diagnostic : diagnostics) {
            dimensions.merge(diagnostic.dimension(), diagnostic.status(), DesktopValidationStatus::stronger);
        }
        DesktopValidationStatus overall = DesktopValidationStatus.overall(dimensions.values());
        return new DesktopValidationResult(overall, dimensions, List.copyOf(diagnostics), negotiations);
    }

    public DesktopValidationStatus status(DesktopValidationDimension dimension) {
        return dimensions.getOrDefault(dimension, DesktopValidationStatus.INSUFFICIENT_INFORMATION);
    }

    public Optional<DesktopDiagnostic> diagnostic(String code) {
        return diagnostics.stream().filter(value -> value.code().equals(code)).findFirst();
    }
}
