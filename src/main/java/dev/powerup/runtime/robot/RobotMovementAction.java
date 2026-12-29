package dev.powerup.runtime.robot;

public enum RobotMovementAction {
    FORWARD,
    BACKWARD,
    TURN_LEFT,
    TURN_RIGHT,
    STOP;

    public static RobotMovementAction fromId(String id) {
        if (id == null) {
            throw new IllegalArgumentException("Movement action is missing");
        }
        return valueOf(id.toUpperCase(java.util.Locale.ROOT));
    }
}
