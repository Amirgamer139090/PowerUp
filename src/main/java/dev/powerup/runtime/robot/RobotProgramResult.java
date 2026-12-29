package dev.powerup.runtime.robot;

import java.util.Objects;

public record RobotProgramResult(boolean success, String code, String diagnostic) {
    public RobotProgramResult {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(diagnostic, "diagnostic");
        if (code.isBlank() || code.length() > 128 || diagnostic.length() > 512 || success != code.equals("OK")) {
            throw new IllegalArgumentException("Invalid robot program result");
        }
    }

    public static RobotProgramResult ok() {
        return new RobotProgramResult(true, "OK", "OK");
    }

    public static RobotProgramResult ok(String diagnostic) {
        return new RobotProgramResult(true, "OK", diagnostic);
    }

    public static RobotProgramResult fail(String code) {
        return new RobotProgramResult(false, code, code);
    }

    public static RobotProgramResult fail(String code, String diagnostic) {
        return new RobotProgramResult(false, code, diagnostic);
    }
}
