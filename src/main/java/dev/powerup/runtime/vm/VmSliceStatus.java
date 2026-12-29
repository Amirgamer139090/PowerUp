package dev.powerup.runtime.vm;

public enum VmSliceStatus {
    RUNNING,
    YIELDED,
    COMPLETED,
    FAILED,
    CANCELLED
}
