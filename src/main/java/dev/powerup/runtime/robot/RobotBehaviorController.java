package dev.powerup.runtime.robot;

import java.util.Objects;

public final class RobotBehaviorController {
    private final RobotMovementController movement;
    private RobotBehaviorPlan plan;
    private int actionIndex;
    private int completedRepetitions;
    private boolean running;
    private String diagnostic = "STOPPED";

    public RobotBehaviorController(RobotMovementController movement) {
        this.movement = Objects.requireNonNull(movement, "movement");
    }

    public RobotBehaviorStatus start(RobotBehaviorPlan newPlan) {
        Objects.requireNonNull(newPlan, "newPlan");
        if (!movement.hasMotor()) {
            diagnostic = "MOTOR_REQUIRED";
            return status();
        }
        plan = newPlan;
        actionIndex = 0;
        completedRepetitions = 0;
        running = true;
        diagnostic = "RUNNING";
        return status();
    }

    public RobotBehaviorStatus tick() {
        movement.tick();
        if (!running || plan == null) {
            return status();
        }
        if (movement.isStopped()) {
            running = false;
            diagnostic = "ROBOT_STOPPED";
            return status();
        }
        RobotMovementAction action = plan.actions().get(actionIndex);
        if (action == RobotMovementAction.STOP) {
            running = false;
            diagnostic = "STOPPED";
            return status();
        }
        RobotMovementResult result = movement.request(action);
        if (!result.success()) {
            if (!result.code().equals("MOVEMENT_COOLDOWN")) {
                running = false;
                diagnostic = result.code();
            }
            return status();
        }
        actionIndex++;
        if (actionIndex >= plan.actions().size()) {
            actionIndex = 0;
            completedRepetitions++;
            if (completedRepetitions >= plan.repetitions()) {
                running = false;
                diagnostic = "COMPLETED";
            }
        }
        return status();
    }

    public RobotBehaviorStatus stop() {
        running = false;
        diagnostic = "STOPPED";
        return status();
    }

    public RobotBehaviorPlan plan() {
        return plan;
    }

    public void restorePlan(RobotBehaviorPlan restoredPlan, int restoredActionIndex, int restoredRepetitions,
                            boolean restoredRunning) {
        if (restoredPlan == null) {
            plan = null;
            actionIndex = 0;
            completedRepetitions = 0;
            running = false;
            diagnostic = "STOPPED";
            return;
        }
        plan = restoredPlan;
        actionIndex = Math.max(0, Math.min(restoredActionIndex, restoredPlan.actions().size() - 1));
        completedRepetitions = Math.max(0, Math.min(restoredRepetitions, restoredPlan.repetitions()));
        running = restoredRunning;
        diagnostic = running ? "RUNNING" : "STOPPED";
    }

    public boolean isRunning() {
        return running;
    }

    public RobotBehaviorStatus status() {
        return new RobotBehaviorStatus(running, actionIndex, completedRepetitions, diagnostic);
    }
}
