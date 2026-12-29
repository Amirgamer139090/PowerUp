package dev.powerup.runtime.machine;

public final class MachineLimits {
    public static final int MAX_ITEM_ID_LENGTH = 64;
    public static final int MAX_INVENTORY_SLOTS = 16;
    public static final int MAX_ITEM_COUNT = 1_000_000;
    public static final int MAX_RECIPES = 64;
    public static final int MAX_RECIPE_ITEMS = 8;
    public static final int MAX_RECIPE_ID_LENGTH = 64;
    public static final long MAX_PROCESSING_TICKS = 100_000;
    public static final long MAX_ENERGY_PER_TICK = 10_000;
    public static final long MAX_TOTAL_ENERGY = 1_000_000;
    public static final int MAX_SPEED = 4;
    public static final int MAX_SORTER_ITEMS_PER_TICK = 8;
    public static final int MAX_CONFIG_ENTRIES = 64;
    public static final int MAX_CONFIG_VALUE_LENGTH = 128;
    public static final int MAX_STATE_BYTES = 16_384;
    public static final long SORTER_ENERGY_PER_ITEM = 1;

    private MachineLimits() {
    }
}
