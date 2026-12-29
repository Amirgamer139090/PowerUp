package dev.powerup.runtime.robot;

import java.util.List;

public record RobotAssemblyResult(boolean success, String code, List<String> errors, List<String> components) {
    public RobotAssemblyResult {
        errors = List.copyOf(errors);
        components = List.copyOf(components);
        if (errors.size() > 16 || components.size() > 16 || code == null || code.isBlank()
                || success != errors.isEmpty()) {
            throw new IllegalArgumentException("Invalid robot assembly result");
        }
    }

    public static RobotAssemblyResult ok() {
        return new RobotAssemblyResult(true, "OK", List.of(), List.of());
    }

    public static RobotAssemblyResult ok(String component) {
        return new RobotAssemblyResult(true, "OK", List.of(), List.of(component));
    }

    public static RobotAssemblyResult okComponents(List<String> components) {
        return new RobotAssemblyResult(true, "OK", List.of(), components);
    }

    public static RobotAssemblyResult fail(String code) {
        return new RobotAssemblyResult(false, code, List.of(code), List.of());
    }

    public static RobotAssemblyResult fail(List<String> errors) {
        return new RobotAssemblyResult(false, errors.isEmpty() ? "ASSEMBLY_INVALID" : errors.getFirst(), errors,
                List.of());
    }
}
