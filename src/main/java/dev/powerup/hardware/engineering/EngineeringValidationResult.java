package dev.powerup.hardware.engineering;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record EngineeringValidationResult(EngineeringDesignKey designKey, String profileId,
                                          EngineeringValidationStatus status,
                                          Map<EngineeringValidationDimension, EngineeringValidationStatus> dimensions,
                                          List<EngineeringDiagnostic> diagnostics) {
    public EngineeringValidationResult {
        Objects.requireNonNull(designKey, "designKey");
        profileId = EngineeringSupport.text("profileId", profileId, EngineeringLimits.MAX_ID_LENGTH, false);
        EngineeringSupport.utf8Bound("profileId", profileId, EngineeringLimits.MAX_ID_LENGTH);
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(dimensions, "dimensions");
        if (dimensions.size() > EngineeringValidationDimension.values().length) {
            throw new IllegalArgumentException("Too many engineering validation dimensions");
        }
        EnumMap<EngineeringValidationDimension, EngineeringValidationStatus> copy =
                new EnumMap<>(EngineeringValidationDimension.class);
        dimensions.forEach((key, value) -> {
            Objects.requireNonNull(key, "dimension");
            Objects.requireNonNull(value, "dimensionStatus");
            copy.put(key, value);
        });
        dimensions = java.util.Collections.unmodifiableMap(copy);
        Objects.requireNonNull(diagnostics, "diagnostics");
        if (diagnostics.size() > EngineeringLimits.MAX_DIAGNOSTICS) {
            throw new IllegalArgumentException("Too many engineering diagnostics");
        }
        diagnostics = EngineeringSupport.sortedList(diagnostics, EngineeringDiagnostic.ORDER);
    }

    public boolean valid() {
        return status == EngineeringValidationStatus.COMPATIBLE
                || status == EngineeringValidationStatus.COMPATIBLE_WITH_LIMITATIONS;
    }

    public boolean registrationEligible() {
        return valid() && diagnostics.stream().noneMatch(diagnostic -> diagnostic.severity() == EngineeringValidationSeverity.ERROR);
    }

    public boolean hasInsufficientInformation() {
        return status == EngineeringValidationStatus.INSUFFICIENT_INFORMATION || dimensions.containsValue(
                EngineeringValidationStatus.INSUFFICIENT_INFORMATION);
    }
}
