package dev.powerup.runtime.scheduler;

import dev.powerup.runtime.vm.VmDiagnostic;
import dev.powerup.runtime.vm.VmExecutionResult;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

public record TaskSnapshot(long taskId, TaskStatus status, long instructionsExecuted,
                           OptionalLong deadline, boolean cancellationRequested,
                           List<VmDiagnostic> diagnostics, Optional<VmExecutionResult> result) {
    public TaskSnapshot {
        status = Objects.requireNonNull(status, "status");
        deadline = Objects.requireNonNull(deadline, "deadline");
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
        result = Objects.requireNonNull(result, "result");
        if (taskId <= 0 || instructionsExecuted < 0) {
            throw new IllegalArgumentException("Invalid task snapshot");
        }
    }
}
