package dev.powerup.hardware.manufacturing;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

final class ManufacturingSupport {
    static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");
    static final Pattern RESOURCE_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    private ManufacturingSupport() {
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

    static String identifier(String field, String value) {
        value = text(field, value, ManufacturingLimits.MAX_ID_LENGTH);
        if (!IDENTIFIER.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " has invalid identifier syntax");
        }
        return value;
    }

    static String resourceId(String value) {
        Objects.requireNonNull(value, "resourceId");
        if (value.length() > ManufacturingLimits.MAX_ID_LENGTH || !RESOURCE_ID.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid manufacturing resource identifier");
        }
        return value;
    }

    static void quantity(String field, long value, boolean positive) {
        if (positive ? value <= 0 : value < 0 || value > ManufacturingLimits.MAX_QUANTITY) {
            throw new IllegalArgumentException(field + " is outside the supported quantity range");
        }
        if (positive && value > ManufacturingLimits.MAX_QUANTITY) {
            throw new IllegalArgumentException(field + " exceeds the supported quantity range");
        }
    }

    static <T> List<T> sortedList(Collection<T> values, Comparator<? super T> comparator) {
        Objects.requireNonNull(values, "values");
        List<T> result = new ArrayList<>(values);
        result.sort(comparator);
        return List.copyOf(result);
    }

    static <T> Set<T> orderedSet(Collection<T> values, Comparator<? super T> comparator) {
        return Collections.unmodifiableSet(new java.util.LinkedHashSet<>(sortedList(values, comparator)));
    }
}
