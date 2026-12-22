package dev.powerup.runtime.device;

public enum MachineState {
    OFF("off"),
    IDLE("idle"),
    RUNNING("running"),
    PAUSED("paused"),
    STOPPED("stopped"),
    FAILED("failed"),
    REMOVED("removed");

    private final String id;

    MachineState(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }
}
