package dev.powerup.hardware.engineering;

import dev.powerup.hardware.HardwareCategory;
import dev.powerup.hardware.HardwarePerformanceKind;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

final class EngineeringSupport {
    private EngineeringSupport() {
    }

    static String text(String field, String value, int maximumLength, boolean allowEmpty) {
        Objects.requireNonNull(value, field);
        if (!allowEmpty && value.isBlank() || value.length() > maximumLength
                || !allowEmpty && value.strip().length() != value.length()) {
            throw new IllegalArgumentException(field + " is outside its text bounds");
        }
        for (int index = 0; index < value.length();) {
            int codePoint = value.codePointAt(index);
            if (Character.isISOControl(codePoint) || codePoint >= 0xD800 && codePoint <= 0xDFFF) {
                throw new IllegalArgumentException(field + " contains a control or malformed Unicode character");
            }
            index += Character.charCount(codePoint);
        }
        return value;
    }

    static void utf8Bound(String field, String value, int maximumBytes) {
        if (value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > maximumBytes) {
            throw new IllegalArgumentException(field + " exceeds its UTF-8 byte limit");
        }
    }

    static <T> List<T> sortedList(Collection<T> values, Comparator<? super T> comparator) {
        Objects.requireNonNull(values, "values");
        List<T> result = new ArrayList<>(values);
        result.sort(comparator);
        return List.copyOf(result);
    }

    static <T> Set<T> orderedSet(Collection<T> values, Comparator<? super T> comparator) {
        return Collections.unmodifiableSet(new LinkedHashSet<>(sortedList(values, comparator)));
    }

    static <E extends Enum<E>> Set<E> enumSet(Collection<E> values) {
        Objects.requireNonNull(values, "values");
        if (values.isEmpty()) {
            return Set.of();
        }
        return Collections.unmodifiableSet(java.util.EnumSet.copyOf(values));
    }

    static HardwarePerformanceKind expectedPerformance(HardwareCategory category) {
        return switch (category) {
            case PROCESSING -> HardwarePerformanceKind.PROCESSING;
            case MEMORY -> HardwarePerformanceKind.MEMORY;
            case STORAGE -> HardwarePerformanceKind.STORAGE;
            case POWER -> HardwarePerformanceKind.POWER;
            case COOLING -> HardwarePerformanceKind.COOLING;
            case CONNECTIVITY_EXPANSION -> HardwarePerformanceKind.CONNECTIVITY;
            case PLATFORM -> HardwarePerformanceKind.PLATFORM;
            case PERIPHERAL -> HardwarePerformanceKind.PERIPHERAL;
        };
    }

    static BigDecimal decimal(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Non-finite hardware value");
        }
        return BigDecimal.valueOf(value);
    }

    static int compare(BigDecimal left, BigDecimal right) {
        return left.compareTo(right);
    }
}
