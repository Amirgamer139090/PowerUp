package dev.powerup.runtime;

public class ValueError extends RuntimeError {
    public ValueError(String message) {
        super(message);
    }
}
