package dev.powerup.runtime.computer.boot;

import java.util.Objects;
import java.util.Set;

/**
 * Host-built, read-only hardware view used for boot-entry compatibility
 * validation. Unknown values are explicit ({@code UNKNOWN}, 0, empty) and never
 * fabricated. The fingerprint binds a boot attempt to the exact hardware profile
 * it was validated against.
 */
public record BootHardwareView(String platformFamily, String architecture, long ramBytes,
                               long storageBytes, Set<String> capabilities, int firmwareVersion,
                               String fingerprint) {
    public static final String UNKNOWN = "UNKNOWN";

    public BootHardwareView {
        Objects.requireNonNull(platformFamily, "platformFamily");
        Objects.requireNonNull(architecture, "architecture");
        Objects.requireNonNull(capabilities, "capabilities");
        Objects.requireNonNull(fingerprint, "fingerprint");
        if (ramBytes < 0 || storageBytes < 0 || firmwareVersion < 0) {
            throw new IllegalArgumentException("Hardware values must be non-negative");
        }
        capabilities = Set.copyOf(capabilities);
    }

    public boolean platformKnown() {
        return !UNKNOWN.equals(platformFamily);
    }

    public boolean architectureKnown() {
        return !UNKNOWN.equals(architecture);
    }
}
