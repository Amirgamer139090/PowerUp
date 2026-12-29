package dev.powerup.runtime.computer.volume;

/** Volume role. RECOVERY volumes are supported only where the existing architecture provides them. */
public enum VolumeKind {
    SYSTEM,
    DATA,
    RECOVERY
}
