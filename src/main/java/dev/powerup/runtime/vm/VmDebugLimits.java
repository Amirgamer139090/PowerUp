package dev.powerup.runtime.vm;

/**
 * Resource limits for host-side debugging and guest traceback inspection. All inspection is
 * read-only and bounded; limits follow the existing VM resource-limit conventions.
 */
public record VmDebugLimits(int maxTracebackDepth, int maxInspectedFrames, int maxInspectedVariables,
                            int maxOperandStackSlots, int maxBreakpoints, int maxDebuggerSessions,
                            int maxInspectedTasks) {
    public VmDebugLimits {
        if (maxTracebackDepth < 1 || maxInspectedFrames < 1 || maxInspectedVariables < 1
                || maxOperandStackSlots < 1 || maxBreakpoints < 1 || maxDebuggerSessions < 1
                || maxInspectedTasks < 1) {
            throw new IllegalArgumentException("debug limits must be positive");
        }
    }

    public static VmDebugLimits defaults() {
        return new VmDebugLimits(64, 64, 256, 64, 64, 4, 64);
    }
}
