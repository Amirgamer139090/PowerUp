package dev.powerup.hardware.engineering;

import java.math.BigDecimal;
import java.util.Objects;

public record EngineeringQuantity(BigDecimal value, EngineeringUnit unit) {
    public EngineeringQuantity {
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(unit, "unit");
        if (value.signum() < 0 || value.precision() > 40
                || value.abs().compareTo(java.math.BigDecimal.valueOf(EngineeringLimits.MAX_QUANTITY)) > 0
                || value.stripTrailingZeros().scale() > EngineeringLimits.MAX_DECIMAL_DIGITS) {
            throw new IllegalArgumentException("Engineering quantity is outside the supported decimal range");
        }
    }

    public static EngineeringQuantity of(long value, EngineeringUnit unit) {
        return new EngineeringQuantity(BigDecimal.valueOf(value), unit);
    }

    public static EngineeringQuantity of(String value, EngineeringUnit unit) {
        return new EngineeringQuantity(new BigDecimal(value), unit);
    }

    public static EngineeringQuantity of(double value, EngineeringUnit unit) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Engineering quantity must be finite");
        }
        return new EngineeringQuantity(BigDecimal.valueOf(value), unit);
    }

    public long longValueExact() {
        try {
            return value.longValueExact();
        } catch (ArithmeticException error) {
            throw new IllegalArgumentException("Engineering quantity is not an exact integer", error);
        }
    }
}
