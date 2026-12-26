package dev.powerup.runtime.energy;

import java.util.Objects;

public record EnergyDiagnostics(long stored, long capacity, long generationRate, long transferRate,
                                long consumptionRate, String networkState, boolean overloaded) {
    public EnergyDiagnostics {
        if (stored < 0 || capacity < 0 || stored > capacity || generationRate < 0 || transferRate < 0
                || consumptionRate < 0) {
            throw new IllegalArgumentException("Invalid energy diagnostics");
        }
        Objects.requireNonNull(networkState, "networkState");
        if (networkState.isBlank() || networkState.length() > 32) {
            throw new IllegalArgumentException("Invalid energy network state");
        }
    }

    public String format(String name) {
        return name + " | energy=" + stored + "/" + capacity + " | generation=" + generationRate
                + " FE/t | transfer=" + transferRate + " FE/t | consumption=" + consumptionRate
                + " FE/t | network=" + networkState + (overloaded ? " | OVERLOADED" : "");
    }
}
