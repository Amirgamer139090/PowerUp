package dev.powerup.runtime.robot;

import dev.powerup.runtime.computer.ComputerHardwareProfile;
import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.computer.ComputerRuntime;
import dev.powerup.runtime.computer.ComputerRuntimeResult;
import dev.powerup.runtime.computer.ComputerRuntimeState;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.vm.VmCheckpointProfile;
import dev.powerup.runtime.vm.VmOutput;
import java.util.Objects;
import java.util.Optional;

public final class RobotProgramController {
    private final RobotHardware hardware;
    private final RobotHardwareDeviceAdapter adapter;
    private final ComputerRuntime runtime;
    private RobotProgramAssignment assignment;
    private RobotExecutionState state = RobotExecutionState.UNASSIGNED;
    private String diagnostic = "UNASSIGNED";
    private long installedFingerprint = Long.MIN_VALUE;
    private boolean removed;

    public RobotProgramController(RobotHardware hardware, RobotHardwareDeviceAdapter adapter, VmOutput output) {
        this.hardware = Objects.requireNonNull(hardware, "hardware");
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        var profile = RobotHardwareProfile.from(hardware, adapter.metadata().supportedCapabilities());
        this.runtime = new ComputerRuntime(DeviceId.of(hardware.id()), profile, adapter, output);
        this.runtime.activate();
        this.adapter.setProgramController(this);
    }

    public RobotProgramResult assign(RobotProgramAssignment newAssignment) {
        Objects.requireNonNull(newAssignment, "newAssignment");
        if (removed || !hardware.isOperational()) {
            return RobotProgramResult.fail("ROBOT_UNAVAILABLE");
        }
        try {
            newAssignment.requireCapabilities(adapter.metadata().supportedCapabilities());
        } catch (RuntimeException error) {
            return RobotProgramResult.fail("CAPABILITY_REQUIRED", error.getMessage());
        }
        if (state == RobotExecutionState.RUNNING || state == RobotExecutionState.PAUSED) {
            runtime.stop();
        }
        assignment = newAssignment;
        installedFingerprint = Long.MIN_VALUE;
        state = RobotExecutionState.STOPPED;
        diagnostic = "PROGRAM_ASSIGNED";
        return RobotProgramResult.ok("PROGRAM_ASSIGNED");
    }

    public RobotProgramResult start() {
        if (removed || state == RobotExecutionState.UNAVAILABLE || state == RobotExecutionState.REMOVED) {
            return RobotProgramResult.fail("ROBOT_UNAVAILABLE");
        }
        if (assignment == null) {
            return RobotProgramResult.fail("NO_PROGRAM");
        }
        if (!hardware.isOperational()) {
            return RobotProgramResult.fail("ROBOT_NOT_OPERATIONAL");
        }
        if (state == RobotExecutionState.PAUSED) {
            return resume();
        }
        if (state == RobotExecutionState.RUNNING) {
            return RobotProgramResult.fail("ALREADY_RUNNING");
        }
        if (hardware.energy().stored() <= 0) {
            return RobotProgramResult.fail("INSUFFICIENT_ENERGY");
        }
        try {
            if (installedFingerprint != assignment.fingerprint() || runtime.programReference().isEmpty()) {
                runtime.installProgram(assignment.reference(), assignment.module());
                installedFingerprint = assignment.fingerprint();
            }
            if (!runtime.activate()) {
                state = RobotExecutionState.UNAVAILABLE;
                diagnostic = "ROBOT_UNAVAILABLE";
                return RobotProgramResult.fail("ROBOT_UNAVAILABLE");
            }
            ComputerRuntimeResult result = runtime.start(true);
            if (!result.isSuccess()) {
                state = runtime.state() == ComputerRuntimeState.FAULTED ? RobotExecutionState.FAILED
                        : RobotExecutionState.STOPPED;
                diagnostic = result.code();
                return RobotProgramResult.fail(result.code(), result.message());
            }
            state = RobotExecutionState.RUNNING;
            diagnostic = "RUNNING";
            return RobotProgramResult.ok("RUNNING");
        } catch (RuntimeException error) {
            state = RobotExecutionState.FAILED;
            diagnostic = "PROGRAM_START_FAILED";
            return RobotProgramResult.fail("PROGRAM_START_FAILED");
        }
    }

    public RobotProgramResult tick() {
        if (state != RobotExecutionState.RUNNING) {
            return RobotProgramResult.ok(state.name());
        }
        if (hardware.energy().extract(1) != 1) {
            runtime.stop();
            state = RobotExecutionState.STOPPED;
            diagnostic = "INSUFFICIENT_ENERGY";
            return RobotProgramResult.fail("INSUFFICIENT_ENERGY");
        }
        try {
            ComputerRuntimeResult result = runtime.tick(true);
            if (runtime.isPaused()) {
                state = RobotExecutionState.PAUSED;
                diagnostic = "PAUSED";
                return RobotProgramResult.ok("PAUSED");
            }
            state = switch (runtime.state()) {
                case RUNNING -> RobotExecutionState.RUNNING;
                case STOPPED -> RobotExecutionState.STOPPED;
                case FAULTED -> RobotExecutionState.FAILED;
                case UNAVAILABLE -> RobotExecutionState.UNAVAILABLE;
                case REMOVED -> RobotExecutionState.REMOVED;
            };
            diagnostic = runtime.diagnostic();
            if (!result.isSuccess()) {
                return RobotProgramResult.fail(result.code(), result.message());
            }
            return RobotProgramResult.ok(state.name());
        } catch (RuntimeException error) {
            runtime.stop();
            state = RobotExecutionState.FAILED;
            diagnostic = "ROBOT_RUNTIME_FAILURE";
            return RobotProgramResult.fail("ROBOT_RUNTIME_FAILURE");
        }
    }

    public RobotProgramResult stop() {
        if (removed) {
            return RobotProgramResult.fail("ROBOT_REMOVED");
        }
        runtime.stop();
        state = assignment == null ? RobotExecutionState.UNASSIGNED : RobotExecutionState.STOPPED;
        diagnostic = "STOPPED";
        return RobotProgramResult.ok("STOPPED");
    }

    public RobotProgramResult pause() {
        if (state != RobotExecutionState.RUNNING) {
            return RobotProgramResult.fail("NOT_RUNNING");
        }
        ComputerRuntimeResult result = runtime.pause();
        if (!result.isSuccess()) {
            return RobotProgramResult.fail(result.code(), result.message());
        }
        state = RobotExecutionState.PAUSED;
        diagnostic = "PAUSED";
        return RobotProgramResult.ok("PAUSED");
    }

    public RobotProgramResult resume() {
        if (state != RobotExecutionState.PAUSED) {
            return RobotProgramResult.fail("NOT_PAUSED");
        }
        if (hardware.energy().stored() <= 0) {
            state = RobotExecutionState.STOPPED;
            diagnostic = "INSUFFICIENT_ENERGY";
            return RobotProgramResult.fail("INSUFFICIENT_ENERGY");
        }
        ComputerRuntimeResult result = runtime.resume();
        if (!result.isSuccess()) {
            return RobotProgramResult.fail(result.code(), result.message());
        }
        state = RobotExecutionState.RUNNING;
        diagnostic = "RUNNING";
        return RobotProgramResult.ok("RUNNING");
    }

    public void activate() {
        if (removed) {
            return;
        }
        if (runtime.activate()) {
            state = assignment == null ? RobotExecutionState.UNASSIGNED : RobotExecutionState.STOPPED;
            diagnostic = "READY";
        } else {
            state = RobotExecutionState.UNAVAILABLE;
            diagnostic = "ROBOT_UNAVAILABLE";
        }
    }

    public void deactivate() {
        if (removed) {
            return;
        }
        runtime.deactivate();
        state = RobotExecutionState.UNAVAILABLE;
        diagnostic = "CHUNK_UNLOADED";
    }

    public void remove() {
        if (removed) {
            return;
        }
        runtime.remove();
        removed = true;
        state = RobotExecutionState.REMOVED;
        diagnostic = "REMOVED";
    }

    public Optional<RobotProgramAssignment> assignment() {
        return Optional.ofNullable(assignment);
    }

    public RobotExecutionState state() {
        return state;
    }

    public String diagnostic() {
        return diagnostic;
    }

    public RobotHardware hardware() {
        return hardware;
    }

    public RobotHardwareDeviceAdapter adapter() {
        return adapter;
    }

    public ComputerRuntime runtime() {
        return runtime;
    }

    public Optional<TaskSnapshot> lastTask() {
        return runtime.lastTask();
    }

    /**
     * Captures the live execution state of a running or paused program so it can
     * be restored into another controller after a physical robot relocation.
     * Returns empty when there is no checkpointable execution or the runtime
     * cannot produce a bounded checkpoint; callers must then abort the
     * relocation rather than silently losing execution.
     */
    public Optional<byte[]> checkpointExecution(VmCheckpointProfile profile) {
        if (removed || (state != RobotExecutionState.RUNNING && state != RobotExecutionState.PAUSED)) {
            return Optional.empty();
        }
        try {
            var checkpoint = runtime.checkpoint(profile);
            if (checkpoint.isSuccess()) {
                return Optional.of(checkpoint.bytesOrThrow());
            }
            diagnostic = "CHECKPOINT_FAILED:" + checkpoint.errors().stream().map(error -> error.code())
                    .reduce((left, right) -> left + "," + right).orElse("UNKNOWN");
            return Optional.empty();
        } catch (RuntimeException error) {
            diagnostic = "CHECKPOINT_FAILED:EXCEPTION";
            return Optional.empty();
        }
    }

    /**
     * Restores a checkpoint captured by {@link #checkpointExecution} into this
     * controller's runtime. The assigned program is installed first; a paused
     * execution is restored in the paused state. Returns false when the restore
     * is rejected, leaving the controller stopped so callers can degrade safely.
     */
    public boolean restoreExecution(byte[] record, boolean wasPaused,
                                    VmCheckpointProfile profile) {
        if (removed || assignment == null || record == null || record.length == 0) {
            return false;
        }
        try {
            var executionProfile = RobotHardwareProfile.from(hardware, adapter.metadata().supportedCapabilities());
            runtime.installProgram(assignment.reference(), assignment.module());
            installedFingerprint = assignment.fingerprint();
            var restored = runtime.restore(record, assignment.module(), executionProfile.toVmExecutionProfile(), profile);
            if (!restored.isSuccess()) {
                diagnostic = "RESTORE_FAILED:" + restored.errors().stream().map(error -> error.code())
                        .reduce((left, right) -> left + "," + right).orElse("UNKNOWN");
                return false;
            }
            if (wasPaused) {
                if (!runtime.pause().isSuccess()) {
                    return false;
                }
                state = RobotExecutionState.PAUSED;
                diagnostic = "PAUSED";
            } else {
                state = RobotExecutionState.RUNNING;
                diagnostic = "RUNNING";
            }
            return true;
        } catch (RuntimeException error) {
            return false;
        }
    }

    public void markExecutionInterrupted() {
        stop();
        diagnostic = "INTERRUPTED_EXECUTION";
    }

    public boolean isRunning() {
        return state == RobotExecutionState.RUNNING;
    }

    public boolean isPaused() {
        return state == RobotExecutionState.PAUSED;
    }
}
