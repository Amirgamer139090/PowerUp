package dev.powerup.hardware.desktop;

import java.util.Objects;
import java.util.Set;

final class DesktopSupport {
    private DesktopSupport() {
    }

    static <E extends Enum<E>> Set<E> enumSet(Set<E> values) {
        Objects.requireNonNull(values, "values");
        if (values.isEmpty()) {
            return Set.of();
        }
        return java.util.Collections.unmodifiableSet(java.util.EnumSet.copyOf(values));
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
}
