package dev.powerup.hardware.platform;

import java.util.Objects;
import java.util.regex.Pattern;

public record DevicePinKey(String id) {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");

    public DevicePinKey {
        Objects.requireNonNull(id, "id");
        if (!ID.matcher(id).matches()) {
            throw new IllegalArgumentException("Invalid device pin identifier");
        }
    }
}
