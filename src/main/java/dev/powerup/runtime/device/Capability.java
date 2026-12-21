package dev.powerup.runtime.device;

public enum Capability {
    SYSTEM("system"),
    TIME("time"),
    ENERGY("energy"),
    MACHINE("machine"),
    SENSOR("sensor"),
    ROBOT("robot"),
    NETWORK("network"),
    STORAGE("storage");

    private final String id;

    Capability(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public static Capability fromId(String id) {
        if (id == null) {
            return null;
        }
        for (Capability capability : values()) {
            if (capability.id.equals(id)) {
                return capability;
            }
        }
        return null;
    }
}
