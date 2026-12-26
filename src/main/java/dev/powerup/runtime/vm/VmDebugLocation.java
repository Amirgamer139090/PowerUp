package dev.powerup.runtime.vm;

import java.util.Objects;

/** A guest execution location: module/function identity, bytecode offset, and optional source line. */
public record VmDebugLocation(String moduleName, String functionName, int functionId,
                              long instructionOffset, int line, int column) {
    public VmDebugLocation {
        moduleName = Objects.requireNonNull(moduleName, "moduleName");
        functionName = Objects.requireNonNull(functionName, "functionName");
        if (functionId < 0 || instructionOffset < 0) {
            throw new IllegalArgumentException("functionId and instructionOffset must be non-negative");
        }
    }

    /** Whether source line information is available from debug metadata. */
    public boolean hasSourceLocation() {
        return line >= 1 && column >= 1;
    }
}
