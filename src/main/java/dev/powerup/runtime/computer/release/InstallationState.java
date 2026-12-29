package dev.powerup.runtime.computer.release;

/** Installation lifecycle state. */
public enum InstallationState {
    /** Content staged but not committed; recoverable, never bootable. */
    STAGED,
    /** Atomically published and bootable. */
    COMMITTED,
    /** Installation failed before commit; content must be rolled back. */
    FAILED,
    /** Removed from the catalog; content deleted best-effort. */
    REMOVED
}
