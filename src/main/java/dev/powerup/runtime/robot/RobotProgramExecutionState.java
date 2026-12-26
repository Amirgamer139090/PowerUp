package dev.powerup.runtime.robot;

import java.util.Objects;

public record RobotProgramExecutionState(RobotExecutionState state, String diagnostic) {
    public RobotProgramExecutionState {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(diagnostic, "diagnostic");
        if (diagnostic.length() > 512) {
            throw new IllegalArgumentException("Robot execution diagnostic is too long");
        }
    }
}
