package dev.powerup.runtime.computer.boot;

/**
 * OS-3 portion of the frozen boot state machine (ADR-E). Kernel initialization,
 * services, and user environment are later milestones and are not represented.
 * Failure labels are diagnostics, not additional normal stages.
 */
public enum BootState {
    POWER_OFF,
    FIRMWARE_LOAD,
    POST,
    BOOT_DEVICE_SCAN,
    BOOTLOADER,
    OS_LOADER,
    RECOVERY,
    FAULT
}
