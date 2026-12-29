package dev.powerup.runtime.computer.boot;

/**
 * Portion of the frozen boot state machine (ADR-E) implemented so far. Kernel
 * initialization (KERNEL_INIT) is the OS-4 stage; services and user environment
 * are later milestones and are not represented. Failure labels are diagnostics,
 * not additional normal stages.
 */
public enum BootState {
    POWER_OFF,
    FIRMWARE_LOAD,
    POST,
    BOOT_DEVICE_SCAN,
    BOOTLOADER,
    OS_LOADER,
    KERNEL_INIT,
    RECOVERY,
    FAULT
}
