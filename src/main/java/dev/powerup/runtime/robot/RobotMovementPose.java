package dev.powerup.runtime.robot;

import java.util.Objects;

public record RobotMovementPose(long dimension, int x, int y, int z, RobotMovementDirection direction) {
    public RobotMovementPose {
        if (dimension < 0) {
            throw new IllegalArgumentException("Dimension must be non-negative");
        }
        Objects.requireNonNull(direction, "direction");
    }

    public RobotMovementPose offset(RobotMovementDirection movementDirection, int distance) {
        Objects.requireNonNull(movementDirection, "movementDirection");
        if (distance < 0 || distance > 1) {
            throw new IllegalArgumentException("Robot movement distance must be zero or one");
        }
        try {
            return new RobotMovementPose(dimension, Math.addExact(x, movementDirection.dx() * distance), y,
                    Math.addExact(z, movementDirection.dz() * distance), direction);
        } catch (ArithmeticException error) {
            throw new IllegalArgumentException("Robot movement position overflow", error);
        }
    }

    public RobotMovementPose withDirection(RobotMovementDirection newDirection) {
        return new RobotMovementPose(dimension, x, y, z, Objects.requireNonNull(newDirection, "newDirection"));
    }
}
