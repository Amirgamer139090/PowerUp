package dev.powerup.runtime;

public class MemoryError extends RuntimeError {
    private final long limitBytes;
    private final long usedBytes;
    private final long requestedBytes;

    public MemoryError(String message) {
        this(message, -1, -1, -1);
    }

    public MemoryError(String message, long limitBytes, long usedBytes, long requestedBytes) {
        super(message);
        this.limitBytes = limitBytes;
        this.usedBytes = usedBytes;
        this.requestedBytes = requestedBytes;
    }

    public long limitBytes() {
        return limitBytes;
    }

    public long usedBytes() {
        return usedBytes;
    }

    public long requestedBytes() {
        return requestedBytes;
    }
}
