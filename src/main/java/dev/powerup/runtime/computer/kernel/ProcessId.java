package dev.powerup.runtime.computer.kernel;

import java.util.Objects;

/**
 * Process identity: a positive {@code long} exactly equal to the canonical
 * {@code Scheduler} task ID of the process root. Allocated only by the existing
 * scheduler, never independently by the kernel or host process manager, and never
 * reused within one boot. No second task allocator exists.
 */
public record ProcessId(long value) {
    public ProcessId {
        if (value <= 0) {
            throw new IllegalArgumentException("ProcessId must be a positive scheduler task id");
        }
    }

    public static ProcessId of(long schedulerTaskId) {
        return new ProcessId(schedulerTaskId);
    }

    @Override
    public String toString() {
        return Long.toString(value);
    }
}
