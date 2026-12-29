package dev.powerup.hardware.peripheral;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

final class PeripheralSupport {
    private PeripheralSupport() {
    }

    static String text(String field, String value, int maximumLength) {
        Objects.requireNonNull(value, field);
        if (value.isBlank() || value.length() > maximumLength || value.strip().length() != value.length()) {
            throw new IllegalArgumentException(field + " is outside its text bounds");
        }
        for (int index = 0; index < value.length();) {
            int codePoint = value.codePointAt(index);
            if (Character.isISOControl(codePoint) || codePoint >= 0xD800 && codePoint <= 0xDFFF) {
                throw new IllegalArgumentException(field + " contains invalid Unicode");
            }
            index += Character.charCount(codePoint);
        }
        return value;
    }

    static <E extends Enum<E>> Set<E> enumSet(Collection<E> values) {
        Objects.requireNonNull(values, "values");
        if (values.isEmpty()) {
            return Set.of();
        }
        return Collections.unmodifiableSet(EnumSet.copyOf(values));
    }

    static <T> List<T> list(Collection<T> values, int maximumSize) {
        Objects.requireNonNull(values, "values");
        if (values.size() > maximumSize) {
            throw new IllegalArgumentException("Peripheral collection exceeds its bound");
        }
        return List.copyOf(new ArrayList<>(values));
    }

    static <T> Set<T> set(Collection<T> values, int maximumSize) {
        Objects.requireNonNull(values, "values");
        if (values.size() > maximumSize || new java.util.HashSet<>(values).size() != values.size()) {
            throw new IllegalArgumentException("Peripheral set is duplicate or exceeds its bound");
        }
        return Collections.unmodifiableSet(new java.util.LinkedHashSet<>(values));
    }

    static void positive(double value, String field) {
        if (!Double.isFinite(value) || value <= 0 || value > 1_000_000_000) {
            throw new IllegalArgumentException(field + " must be finite and positive");
        }
    }

    static void nonNegative(double value, String field) {
        if (!Double.isFinite(value) || value < 0 || value > 1_000_000_000) {
            throw new IllegalArgumentException(field + " must be finite and nonnegative");
        }
    }
}
