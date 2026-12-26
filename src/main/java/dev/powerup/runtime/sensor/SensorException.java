package dev.powerup.runtime.sensor;

public final class SensorException extends RuntimeException {
    private final String code;

    public SensorException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
