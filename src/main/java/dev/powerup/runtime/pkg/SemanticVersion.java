package dev.powerup.runtime.pkg;

import java.math.BigInteger;
import java.util.Objects;

public record SemanticVersion(long major, long minor, long patch, String prerelease, String build)
        implements Comparable<SemanticVersion> {
    public SemanticVersion {
        if (major < 0 || minor < 0 || patch < 0) {
            throw new IllegalArgumentException("Semantic version numbers must be non-negative");
        }
        prerelease = validateIdentifiers(prerelease, false);
        build = validateIdentifiers(build, true);
    }

    public SemanticVersion(long major, long minor, long patch) {
        this(major, minor, patch, "", "");
    }

    public static SemanticVersion of(long major, long minor, long patch) {
        return new SemanticVersion(major, minor, patch);
    }

    public static SemanticVersion parse(String input) {
        Objects.requireNonNull(input, "input");
        if (input.isEmpty() || input.length() > 256 || !input.equals(input.trim())) {
            throw new IllegalArgumentException("Invalid semantic version");
        }
        String withoutBuild = input;
        String build = "";
        int plus = input.indexOf('+');
        if (plus >= 0) {
            if (plus != input.lastIndexOf('+')) {
                throw new IllegalArgumentException("Invalid semantic version build metadata");
            }
            withoutBuild = input.substring(0, plus);
            build = input.substring(plus + 1);
            validateIdentifiers(build, true);
        }
        String prerelease = "";
        int dash = withoutBuild.indexOf('-');
        String core = withoutBuild;
        if (dash >= 0) {
            core = withoutBuild.substring(0, dash);
            prerelease = withoutBuild.substring(dash + 1);
            validateIdentifiers(prerelease, false);
        }
        String[] numbers = core.split("\\.", -1);
        if (numbers.length != 3) {
            throw new IllegalArgumentException("Semantic version requires major, minor, and patch");
        }
        return new SemanticVersion(parseNumber(numbers[0]), parseNumber(numbers[1]), parseNumber(numbers[2]),
                prerelease, build);
    }

    private static long parseNumber(String value) {
        if (value.isEmpty() || value.length() > 19 || value.charAt(0) == '0' && value.length() > 1) {
            throw new IllegalArgumentException("Invalid semantic version number");
        }
        for (int index = 0; index < value.length(); index++) {
            if (!Character.isDigit(value.charAt(index))) {
                throw new IllegalArgumentException("Invalid semantic version number");
            }
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException error) {
            throw new IllegalArgumentException("Semantic version number is too large", error);
        }
    }

    private static String validateIdentifiers(String value, boolean build) {
        Objects.requireNonNull(value, "value");
        if (value.isEmpty()) {
            return "";
        }
        if (value.length() > 255) {
            throw new IllegalArgumentException("Semantic version identifier is too long");
        }
        for (String identifier : value.split("\\.", -1)) {
            if (identifier.isEmpty()) {
                throw new IllegalArgumentException("Empty semantic version identifier");
            }
            for (int index = 0; index < identifier.length(); index++) {
                char character = identifier.charAt(index);
                if (!Character.isLetterOrDigit(character) && character != '-') {
                    throw new IllegalArgumentException("Invalid semantic version identifier");
                }
            }
            if (!build && isNumeric(identifier) && identifier.length() > 1 && identifier.charAt(0) == '0') {
                throw new IllegalArgumentException("Numeric prerelease identifiers cannot have leading zeroes");
            }
        }
        return value;
    }

    private static boolean isNumeric(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (!Character.isDigit(value.charAt(index))) {
                return false;
            }
        }
        return !value.isEmpty();
    }

    @Override
    public int compareTo(SemanticVersion other) {
        int result = Long.compare(major, other.major);
        if (result != 0) {
            return result;
        }
        result = Long.compare(minor, other.minor);
        if (result != 0) {
            return result;
        }
        result = Long.compare(patch, other.patch);
        if (result != 0) {
            return result;
        }
        if (prerelease.isEmpty() || other.prerelease.isEmpty()) {
            if (prerelease.isEmpty() && other.prerelease.isEmpty()) {
                return 0;
            }
            return prerelease.isEmpty() ? 1 : -1;
        }
        String[] left = prerelease.split("\\.");
        String[] right = other.prerelease.split("\\.");
        for (int index = 0; index < Math.min(left.length, right.length); index++) {
            String a = left[index];
            String b = right[index];
            boolean aNumeric = isNumeric(a);
            boolean bNumeric = isNumeric(b);
            if (aNumeric && bNumeric) {
                result = new BigInteger(a).compareTo(new BigInteger(b));
            } else if (aNumeric != bNumeric) {
                result = aNumeric ? -1 : 1;
            } else {
                result = a.compareTo(b);
            }
            if (result != 0) {
                return result;
            }
        }
        return Integer.compare(left.length, right.length);
    }

    @Override
    public String toString() {
        StringBuilder result = new StringBuilder().append(major).append('.').append(minor).append('.').append(patch);
        if (!prerelease.isEmpty()) {
            result.append('-').append(prerelease);
        }
        if (!build.isEmpty()) {
            result.append('+').append(build);
        }
        return result.toString();
    }
}
