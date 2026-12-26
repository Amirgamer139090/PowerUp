package dev.powerup.hardware.firmware;

/**
 * Startup state machine for firmware execution.
 *
 * <p>Tracks the lifecycle of a firmware boot session from host initiation
 * through guest execution to a stable terminal state.
 */
public enum FirmwareStartupStatus {
    /** Firmware has not been started yet. */
    NOT_STARTED,

    /** Firmware image is being resolved and validated. */
    RESOLVING,

    /** Firmware PBC is being compiled/verified. */
    COMPILING,

    /** Firmware VM session is being created. */
    CREATING_SESSION,

    /** Firmware is executing through the canonical VM. */
    EXECUTING,

    /** Firmware completed successfully and entered firmware-ready state. */
    READY,

    /** Firmware reported incompatibility with the current hardware. */
    INCOMPATIBLE,

    /** Firmware execution failed (verifier rejection, runtime error, etc.). */
    FAILED,

    /** Firmware execution was explicitly terminated by the host. */
    TERMINATED,

    /** Firmware execution exceeded its instruction or memory budget. */
    TIMEOUT,

    /** No active firmware image is installed. */
    NO_FIRMWARE
}
