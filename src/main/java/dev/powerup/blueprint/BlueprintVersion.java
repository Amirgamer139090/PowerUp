package dev.powerup.blueprint;

public record BlueprintVersion(int major, int minor) {
    public static final BlueprintVersion V1_0 = new BlueprintVersion(1, 0);

    public boolean isValid() {
        return major > 0 && major <= 65_535 && minor >= 0 && minor <= 65_535;
    }

    public boolean matches(BlueprintVersion other) {
        return other != null && major == other.major && minor == other.minor;
    }
}
