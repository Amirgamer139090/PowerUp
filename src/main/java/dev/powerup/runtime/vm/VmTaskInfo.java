package dev.powerup.runtime.vm;

import java.util.List;
import java.util.Objects;

/**
 * Read-only snapshot of one guest task for scheduler-aware debugging.
 *
 * <p>{@code framesAvailable} is false when the task state does not retain an inspectable frame
 * stack; callers must treat that as an explicit limitation instead of empty or fabricated data.
 * Task identifiers are opaque labels only; no host object references are exposed.</p>
 */
public record VmTaskInfo(long taskId, String state, boolean root, boolean framesAvailable,
                         List<VmFrameInfo> frames) {
    public VmTaskInfo {
        state = Objects.requireNonNull(state, "state");
        frames = List.copyOf(Objects.requireNonNull(frames, "frames"));
    }
}
