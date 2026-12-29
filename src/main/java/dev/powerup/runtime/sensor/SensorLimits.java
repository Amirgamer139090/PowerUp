package dev.powerup.runtime.sensor;

public final class SensorLimits {
    public static final int BASIC_MAX_BLOCK_OFFSET = 2;
    public static final int ADVANCED_MAX_BLOCK_OFFSET = 4;
    public static final int BASIC_MAX_SCAN_RADIUS = 2;
    public static final int ADVANCED_MAX_SCAN_RADIUS = 4;
    public static final int BASIC_MAX_SCAN_RESULTS = 32;
    public static final int ADVANCED_MAX_SCAN_RESULTS = 64;
    public static final int BASIC_MAX_ENTITY_RADIUS = 4;
    public static final int ADVANCED_MAX_ENTITY_RADIUS = 8;
    public static final int BASIC_MAX_ENTITY_RESULTS = 8;
    public static final int ADVANCED_MAX_ENTITY_RESULTS = 16;
    public static final int MAX_DISTANCE_OFFSET = 64;
    public static final int LOW_ENERGY_PERCENT = 20;

    private SensorLimits() {
    }
}
