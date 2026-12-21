package dev.powerup.blueprint;

import java.util.regex.Pattern;

public record BlueprintTypeIdentifier(String value) {
    private static final Pattern SIMPLE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");
    private static final Pattern NAMESPACED = Pattern.compile(
            "[A-Za-z0-9][A-Za-z0-9._-]*:[A-Za-z0-9][A-Za-z0-9._-]*(?:/[A-Za-z0-9][A-Za-z0-9._-]*)*");

    public static BlueprintTypeIdentifier of(String value) {
        return new BlueprintTypeIdentifier(value);
    }

    public boolean isValid() {
        return isValid(value, 256);
    }

    public static boolean isValid(String value, int maximumBytes) {
        if (value == null || value.isEmpty() || maximumBytes < 0 || value.length() > maximumBytes) {
            return false;
        }
        return SIMPLE.matcher(value).matches() || NAMESPACED.matcher(value).matches();
    }

    public boolean isNamespaced() {
        return value != null && value.indexOf(':') > 0;
    }

    @Override
    public String toString() {
        return String.valueOf(value);
    }
}
