package dev.powerup.hardware.runtime;

public enum HardwareExecutionState {
    READY,
    RUNNING,
    PAUSED,
    SUSPENDED,
    STOPPED,
    FAULTED,
    UNAVAILABLE,
    REMOVED
}
