package dev.powerup.runtime.pkg;

import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public record PackageId(String value) implements Comparable<PackageId> {
    public static final int MAX_LENGTH = 128;
    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]*");
    private static final Pattern MODULE_SEGMENT = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Set<String> PROTECTED_MODULES = Set.of(
            "math", "string", "json", "itertools", "statistics", "random", "collections", "native_test", "powerup");

    public PackageId {
        Objects.requireNonNull(value, "value");
        if (value.isEmpty() || value.length() > MAX_LENGTH || value.startsWith(".") || value.endsWith(".")
                || value.contains("..")) {
            throw new IllegalArgumentException("Invalid package ID");
        }
        for (String segment : value.split("\\.", -1)) {
            if (!SEGMENT.matcher(segment).matches()) {
                throw new IllegalArgumentException("Invalid package ID segment");
            }
        }
    }

    public static PackageId of(String value) {
        return new PackageId(value);
    }

    public static PackageId module(String value) {
        Objects.requireNonNull(value, "value");
        if (value.isEmpty() || value.length() > MAX_LENGTH || value.startsWith(".") || value.endsWith(".")
                || value.contains("..")) {
            throw new IllegalArgumentException("Invalid module name");
        }
        for (String segment : value.split("\\.", -1)) {
            if (!MODULE_SEGMENT.matcher(segment).matches()) {
                throw new IllegalArgumentException("Invalid module name segment");
            }
        }
        return new PackageId(value);
    }

    public static boolean isProtectedModule(String value) {
        if (value == null) {
            return false;
        }
        if (PROTECTED_MODULES.contains(value) || value.startsWith("powerup.")) {
            return true;
        }
        int separator = value.indexOf('.');
        return separator > 0 && PROTECTED_MODULES.contains(value.substring(0, separator));
    }

    public String path() {
        return value.replace('.', '/');
    }

    @Override
    public int compareTo(PackageId other) {
        return value.compareTo(other.value);
    }
}
