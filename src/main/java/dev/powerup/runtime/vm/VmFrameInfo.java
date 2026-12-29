package dev.powerup.runtime.vm;

import java.util.Objects;

/** Read-only snapshot of one guest call frame for debugger inspection. */
public record VmFrameInfo(int depth, String moduleName, String functionName, int functionId,
                          long instructionOffset, int line, int column) {
    public VmFrameInfo {
        moduleName = Objects.requireNonNull(moduleName, "moduleName");
        functionName = Objects.requireNonNull(functionName, "functionName");
        if (depth < 0 || functionId < 0 || instructionOffset < 0) {
            throw new IllegalArgumentException("invalid frame identity");
        }
    }

    public boolean hasSourceLocation() {
        return line >= 1 && column >= 1;
    }
}
