package dev.powerup.runtime.vm;

import java.util.Objects;

/**
 * One guest call frame in a {@link VmTraceback}, innermost frame first.
 *
 * <p>Lines and columns are one-based code-point columns resolved through the module source map;
 * they are {@code -1} when no source mapping exists. The call site is the location in the caller
 * that invoked this frame; it is {@code -1} for the outermost frame. No host class names, host
 * filesystem paths, or host objects appear in this model.</p>
 */
public record VmTraceFrame(String moduleName, String functionName, int functionId,
                           long instructionOffset, int line, int column,
                           long callSiteOffset, int callSiteLine, int callSiteColumn,
                           boolean synthetic) {
    public VmTraceFrame {
        moduleName = Objects.requireNonNull(moduleName, "moduleName");
        functionName = Objects.requireNonNull(functionName, "functionName");
        if (functionId < 0) {
            throw new IllegalArgumentException("functionId must be non-negative");
        }
        if (instructionOffset < 0) {
            throw new IllegalArgumentException("instructionOffset must be non-negative");
        }
    }

    /** Whether line information is available from debug metadata. */
    public boolean hasSourceLocation() {
        return line >= 1 && column >= 1;
    }
}
