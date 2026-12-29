package dev.powerup.runtime.energy;

import java.util.Objects;

public enum RenewableGeneratorType {
    SOLAR_PANEL("solar_panel", EnergyConstants.SOLAR_PANEL_CAPACITY, EnergyConstants.SOLAR_PANEL_MAX_OUTPUT),
    WIND_TURBINE("wind_turbine", EnergyConstants.WIND_TURBINE_CAPACITY, EnergyConstants.WIND_TURBINE_MAX_OUTPUT),
    HYDROELECTRIC("hydroelectric_generator", EnergyConstants.HYDROELECTRIC_GENERATOR_CAPACITY,
            EnergyConstants.HYDROELECTRIC_GENERATOR_MAX_OUTPUT);

    private final String id;
    private final long capacity;
    private final int maxOutput;

    RenewableGeneratorType(String id, long capacity, int maxOutput) {
        this.id = id;
        this.capacity = capacity;
        this.maxOutput = maxOutput;
    }

    public String id() {
        return id;
    }

    public long capacity() {
        return capacity;
    }

    public int maxOutput() {
        return maxOutput;
    }

    public long output(RenewableEnvironment environment, long generationTick) {
        Objects.requireNonNull(environment, "environment");
        if (generationTick < 0) {
            throw new IllegalArgumentException("Generation tick must be non-negative");
        }
        return switch (this) {
            case SOLAR_PANEL -> solarOutput(environment);
            case WIND_TURBINE -> windOutput(environment, generationTick);
            case HYDROELECTRIC -> hydroOutput(environment);
        };
    }

    private long solarOutput(RenewableEnvironment environment) {
        if (environment.daylight() == 0 || environment.rainfall() == 100) {
            return 0;
        }
        long skyFactor = environment.skyVisible() ? 100 : 25;
        long weatherFactor = 100 - environment.rainfall();
        return Math.min(maxOutput,
                maxOutput * (long) environment.daylight() * skyFactor * weatherFactor / 1_000_000L);
    }

    private long windOutput(RenewableEnvironment environment, long generationTick) {
        if (environment.wind() == 0) {
            return 0;
        }
        long phase = generationTick % 1_000_000L;
        long gust = 75 + Math.floorMod(phase * 37 + environment.exposure() * 17, 51);
        long exposureFactor = environment.exposure() + 1L;
        long output = maxOutput * (long) environment.wind() * exposureFactor * gust / 40_000L;
        return Math.min(maxOutput, output);
    }

    private long hydroOutput(RenewableEnvironment environment) {
        if (!environment.waterConnected() || environment.waterFlow() <= 0) {
            return 0;
        }
        return Math.max(1, Math.min(maxOutput, maxOutput * (long) environment.waterFlow() / 100L));
    }
}
