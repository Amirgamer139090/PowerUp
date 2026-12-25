package dev.powerup.runtime.vm;

import java.util.Objects;
import java.util.Optional;

/** Describes why a debugger-driven execution loop stopped. */
public record VmDebugStop(Reason reason, VmDebugLocation location,
                          Optional<VmExecutionResult> result) {
    public enum Reason {
        BREAKPOINT,
        STEP_INTO,
        STEP_OVER,
        STEP_OUT,
        PAUSED,
        YIELDED,
        COMPLETED,
        FAILED,
        CANCELLED
    }

    public VmDebugStop {
        reason = Objects.requireNonNull(reason, "reason");
        result = Objects.requireNonNull(result, "result");
    }

    public boolean isTerminal() {
        return reason == Reason.COMPLETED || reason == Reason.FAILED || reason == Reason.CANCELLED;
    }
}
