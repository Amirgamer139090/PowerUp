package dev.powerup.runtime.robot;

import java.util.Objects;

public record RobotBehaviorStatus(boolean running, int actionIndex, int completedRepetitions, String diagnostic) {
    public RobotBehaviorStatus {
        Objects.requireNonNull(diagnostic, "diagnostic");
        if (actionIndex < 0 || actionIndex > RobotBehaviorPlan.MAX_ACTIONS || completedRepetitions < 0
                || completedRepetitions > RobotBehaviorPlan.MAX_REPETITIONS || diagnostic.length() > 512) {
            throw new IllegalArgumentException("Invalid robot behavior status");
        }
    }
}
