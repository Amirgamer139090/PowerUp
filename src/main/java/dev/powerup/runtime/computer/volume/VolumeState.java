package dev.powerup.runtime.computer.volume;

/** Volume lifecycle state. REMOVED records are tombstones; they grant no access. */
public enum VolumeState {
    ACTIVE,
    REMOVED
}
