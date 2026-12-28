package dev.powerup.runtime.computer.boot;

/**
 * Recovery-entry fallback policy. {@code NONE} means the recovery entry has no
 * fallback; {@code DEFAULT_ENTRY} permits falling back to the catalog default.
 */
public enum BootRecoveryFallback {
    NONE,
    DEFAULT_ENTRY
}
