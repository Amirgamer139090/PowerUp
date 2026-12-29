package dev.powerup.runtime.device;

public final class DeviceCheckpointException extends Exception {
    private final String code;

    public DeviceCheckpointException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
