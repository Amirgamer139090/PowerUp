package dev.powerup.runtime.computer.kernel;

/**
 * Process lifecycle states frozen by ADR-G. SUSPENDED is representable but
 * suspend/resume operations are explicitly unsupported in OS-4 because the
 * canonical runtime does not provide a safe resume contract; the state is never
 * simulated by merely changing a Java enum.
 */
public enum ProcessState {
    CREATED,
    STARTING,
    RUNNABLE,
    SUSPENDED,
    TERMINATING,
    TERMINATED,
    FAILED
}
