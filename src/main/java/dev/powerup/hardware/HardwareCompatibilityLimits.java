package dev.powerup.hardware;

public record HardwareCompatibilityLimits(int maxComponents, int maxConnections, int maxRules,
                                           int maxDiagnostics, int maxNegotiations) {
    public static final int DEFAULT_MAX_COMPONENTS = 64;
    public static final int DEFAULT_MAX_CONNECTIONS = 128;
    public static final int DEFAULT_MAX_RULES = 64;
    public static final int DEFAULT_MAX_DIAGNOSTICS = 256;
    public static final int DEFAULT_MAX_NEGOTIATIONS = 128;

    public HardwareCompatibilityLimits {
        requireBound("maxComponents", maxComponents, 1_000);
        requireBound("maxConnections", maxConnections, 4_000);
        requireBound("maxRules", maxRules, 256);
        requireBound("maxDiagnostics", maxDiagnostics, 4_096);
        requireBound("maxNegotiations", maxNegotiations, 4_096);
    }

    public static HardwareCompatibilityLimits defaults() {
        return new HardwareCompatibilityLimits(DEFAULT_MAX_COMPONENTS, DEFAULT_MAX_CONNECTIONS, DEFAULT_MAX_RULES,
                DEFAULT_MAX_DIAGNOSTICS, DEFAULT_MAX_NEGOTIATIONS);
    }

    private static void requireBound(String name, int value, int maximum) {
        if (value < 1 || value > maximum) {
            throw new IllegalArgumentException(name + " must be between 1 and " + maximum);
        }
    }
}
