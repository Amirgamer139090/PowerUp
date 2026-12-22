package dev.powerup.runtime.computer.os;

import java.util.Objects;

public record OsVersion(int major, int minor, int patch) implements Comparable<OsVersion> {
    public static final int MAX_COMPONENT = 65_535;

    public OsVersion {
        requireComponent(major, "major");
        requireComponent(minor, "minor");
        requireComponent(patch, "patch");
    }

    public static OsVersion parse(String value) {
        Objects.requireNonNull(value, "value");
        String[] parts = value.split("\\.", -1);
        if (parts.length != 3) {
            throw new IllegalArgumentException("OS version must use major.minor.patch");
        }
        return new OsVersion(parseComponent(parts[0]), parseComponent(parts[1]), parseComponent(parts[2]));
    }

    @Override
    public int compareTo(OsVersion other) {
        Objects.requireNonNull(other, "other");
        int result = Integer.compare(major, other.major);
        if (result != 0) {
            return result;
        }
        result = Integer.compare(minor, other.minor);
        return result != 0 ? result : Integer.compare(patch, other.patch);
    }

    @Override
    public String toString() {
        return major + "." + minor + "." + patch;
    }

    private static int parseComponent(String value) {
        if (value.isEmpty() || value.length() > 5 || value.length() > 1 && value.charAt(0) == '0') {
            throw new IllegalArgumentException("Invalid OS version component");
        }
        for (int index = 0; index < value.length(); index++) {
            if (!Character.isDigit(value.charAt(index))) {
                throw new IllegalArgumentException("Invalid OS version component");
            }
        }
        return Integer.parseInt(value);
    }

    private static void requireComponent(int value, String name) {
        if (value < 0 || value > MAX_COMPONENT) {
            throw new IllegalArgumentException("Invalid OS " + name + " version component");
        }
    }
}
