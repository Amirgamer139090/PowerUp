package dev.powerup.hardware;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.Set;

final class HardwareSpecSupport {
    private HardwareSpecSupport() {
    }

    static String text(String field, String value, int maximumLength) {
        Objects.requireNonNull(value, field);
        if (value.isBlank() || value.length() > maximumLength || value.strip().length() != value.length()) {
            throw new IllegalArgumentException(field + " must be non-blank and within its length limit");
        }
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                throw new IllegalArgumentException(field + " contains a control character");
            }
        }
        return value;
    }

    static void finite(String field, double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(field + " must be finite");
        }
    }

    static void nonNegative(String field, double value) {
        finite(field, value);
        if (value < 0) {
            throw new IllegalArgumentException(field + " must be non-negative");
        }
    }

    static void positive(String field, double value) {
        finite(field, value);
        if (value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
    }

    static void optionalFinite(String field, OptionalDouble value) {
        Objects.requireNonNull(value, field);
        if (value.isPresent()) {
            finite(field, value.getAsDouble());
        }
    }

    static void optionalPositive(String field, OptionalDouble value) {
        Objects.requireNonNull(value, field);
        if (value.isPresent()) {
            positive(field, value.getAsDouble());
        }
    }

    static void optionalNonNegative(String field, OptionalDouble value) {
        Objects.requireNonNull(value, field);
        if (value.isPresent()) {
            nonNegative(field, value.getAsDouble());
        }
    }

    static <E extends Enum<E>> Set<E> enumSet(Set<E> values) {
        Objects.requireNonNull(values, "values");
        if (values.isEmpty()) {
            return Set.of();
        }
        return Collections.unmodifiableSet(EnumSet.copyOf(values));
    }

    static <T> Set<T> orderedSet(Collection<T> values, Comparator<? super T> comparator) {
        Objects.requireNonNull(values, "values");
        List<T> sorted = new ArrayList<>(values);
        sorted.sort(comparator);
        return Collections.unmodifiableSet(new LinkedHashSet<>(sorted));
    }

    static <T> List<T> sortedList(Collection<T> values, Comparator<? super T> comparator) {
        Objects.requireNonNull(values, "values");
        List<T> result = new ArrayList<>(values);
        result.sort(comparator);
        return List.copyOf(result);
    }
}
