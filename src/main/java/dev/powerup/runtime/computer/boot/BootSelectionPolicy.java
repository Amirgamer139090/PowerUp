package dev.powerup.runtime.computer.boot;

/**
 * Bounded host-side boot selection policy constants. The selection precedence
 * itself (manual, recovery, default, priority, none) is frozen by ADR-E and is
 * executed by the guest bootloader; this record only bounds host behavior such
 * as automatic retry attempts and the default logical timeout.
 *
 * @param maxBootAttempts maximum automatic boot attempts before entering recovery/fault
 * @param defaultTimeoutTicks default logical manual-selection timeout; 0 disables it
 */
public record BootSelectionPolicy(int maxBootAttempts, long defaultTimeoutTicks) {
    public static final int MAX_BOOT_ATTEMPTS = 3;
    public static final long DEFAULT_TIMEOUT_TICKS = 100;

    public BootSelectionPolicy {
        if (maxBootAttempts < 1 || maxBootAttempts > MAX_BOOT_ATTEMPTS) {
            throw new IllegalArgumentException("maxBootAttempts out of range");
        }
        if (defaultTimeoutTicks < 0 || defaultTimeoutTicks > BootEntry.MAX_TIMEOUT_TICKS) {
            throw new IllegalArgumentException("defaultTimeoutTicks out of range");
        }
    }

    public static BootSelectionPolicy defaults() {
        return new BootSelectionPolicy(MAX_BOOT_ATTEMPTS, DEFAULT_TIMEOUT_TICKS);
    }
}
