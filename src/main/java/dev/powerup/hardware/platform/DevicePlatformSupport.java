package dev.powerup.hardware.platform;

import java.util.Objects;
import java.util.OptionalDouble;
import java.util.Set;

final class DevicePlatformSupport {
    private DevicePlatformSupport() {
    }

    static <E extends Enum<E>> Set<E> enumSet(Set<E> values) {
        Objects.requireNonNull(values, "values");
        if (values.isEmpty()) {
            return Set.of();
        }
        return java.util.Collections.unmodifiableSet(java.util.EnumSet.copyOf(values));
    }

    static void nonNegative(String field, double value) {
        if (!Double.isFinite(value) || value < 0 || value > 1_000_000_000) {
            throw new IllegalArgumentException(field + " must be finite, nonnegative, and bounded");
        }
    }

    static void positive(String field, double value) {
        if (!Double.isFinite(value) || value <= 0 || value > 1_000_000_000) {
            throw new IllegalArgumentException(field + " must be finite, positive, and bounded");
        }
    }

    static void optionalNonNegative(String field, OptionalDouble value) {
        Objects.requireNonNull(value, field);
        if (value.isPresent()) {
            nonNegative(field, value.getAsDouble());
        }
    }

    static void optionalPositive(String field, OptionalDouble value) {
        Objects.requireNonNull(value, field);
        if (value.isPresent()) {
            positive(field, value.getAsDouble());
        }
    }
}
