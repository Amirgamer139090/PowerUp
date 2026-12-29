package dev.powerup.hardware.desktop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

public record DesktopDiagnostic(DesktopValidationDimension dimension, DesktopValidationStatus status,
                                DesktopDiagnosticSeverity severity, String code, String message,
                                Optional<DesktopSlotKey> slot, Optional<UUID> componentId,
                                List<DesktopDiagnosticValue> values) {
    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    public DesktopDiagnostic {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(severity, "severity");
        code = DesktopSupport.text("code", code, 64);
        if (!CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("Desktop diagnostic code must use stable upper-case syntax");
        }
        message = DesktopSupport.text("message", message, 512);
        Objects.requireNonNull(slot, "slot");
        Objects.requireNonNull(componentId, "componentId");
        values = List.copyOf(Objects.requireNonNull(values, "values"));
        if (values.size() > 32) {
            throw new IllegalArgumentException("Desktop diagnostic has too many values");
        }
        values = new ArrayList<>(values).stream().sorted(Comparator.comparing(DesktopDiagnosticValue::name)
                .thenComparing(DesktopDiagnosticValue::value).thenComparing(DesktopDiagnosticValue::unit)).toList();
    }

    public static DesktopDiagnostic of(DesktopValidationDimension dimension, DesktopValidationStatus status,
                                       String code, String message, Optional<DesktopSlotKey> slot,
                                       Optional<UUID> componentId, List<DesktopDiagnosticValue> values) {
        DesktopDiagnosticSeverity severity = switch (status) {
            case COMPATIBLE, COMPATIBLE_WITH_LIMITATIONS -> DesktopDiagnosticSeverity.INFO;
            case INSUFFICIENT_INFORMATION, INCOMPLETE, REQUIRES_FIRMWARE_OR_CONFIGURATION -> DesktopDiagnosticSeverity.WARNING;
            case OPERATIONALLY_BLOCKED, INCOMPATIBLE -> DesktopDiagnosticSeverity.ERROR;
        };
        return new DesktopDiagnostic(dimension, status, severity, code, message, slot, componentId, values);
    }

    public static DesktopDiagnostic of(DesktopValidationDimension dimension, DesktopValidationStatus status,
                                       String code, String message) {
        return of(dimension, status, code, message, Optional.empty(), Optional.empty(), List.of());
    }
}
