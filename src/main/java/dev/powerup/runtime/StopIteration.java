package dev.powerup.runtime;

public class StopIteration extends RuntimeError {
    public StopIteration() {
        super("Iterator is exhausted");
    }

    public StopIteration(String message) {
        super(message);
    }
}
