package dev.powerup.runtime.computer.release;

/** Thrown when an OS release package or installation operation is rejected. */
public final class OsReleaseException extends RuntimeException {
    private final String code;

    public OsReleaseException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
