package dev.powerup.runtime.machine;

public enum MachineKind {
    PROCESSOR("processor"),
    SORTER("sorter"),
    FABRICATOR("fabricator");

    private final String id;

    MachineKind(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public static MachineKind fromId(String id) {
        for (MachineKind kind : values()) {
            if (kind.id.equals(id)) {
                return kind;
            }
        }
        throw new IllegalArgumentException("Unknown machine kind");
    }
}
