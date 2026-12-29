package dev.powerup.runtime.computer.boot;

import java.util.Objects;
import java.util.Optional;

/**
 * Host-built boot-selection request passed to the guest bootloader as bounded
 * scalar inputs. The guest bootloader performs the selection policy; the host
 * only validates inputs and enforces the final result.
 *
 * @param manualEntry     explicit manual selection request, if any
 * @param manualActive    whether a manual selection is currently awaiting input
 * @param recoveryRequested whether recovery policy requires a recovery entry
 * @param elapsedTicks    logical ticks elapsed in the current boot attempt
 * @param timeoutTicks    logical manual-selection timeout; 0 means no timeout
 */
public record BootSelectionRequest(Optional<BootEntryId> manualEntry, boolean manualActive,
                                   boolean recoveryRequested, long elapsedTicks, long timeoutTicks) {
    public BootSelectionRequest {
        Objects.requireNonNull(manualEntry, "manualEntry");
        if (elapsedTicks < 0 || timeoutTicks < 0) {
            throw new IllegalArgumentException("Tick values must be non-negative");
        }
        if (timeoutTicks > BootEntry.MAX_TIMEOUT_TICKS) {
            throw new IllegalArgumentException("Timeout out of range");
        }
    }

    public static BootSelectionRequest of(Optional<BootEntryId> manualEntry, boolean manualActive,
                                          boolean recoveryRequested, long elapsedTicks, long timeoutTicks) {
        return new BootSelectionRequest(manualEntry, manualActive, recoveryRequested, elapsedTicks, timeoutTicks);
    }
}
