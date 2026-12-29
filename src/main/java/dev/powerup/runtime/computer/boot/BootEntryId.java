package dev.powerup.runtime.computer.boot;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Stable, bounded boot-entry identity. Unique within a computer's boot catalog.
 * The charset is deliberately narrow so identifiers are unambiguous in codecs,
 * guest JSON payloads, and diagnostics.
 */
public record BootEntryId(String value) {
    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    public BootEntryId {
        Objects.requireNonNull(value, "value");
        if (!FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid boot entry id: " + value);
        }
    }

    public static BootEntryId of(String value) {
        return new BootEntryId(value);
    }

    @Override
    public String toString() {
        return value;
    }
}
