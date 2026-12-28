package dev.powerup.runtime.computer.boot;

import java.util.Objects;
import java.util.Optional;

/**
 * Host-owned boot state machine for the implemented portion of the boot chain
 * (through OS-4 KERNEL_INIT). The host owns power state and enforces lifecycle
 * transitions; boot-entry selection is performed by the guest bootloader through
 * {@link BootCoordinator}. Automatic retries are bounded by
 * {@link BootSelectionPolicy#maxBootAttempts()}.
 */
public final class BootStateMachine {
    private final BootSelectionPolicy policy;
    private BootState state = BootState.POWER_OFF;
    private int attempts;
    private BootFailureDiagnostic lastDiagnostic =
            BootFailureDiagnostic.of("POWER_OFF", "Computer is powered off");

    public BootStateMachine(BootSelectionPolicy policy) {
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    public BootState state() {
        return state;
    }

    public int attempts() {
        return attempts;
    }

    public BootFailureDiagnostic lastDiagnostic() {
        return lastDiagnostic;
    }

    public void powerOn() {
        transition(BootState.FIRMWARE_LOAD, "FIRMWARE_LOAD", "Firmware load started");
        attempts = 0;
    }

    public void firmwareLoaded() {
        require(BootState.FIRMWARE_LOAD, "FIRMWARE_NOT_LOADED");
        transition(BootState.POST, "POST", "Firmware initialized; POST started");
    }

    public void postPassed() {
        require(BootState.POST, "POST_NOT_PASSED");
        transition(BootState.BOOT_DEVICE_SCAN, "BOOT_DEVICE_SCAN", "POST passed; scanning boot devices");
    }

    /** Records boot-device/catalog scan outcome. */
    public void catalogScanned(boolean available) {
        require(BootState.BOOT_DEVICE_SCAN, "SCAN_NOT_ACTIVE");
        if (available) {
            transition(BootState.BOOTLOADER, "BOOTLOADER", "Boot catalog available");
        } else {
            fail("NO_BOOT_DEVICE", "No boot device or catalog is available");
        }
    }

    public void bootloaderStarted() {
        require(BootState.BOOTLOADER, "BOOTLOADER_NOT_ACTIVE");
    }

    /** Records a validated handoff; transitions to OS_LOADER. */
    public void selectionCompleted(BootHandoff handoff) {
        require(BootState.BOOTLOADER, "BOOTLOADER_NOT_ACTIVE");
        Objects.requireNonNull(handoff, "handoff");
        transition(BootState.OS_LOADER, "OS_LOADER", "Bootloader selected entry " + handoff.entryId());
    }

    /** Records kernel startup after strong handoff revalidation; transitions to KERNEL_INIT. */
    public void kernelStarted() {
        require(BootState.OS_LOADER, "OS_LOADER_NOT_ACTIVE");
        transition(BootState.KERNEL_INIT, "KERNEL_INIT", "Kernel initialization started");
    }

    /**
     * Records a validated kernel-ready result. The machine remains in KERNEL_INIT:
     * OS-4 does not claim OS readiness and does not implement services or the
     * user environment.
     */
    public void kernelReady(String message) {
        require(BootState.KERNEL_INIT, "KERNEL_INIT_NOT_ACTIVE");
        lastDiagnostic = BootFailureDiagnostic.of("KERNEL_READY", message);
    }

    /** Records kernel panic/failure; enters RECOVERY when a recovery path exists, else FAULT. */
    public void kernelFailed(String code, String message, boolean recoveryAvailable) {
        BootFailureDiagnostic diagnostic = BootFailureDiagnostic.of(code, message);
        lastDiagnostic = diagnostic;
        if (recoveryAvailable && attempts < policy.maxBootAttempts()) {
            attempts++;
            transition(BootState.RECOVERY, code, message);
        } else {
            transition(BootState.FAULT, code, message);
        }
    }

    /** Records a boot failure; enters RECOVERY when a recovery path exists, else FAULT. */
    public void selectionFailed(String code, String message, boolean recoveryAvailable) {
        BootFailureDiagnostic diagnostic = BootFailureDiagnostic.of(code, message);
        lastDiagnostic = diagnostic;
        if (recoveryAvailable && attempts < policy.maxBootAttempts()) {
            attempts++;
            transition(BootState.RECOVERY, code, message);
        } else {
            transition(BootState.FAULT, code, message);
        }
    }

    /** Records an unrecoverable failure and transitions to FAULT. */
    public void fail(String code, String message) {
        transition(BootState.FAULT, code, message);
    }

    public void recoverySelected() {
        require(BootState.RECOVERY, "RECOVERY_NOT_ACTIVE");
        transition(BootState.OS_LOADER, "RECOVERY_SELECTED", "Recovery entry selected");
    }

    public void fault(String code, String message) {
        transition(BootState.FAULT, code, message);
    }

    public void powerOff() {
        state = BootState.POWER_OFF;
        attempts = 0;
        lastDiagnostic = BootFailureDiagnostic.of("POWER_OFF", "Computer is powered off");
    }

    private void require(BootState expected, String code) {
        if (state != expected) {
            throw new BootException(code, "Invalid boot state transition from " + state);
        }
    }

    private void transition(BootState next, String code, String message) {
        state = next;
        lastDiagnostic = BootFailureDiagnostic.of(code, message);
    }
}
