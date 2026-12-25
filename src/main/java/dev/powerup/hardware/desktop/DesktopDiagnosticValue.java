package dev.powerup.hardware.desktop;

import java.util.Objects;

public record DesktopDiagnosticValue(String name, String value, String unit) {
    public DesktopDiagnosticValue {
        name = DesktopSupport.text("name", name, 64);
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(unit, "unit");
        if (value.length() > 256 || unit.length() > 32) {
            throw new IllegalArgumentException("Desktop diagnostic value exceeds its bound");
        }
        requireNoControls(value);
        requireNoControls(unit);
    }

    public static DesktopDiagnosticValue text(String name, String value) {
        return new DesktopDiagnosticValue(name, value, "");
    }

    public static DesktopDiagnosticValue number(String name, double value, String unit) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Desktop diagnostic number must be finite");
        }
        return new DesktopDiagnosticValue(name, java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString(), unit);
    }

    private static void requireNoControls(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                throw new IllegalArgumentException("Desktop diagnostic value contains a control character");
            }
        }
    }
}
