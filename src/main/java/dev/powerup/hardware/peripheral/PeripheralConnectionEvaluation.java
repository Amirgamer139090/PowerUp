package dev.powerup.hardware.peripheral;

import dev.powerup.hardware.HardwareCompatibilityDiagnostic;
import dev.powerup.hardware.HardwareCompatibilityStatus;
import dev.powerup.hardware.HardwareProtocolCompatibility;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

public record PeripheralConnectionEvaluation(PeripheralConnectionStatus status,
                                             HardwareCompatibilityStatus compatibilityStatus,
                                             List<HardwareCompatibilityDiagnostic> diagnostics,
                                             Optional<HardwareProtocolCompatibility.Mode> negotiatedProtocol,
                                             OptionalDouble negotiatedBandwidthMegabitsPerSecond,
                                             OptionalDouble powerDemandWatts,
                                             OptionalDouble availablePowerWatts) {
    private static final Comparator<HardwareCompatibilityDiagnostic> DIAGNOSTIC_ORDER = Comparator
            .comparing((HardwareCompatibilityDiagnostic value) -> value.dimension().ordinal())
            .thenComparing(HardwareCompatibilityDiagnostic::code)
            .thenComparing(HardwareCompatibilityDiagnostic::message)
            .thenComparing(value -> value.components().toString())
            .thenComparing(value -> value.values().toString());

    public PeripheralConnectionEvaluation {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(compatibilityStatus, "compatibilityStatus");
        Objects.requireNonNull(negotiatedProtocol, "negotiatedProtocol");
        Objects.requireNonNull(negotiatedBandwidthMegabitsPerSecond, "negotiatedBandwidthMegabitsPerSecond");
        Objects.requireNonNull(powerDemandWatts, "powerDemandWatts");
        Objects.requireNonNull(availablePowerWatts, "availablePowerWatts");
        List<HardwareCompatibilityDiagnostic> sorted = new ArrayList<>(Objects.requireNonNull(diagnostics, "diagnostics"));
        sorted.sort(DIAGNOSTIC_ORDER);
        diagnostics = List.copyOf(sorted);
        if (diagnostics.size() > 128) {
            throw new IllegalArgumentException("Peripheral diagnostics exceed their bound");
        }
    }

    public PeripheralConnectionStatus overall() {
        return status;
    }

    public HardwareCompatibilityStatus compatibility() {
        return compatibilityStatus;
    }

    public Optional<HardwareProtocolCompatibility.Mode> negotiatedMode() {
        return negotiatedProtocol;
    }

    public OptionalDouble bandwidthMegabitsPerSecond() {
        return negotiatedBandwidthMegabitsPerSecond;
    }

    public boolean compatible() {
        return status == PeripheralConnectionStatus.COMPATIBLE;
    }

    public static PeripheralConnectionEvaluation of(PeripheralConnectionStatus status,
                                                     HardwareCompatibilityStatus compatibilityStatus,
                                                     List<HardwareCompatibilityDiagnostic> diagnostics,
                                                     Optional<HardwareProtocolCompatibility.Mode> negotiatedProtocol,
                                                     OptionalDouble negotiatedBandwidthMegabitsPerSecond,
                                                     OptionalDouble powerDemandWatts,
                                                     OptionalDouble availablePowerWatts) {
        return new PeripheralConnectionEvaluation(status, compatibilityStatus, diagnostics, negotiatedProtocol,
                negotiatedBandwidthMegabitsPerSecond, powerDemandWatts, availablePowerWatts);
    }
}
