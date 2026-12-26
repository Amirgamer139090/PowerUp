package dev.powerup.runtime.computer;

import java.util.Objects;

public record ComputerRuntimeResult(Status status, String code, String message, long taskId) {
    public enum Status {
        STARTED,
        RUNNING,
        STOPPED,
        NO_OP,
        DENIED,
        FAULTED
    }

    public ComputerRuntimeResult {
        Objects.requireNonNull(status, "status");
        if (taskId <= 0 && taskId != -1) {
            throw new IllegalArgumentException("Invalid computer task ID");
        }
        if (code == null && message != null || code != null && (code.isBlank() || message == null || message.isBlank())) {
            throw new IllegalArgumentException("Invalid computer runtime result");
        }
    }

    public static ComputerRuntimeResult success(Status status, long taskId) {
        return new ComputerRuntimeResult(status, null, null, taskId);
    }

    public static ComputerRuntimeResult failure(Status status, String code, String message, long taskId) {
        return new ComputerRuntimeResult(status, code, message, taskId);
    }

    public boolean isSuccess() {
        return code == null;
    }
}
