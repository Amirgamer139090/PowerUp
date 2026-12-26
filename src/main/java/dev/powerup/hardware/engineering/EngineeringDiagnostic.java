package dev.powerup.hardware.engineering;

import java.util.Comparator;
import java.util.Objects;
import java.util.regex.Pattern;

public record EngineeringDiagnostic(String code, EngineeringValidationDimension dimension,
                                    EngineeringValidationSeverity severity, String message, String parameter,
                                    String expected, String actual) {
    public static final Comparator<EngineeringDiagnostic> ORDER = Comparator
            .comparing((EngineeringDiagnostic value) -> value.dimension().ordinal())
            .thenComparing(EngineeringDiagnostic::code)
            .thenComparing(EngineeringDiagnostic::parameter)
            .thenComparing(EngineeringDiagnostic::expected)
            .thenComparing(EngineeringDiagnostic::actual)
            .thenComparing(EngineeringDiagnostic::message);
    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    public EngineeringDiagnostic {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(severity, "severity");
        if (code == null || !CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("Invalid engineering diagnostic code");
        }
        message = EngineeringSupport.text("message", message, 512, false);
        parameter = EngineeringSupport.text("parameter", parameter, EngineeringLimits.MAX_ID_LENGTH, true);
        expected = EngineeringSupport.text("expected", expected, 256, true);
        actual = EngineeringSupport.text("actual", actual, 256, true);
    }

    public static EngineeringDiagnostic of(String code, EngineeringValidationDimension dimension,
                                           EngineeringValidationSeverity severity, String message) {
        return new EngineeringDiagnostic(code, dimension, severity, message, "", "", "");
    }

    public static EngineeringDiagnostic of(String code, EngineeringValidationDimension dimension,
                                           EngineeringValidationSeverity severity, String message, String parameter,
                                           String expected, String actual) {
        return new EngineeringDiagnostic(code, dimension, severity, message, parameter, expected, actual);
    }
}
