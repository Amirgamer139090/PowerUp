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

    /** Firmware image is being validated. */
    VALIDATING,

    /** Firmware session has been registered and is ready to execute. */
    REGISTERED,

    /** Firmware is currently executing through the scheduler. */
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
