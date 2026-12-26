package dev.powerup.runtime.robot;

import java.util.List;
import java.util.Objects;

public record RobotBehaviorPlan(List<RobotMovementAction> actions, int repetitions) {
    public static final int MAX_ACTIONS = 16;
    public static final int MAX_REPETITIONS = 16;

    public RobotBehaviorPlan {
        Objects.requireNonNull(actions, "actions");
        if (actions.isEmpty() || actions.size() > MAX_ACTIONS || repetitions < 1 || repetitions > MAX_REPETITIONS
                || actions.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Invalid robot behavior plan");
        }
        actions = List.copyOf(actions);
    }
}
