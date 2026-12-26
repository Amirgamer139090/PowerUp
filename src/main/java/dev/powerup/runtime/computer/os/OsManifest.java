package dev.powerup.runtime.computer.os;

import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.Capability;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public record OsManifest(String osId, String displayName, OsVersion version, ApiVersion minimumPowerUpVersion,
                         String entryPoint, Set<Capability> requiredCapabilities, int packageFormatVersion) {
    public static final int FORMAT_VERSION = 1;
    private static final Pattern OS_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
    private static final Pattern ENTRY_POINT = Pattern.compile("<module>|[A-Za-z_][A-Za-z0-9_]{0,63}");

    public OsManifest {
        Objects.requireNonNull(osId, "osId");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(minimumPowerUpVersion, "minimumPowerUpVersion");
        Objects.requireNonNull(entryPoint, "entryPoint");
        Objects.requireNonNull(requiredCapabilities, "requiredCapabilities");
        if (!OS_ID.matcher(osId).matches() || displayName.isBlank() || displayName.length() > 64
                || !validUnicode(displayName) || !ENTRY_POINT.matcher(entryPoint).matches()
                || packageFormatVersion != FORMAT_VERSION) {
            throw new IllegalArgumentException("Invalid OS manifest");
        }
        EnumSet<Capability> capabilities = requiredCapabilities.isEmpty() ? EnumSet.noneOf(Capability.class)
                : EnumSet.copyOf(requiredCapabilities);
        requiredCapabilities = Collections.unmodifiableSet(capabilities);
    }

    public boolean compatibleWith(ApiVersion current) {
        if (current == null) {
            return false;
        }
        return current.major() > minimumPowerUpVersion.major()
                || current.major() == minimumPowerUpVersion.major()
                && current.minor() >= minimumPowerUpVersion.minor();
    }

    private static boolean validUnicode(String value) {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (Character.isISOControl(character)) {
                return false;
            }
            if (Character.isHighSurrogate(character)) {
                if (index + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(index + 1))) {
                    return false;
                }
                index++;
            } else if (Character.isLowSurrogate(character)) {
                return false;
            }
        }
        return true;
    }
}
