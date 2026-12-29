package dev.powerup.runtime.robot;

public interface RobotMovementSink {
    default boolean isAvailable() {
        return true;
    }

    boolean move(RobotMovementPose from, RobotMovementPose to);
}
