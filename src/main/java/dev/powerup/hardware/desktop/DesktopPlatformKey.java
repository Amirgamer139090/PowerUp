package dev.powerup.hardware.desktop;

import java.util.Objects;
import java.util.regex.Pattern;

public record DesktopPlatformKey(String platformId, int revision) {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");

    public DesktopPlatformKey {
        Objects.requireNonNull(platformId, "platformId");
        if (!ID.matcher(platformId).matches() || revision < 1 || revision > 1_000_000) {
            throw new IllegalArgumentException("Invalid desktop platform identifier or revision");
        }
    }

    public static DesktopPlatformKey of(String platformId, int revision) {
        return new DesktopPlatformKey(platformId, revision);
    }
}
