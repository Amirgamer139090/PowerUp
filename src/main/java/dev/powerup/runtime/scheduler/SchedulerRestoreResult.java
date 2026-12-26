package dev.powerup.runtime.scheduler;

import dev.powerup.runtime.vm.VmDiagnostic;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record SchedulerRestoreResult(Optional<TaskSnapshot> task, List<VmDiagnostic> diagnostics) {
    public SchedulerRestoreResult {
        task = Objects.requireNonNull(task, "task");
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }

    public static SchedulerRestoreResult success(TaskSnapshot task) {
        return new SchedulerRestoreResult(Optional.of(Objects.requireNonNull(task, "task")), List.of());
    }

    public static SchedulerRestoreResult failure(List<VmDiagnostic> diagnostics) {
        return new SchedulerRestoreResult(Optional.empty(), diagnostics);
    }

    public boolean isSuccess() {
        return task.isPresent() && diagnostics.isEmpty();
    }

    public TaskSnapshot taskOrThrow() {
        return task.orElseThrow(() -> new IllegalStateException("Scheduler checkpoint restoration failed"));
    }
}
