package dev.powerup.runtime.robot;

import java.util.Objects;

public record RobotMovementResult(boolean success, String code, String diagnostic, RobotMovementPose pose,
                                  long energyUsed) {
    public RobotMovementResult {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(diagnostic, "diagnostic");
        Objects.requireNonNull(pose, "pose");
        if (code.isBlank() || code.length() > 128 || diagnostic.length() > 512 || energyUsed < 0
                || success != code.equals("OK")) {
            throw new IllegalArgumentException("Invalid robot movement result");
        }
    }

    public static RobotMovementResult success(RobotMovementPose pose, long energyUsed) {
        return new RobotMovementResult(true, "OK", "OK", pose, energyUsed);
    }

    public static RobotMovementResult success(RobotMovementPose pose, long energyUsed, String diagnostic) {
        return new RobotMovementResult(true, "OK", diagnostic, pose, energyUsed);
    }

    public static RobotMovementResult fail(String code, RobotMovementPose pose) {
        return new RobotMovementResult(false, code, code, pose, 0);
    }

    public static RobotMovementResult fail(String code, String diagnostic, RobotMovementPose pose) {
        return new RobotMovementResult(false, code, diagnostic, pose, 0);
    }
}
