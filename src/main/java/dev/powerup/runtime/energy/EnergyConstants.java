package dev.powerup.runtime.energy;

/**
 * Central energy model constants for the Power Up! gameplay system.
 * All values are in abstract energy units (1 unit = 1 RF-equivalent).
 */
public final class EnergyConstants {
    private EnergyConstants() {
    }

    // Coal generator
    public static final long GENERATOR_CAPACITY = 1_000;
    public static final long GENERATOR_MAX_OUTPUT = 8;
    public static final long GENERATOR_MAX_INPUT = 0;
    public static final int GENERATOR_PRODUCTION_RATE = 8; // energy per tick while burning

    // Energy cable
    public static final long CABLE_BUFFER_CAPACITY = 100;
    public static final long CABLE_MAX_TRANSFER = 10;

    // Battery
    public static final long BATTERY_CAPACITY = 1_000;
    public static final long BATTERY_MAX_INPUT = 100;
    public static final long BATTERY_MAX_OUTPUT = 100;

    // Computer (defaults from ComputerHardwareProfile)
    public static final long COMPUTER_DEFAULT_CAPACITY = 10_000;
    public static final long COMPUTER_DEFAULT_MAX_TRANSFER = 1_000;

    public static final long SOLAR_PANEL_CAPACITY = 500;
    public static final int SOLAR_PANEL_MAX_OUTPUT = 4;
    public static final long WIND_TURBINE_CAPACITY = 750;
    public static final int WIND_TURBINE_MAX_OUTPUT = 8;
    public static final long HYDROELECTRIC_GENERATOR_CAPACITY = 1_000;
    public static final int HYDROELECTRIC_GENERATOR_MAX_OUTPUT = 12;
    public static final long TRANSFORMER_BUFFER_CAPACITY = 200;
    public static final int TRANSFORMER_MAX_TRANSFER = 20;
    public static final int MAX_ENERGY_NETWORK_NODES = 64;
    public static final int MAX_ENERGY_NETWORK_LINKS = 256;
    public static final int MAX_ENERGY_NETWORK_TRANSFERS_PER_TICK = 256;

    // Network limits
    public static final int MAX_CABLE_NETWORK_SIZE = 64;
    public static final int ENERGY_TICK_INTERVAL = 1; // transfer every tick
}
