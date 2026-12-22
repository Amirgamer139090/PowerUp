package dev.powerup.runtime.robot;

import java.util.Objects;

public record RobotAssemblyTickResult(RobotAssemblyState state, int progress, long energyUsed, boolean completed,
                                      String diagnostic, RobotHardwareSnapshot completedRobot) {
    public RobotAssemblyTickResult {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(diagnostic, "diagnostic");
        if (progress < 0 || energyUsed < 0) {
            throw new IllegalArgumentException("Invalid robot assembly tick result");
        }
    }

    public static RobotAssemblyTickResult noOp(RobotAssemblyState state, String diagnostic) {
        return new RobotAssemblyTickResult(state, 0, 0, false, diagnostic, null);
    }
}
