package dev.powerup.runtime.computer.volume;

/** Mount access mode. Write attempts through READ_ONLY mounts are always rejected. */
public enum VolumeAccessMode {
    READ_ONLY,
    READ_WRITE
}
