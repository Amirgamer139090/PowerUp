package dev.powerup.runtime.pkg;

import java.util.Objects;

public record RuntimeCompatibility(int apiMajor, int apiMinor, SemanticVersion minimum, SemanticVersion maximum) {
    public RuntimeCompatibility {
        if (apiMajor < 0 || apiMinor < 0 || minimum == null || maximum == null || minimum.compareTo(maximum) > 0) {
            throw new IllegalArgumentException("Invalid runtime compatibility range");
        }
    }

    public RuntimeCompatibility(int apiMajor, int apiMinor, SemanticVersion version) {
        this(apiMajor, apiMinor, version, version);
    }

    public static RuntimeCompatibility current() {
        SemanticVersion version = SemanticVersion.parse("0.1.0");
        return new RuntimeCompatibility(1, 0, version);
    }

    public boolean isCompatibleWith(RuntimeCompatibility runtime) {
        Objects.requireNonNull(runtime, "runtime");
        return apiMajor == runtime.apiMajor && apiMinor <= runtime.apiMinor
                && runtime.minimum.compareTo(minimum) >= 0 && runtime.maximum.compareTo(maximum) <= 0;
    }
}
