package dev.powerup.hardware.runtime;

import dev.powerup.runtime.computer.ComputerRuntimeResult;
import java.util.List;
import java.util.Objects;

public record HardwareExecutionResult(Status status, String code, String message, long taskId,
                                      List<String> diagnostics) {
    public enum Status {
        STARTED,
        RUNNING,
        STOPPED,
        NO_OP,
        DENIED,
        FAULTED,
        COMPILATION_FAILED,
        HARDWARE_CHANGED
    }

    public HardwareExecutionResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(diagnostics, "diagnostics");
        diagnostics = List.copyOf(diagnostics);
        if (diagnostics.size() > 64) {
            throw new IllegalArgumentException("Too many hardware execution diagnostics");
        }
    }

    public static HardwareExecutionResult success(Status status, long taskId) {
        return new HardwareExecutionResult(status, null, null, taskId, List.of());
    }

    public static HardwareExecutionResult failure(Status status, String code, String message, List<String> diagnostics) {
        return new HardwareExecutionResult(status, Objects.requireNonNull(code), Objects.requireNonNull(message), -1,
                diagnostics);
    }

    public static HardwareExecutionResult from(ComputerRuntimeResult result) {
        Objects.requireNonNull(result, "result");
        Status status = switch (result.status()) {
            case STARTED -> Status.STARTED;
            case RUNNING -> Status.RUNNING;
            case STOPPED -> Status.STOPPED;
            case NO_OP -> Status.NO_OP;
            case DENIED -> Status.DENIED;
            case FAULTED -> Status.FAULTED;
        };
        return result.isSuccess() ? success(status, result.taskId())
                : new HardwareExecutionResult(status, result.code(), result.message(), result.taskId(), List.of());
    }

    public boolean isSuccess() {
        return code == null;
    }
}
