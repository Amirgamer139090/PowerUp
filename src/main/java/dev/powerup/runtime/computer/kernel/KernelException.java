package dev.powerup.runtime.computer.kernel;

/** Thrown when kernel startup, ABI validation, or process enforcement rejects a request. */
public final class KernelException extends RuntimeException {
    private final String code;

    public KernelException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
