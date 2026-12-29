package dev.powerup.runtime.vm;

import java.util.Objects;
import java.util.Optional;

public record VmExecutionSlice(VmSliceStatus status, int instructionsExecuted,
                               Optional<VmExecutionResult> result) {
    public VmExecutionSlice {
        status = Objects.requireNonNull(status, "status");
        result = Objects.requireNonNull(result, "result");
        if (instructionsExecuted < 0) {
            throw new IllegalArgumentException("instructionsExecuted must be non-negative");
        }
    }

    public static VmExecutionSlice of(VmSliceStatus status, int instructionsExecuted,
                                      Optional<VmExecutionResult> result) {
        return new VmExecutionSlice(status, instructionsExecuted, result);
    }

    public boolean isTerminal() {
        return status == VmSliceStatus.COMPLETED || status == VmSliceStatus.FAILED
                || status == VmSliceStatus.CANCELLED;
    }
}
