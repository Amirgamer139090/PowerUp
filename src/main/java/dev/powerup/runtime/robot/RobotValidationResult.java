package dev.powerup.runtime.robot;

import java.util.List;

public record RobotValidationResult(boolean valid, List<String> errors) {
    public RobotValidationResult {
        errors = List.copyOf(errors);
        if (errors.size() > 16 || valid != errors.isEmpty()) {
            throw new IllegalArgumentException("Invalid robot validation result");
        }
    }

    public static RobotValidationResult success() {
        return new RobotValidationResult(true, List.of());
    }

    public static RobotValidationResult invalid(List<String> errors) {
        return new RobotValidationResult(false, errors);
    }
}
