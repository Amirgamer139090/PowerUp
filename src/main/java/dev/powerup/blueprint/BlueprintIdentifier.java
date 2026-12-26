package dev.powerup.blueprint;

import java.util.regex.Pattern;

public record BlueprintIdentifier(String value) {
    private static final Pattern SYNTAX = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

    public static BlueprintIdentifier of(String value) {
        return new BlueprintIdentifier(value);
    }

    public boolean isValid() {
        return isValid(value, 64);
    }

    public static boolean isValid(String value, int maximumBytes) {
        if (value == null || value.isEmpty() || maximumBytes < 0 || value.length() > maximumBytes) {
            return false;
        }
        return SYNTAX.matcher(value).matches();
    }

    @Override
    public String toString() {
        return String.valueOf(value);
    }
}
