package dev.powerup.hardware.engineering;

import java.util.ArrayList;
import java.util.List;

final class EngineeringRuleContext {
    private final EngineeringValidationDimension dimension;
    private final List<EngineeringDiagnostic> diagnostics = new ArrayList<>();
    private EngineeringValidationStatus status = EngineeringValidationStatus.COMPATIBLE;

    EngineeringRuleContext(EngineeringValidationDimension dimension) {
        this.dimension = dimension;
    }

    void error(String code, String message, String parameter, String expected, String actual) {
        status = worst(status, EngineeringValidationStatus.INCOMPATIBLE);
        diagnostics.add(EngineeringDiagnostic.of(code, dimension, EngineeringValidationSeverity.ERROR, message,
                parameter, expected, actual));
    }

    void limitation(String code, String message, String parameter, String expected, String actual) {
        status = worst(status, EngineeringValidationStatus.COMPATIBLE_WITH_LIMITATIONS);
        diagnostics.add(EngineeringDiagnostic.of(code, dimension, EngineeringValidationSeverity.INFO, message,
                parameter, expected, actual));
    }

    void requires(String code, String message, String parameter, String expected, String actual) {
        status = worst(status, EngineeringValidationStatus.REQUIRES_FIRMWARE_OR_CONFIGURATION);
        diagnostics.add(EngineeringDiagnostic.of(code, dimension, EngineeringValidationSeverity.WARNING, message,
                parameter, expected, actual));
    }

    void insufficient(String code, String message, String parameter, String expected, String actual) {
        status = worst(status, EngineeringValidationStatus.INSUFFICIENT_INFORMATION);
        diagnostics.add(EngineeringDiagnostic.of(code, dimension, EngineeringValidationSeverity.WARNING, message,
                parameter, expected, actual));
    }

    EngineeringRuleResult result() {
        return new EngineeringRuleResult(status, diagnostics);
    }

    private static EngineeringValidationStatus worst(EngineeringValidationStatus left,
                                                     EngineeringValidationStatus right) {
        return left.rank() >= right.rank() ? left : right;
    }
}
