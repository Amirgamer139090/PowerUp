package dev.powerup.runtime.energy;

public record RenewableGeneratorState(long stored, long generationTick, long lastGeneration) {
    public RenewableGeneratorState {
        if (stored < 0 || generationTick < 0 || lastGeneration < 0 || lastGeneration > 1_000_000) {
            throw new IllegalArgumentException("Invalid renewable generator state");
        }
    }
}
