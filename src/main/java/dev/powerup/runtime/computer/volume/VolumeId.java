package dev.powerup.runtime.computer.volume;

import java.util.Objects;
import java.util.regex.Pattern;

/** Stable logical volume identity. Allocated by the host volume manager, never by guests. */
public record VolumeId(String value) {
    public static final int MAX_LENGTH = 64;
    private static final Pattern PATTERN = Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");

    public VolumeId {
        Objects.requireNonNull(value, "value");
        if (!PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid volume id: " + value);
        }
    }

    public static VolumeId of(String value) {
        return new VolumeId(value);
    }

    @Override
    public String toString() {
        return value;
    }
}
