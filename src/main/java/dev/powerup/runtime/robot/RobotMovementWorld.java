package dev.powerup.runtime.robot;

public interface RobotMovementWorld {
    boolean isLoaded(long dimension, int x, int y, int z);

    boolean isSolid(long dimension, int x, int y, int z);
}
