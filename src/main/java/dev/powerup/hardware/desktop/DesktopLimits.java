package dev.powerup.hardware.desktop;

public final class DesktopLimits {
    public static final int MAX_PLATFORMS = 32;
    public static final int MAX_PLATFORM_REVISIONS = 32;
    public static final int MAX_SLOTS = 32;
    public static final int MAX_COMPONENTS = 32;
    public static final int MAX_DATA_CONNECTIONS = 64;
    public static final int MAX_POWER_CONNECTIONS = 64;
    public static final int MAX_COMPUTERS = 64;
    public static final int MAX_DIAGNOSTICS = 256;
    public static final int MAX_PORTS = 64;
    public static final int MAX_POSITION = 999;
    public static final int MAX_ID_LENGTH = 128;
    public static final int MAX_RECORD_BYTES = 65_536;
    public static final int MAX_BASE64_CHARS = 87_500;
    public static final int MAX_STRING_BYTES = 1_024;

    private DesktopLimits() {
    }
}
