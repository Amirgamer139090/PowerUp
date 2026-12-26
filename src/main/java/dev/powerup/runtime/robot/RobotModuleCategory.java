package dev.powerup.runtime.robot;

public enum RobotModuleCategory {
    CHASSIS("chassis"),
    PROCESSOR("processor"),
    ENERGY("energy"),
    MOVEMENT("movement"),
    TOOL("tool");

    private final String id;

    RobotModuleCategory(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public static RobotModuleCategory fromId(String id) {
        for (RobotModuleCategory category : values()) {
            if (category.id.equals(id)) {
                return category;
            }
        }
        throw new IllegalArgumentException("Unknown robot module category");
    }
}
