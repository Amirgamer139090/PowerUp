package dev.powerup.runtime.device;

public enum MachineState {
    IDLE("idle"),
    RUNNING("running"),
    STOPPED("stopped"),
    FAILED("failed");

    private final String id;

    MachineState(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }
}
