package dev.powerup.runtime.device;

public record ApiVersion(int major, int minor) {
    public static final ApiVersion V1_0 = new ApiVersion(1, 0);

    public ApiVersion {
        if (major < 0 || major > 65_535 || minor < 0 || minor > 65_535) {
            throw new IllegalArgumentException("API version components must be unsigned 16-bit values");
        }
    }

    public boolean matches(ApiVersion other) {
        return other != null && major == other.major && minor == other.minor;
    }
}
