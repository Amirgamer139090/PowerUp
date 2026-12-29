package dev.powerup.hardware.firmware;

import java.util.Objects;
import java.util.regex.Pattern;

public record FirmwareImageId(String value) implements Comparable<FirmwareImageId> {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    public FirmwareImageId {
        Objects.requireNonNull(value, "value");
        if (!ID.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid firmware image identifier");
        }
    }

    public static FirmwareImageId of(String value) {
        return new FirmwareImageId(value);
    }

    @Override
    public int compareTo(FirmwareImageId other) {
        return value.compareTo(other.value);
    }

    @Override
    public String toString() {
        return value;
    }
}
