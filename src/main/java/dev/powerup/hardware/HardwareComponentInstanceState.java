package dev.powerup.hardware;

public record HardwareComponentInstanceState(int condition) {
    public HardwareComponentInstanceState {
        if (condition < 0 || condition > 1_000_000) {
            throw new IllegalArgumentException("Condition must be between 0 and 1000000");
        }
    }
}
