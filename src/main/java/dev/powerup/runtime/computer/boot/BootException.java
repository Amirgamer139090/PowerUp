package dev.powerup.runtime.computer.boot;

/** Host-side boot failure with a stable diagnostic code. */
public final class BootException extends RuntimeException {
    private final String code;

    public BootException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
