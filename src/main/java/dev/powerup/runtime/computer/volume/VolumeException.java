package dev.powerup.runtime.computer.volume;

/** Thrown when a volume operation is rejected by host policy or storage constraints. */
public final class VolumeException extends RuntimeException {
    private final String code;

    public VolumeException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
