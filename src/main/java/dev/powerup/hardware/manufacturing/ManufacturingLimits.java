package dev.powerup.hardware.manufacturing;

public final class ManufacturingLimits {
    public static final int MAX_DEFINITIONS = 128;
    public static final int MAX_REVISIONS_PER_DEFINITION = 32;
    public static final int MAX_STATIONS = 64;
    public static final int MAX_JOBS = 1_024;
    public static final int MAX_MATERIALS = 16;
    public static final int MAX_DIAGNOSTICS = 16;
    public static final int MAX_RESOURCE_ENTRIES = 64;
    public static final int MAX_DURATION_TICKS = 1_000_000;
    public static final int MAX_TECHNOLOGY_LEVEL = 1_000_000;
    public static final int MAX_RECORD_BYTES = 8_192;
    public static final int MAX_BASE64_CHARS = 11_000;
    public static final int MAX_STRING_BYTES = 256;
    public static final int MAX_ID_LENGTH = 128;
    public static final long MAX_QUANTITY = 1_000_000_000_000L;
    public static final long MAX_TICK_ADVANCE = 1_000_000;
    public static final long MAX_TICK_VALUE = Integer.MAX_VALUE;

    private ManufacturingLimits() {
    }
}
