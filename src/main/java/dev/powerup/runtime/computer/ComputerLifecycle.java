package dev.powerup.runtime.computer;

import dev.powerup.runtime.BooleanValue;
import dev.powerup.runtime.FloatValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.vm.VmDiagnostic;
import java.util.Objects;
import java.util.Optional;

public final class ComputerLifecycle {
    private final ComputerRuntime runtime;
    private final ComputerOutputBuffer output = new ComputerOutputBuffer();
    private ComputerLifecycleState state = ComputerLifecycleState.OFF;
    private String diagnostic = "OFF";
    private boolean suspendedForPower;
    private long observedTaskId = -1;
    private int observedDiagnostics;
    private boolean observedResult;

    public ComputerLifecycle(ComputerRuntime runtime) {
        this.runtime = Objects.requireNonNull(runtime, "runtime");
    }

    public ComputerLifecycleState state() {
        return state;
    }

    public String diagnostic() {
        return diagnostic;
    }

    public ComputerOutputBuffer output() {
        return output;
    }

    public ComputerRuntime runtime() {
        return runtime;
    }

    public boolean isActive() {
        return state == ComputerLifecycleState.BOOTING || state == ComputerLifecycleState.RUNNING
                || state == ComputerLifecycleState.WAITING;
    }

    public boolean isExecuting() {
        return state == ComputerLifecycleState.RUNNING
                || state == ComputerLifecycleState.WAITING && !suspendedForPower;
    }

    public boolean activate(boolean hasPower) {
        return activate(hasPower, "");
    }

    public boolean activate(boolean hasPower, String previousState) {
        if (!runtime.activate()) {
            state = ComputerLifecycleState.ERROR;
            diagnostic = "COMPUTER_UNAVAILABLE";
            output.append("ERROR COMPUTER_UNAVAILABLE");
            return false;
        }
        state = hasPower ? ComputerLifecycleState.READY : ComputerLifecycleState.OFF;
        diagnostic = hasPower ? "READY" : "OFF";
        suspendedForPower = false;
        resetObservation();
        if (isActiveStateName(previousState)) {
            output.append("INTERRUPTED_EXECUTION: world reload stopped the previous task; start it explicitly");
        }
        return true;
    }

    public void deactivate() {
        runtime.deactivate();
        state = ComputerLifecycleState.OFF;
        diagnostic = "CHUNK_UNLOADED";
        suspendedForPower = false;
        resetObservation();
        output.append("CHUNK_UNLOADED");
    }

    public void remove() {
        runtime.remove();
        state = ComputerLifecycleState.OFF;
        diagnostic = "REMOVED";
        suspendedForPower = false;
        resetObservation();
        output.append("REMOVED");
    }

    public void shutdown() {
        if (isActive()) {
            runtime.stop();
        }
        state = ComputerLifecycleState.OFF;
        diagnostic = "SHUTDOWN";
        suspendedForPower = false;
        resetObservation();
        output.append("SHUTDOWN");
    }

    public void fail(String code) {
        if (isActive()) {
            runtime.stop();
        }
        state = ComputerLifecycleState.ERROR;
        diagnostic = safeCode(code);
        suspendedForPower = false;
        resetObservation();
        output.append("ERROR " + diagnostic);
    }

    public void programInstalled(boolean hasPower) {
        state = hasPower ? ComputerLifecycleState.READY : ComputerLifecycleState.OFF;
        diagnostic = "PROGRAM_INSTALLED";
        suspendedForPower = false;
        resetObservation();
        output.append("PROGRAM_INSTALLED");
    }

    public ComputerRuntimeResult requestRun(boolean hasPower) {
        if (!available()) {
            return failure("COMPUTER_UNAVAILABLE", "Computer is not loaded");
        }
        if (runtime.programReference().isEmpty()) {
            state = hasPower ? ComputerLifecycleState.READY : ComputerLifecycleState.OFF;
            diagnostic = "NO_PROGRAM";
            return failure("NO_PROGRAM", "No program is installed");
        }
        if (!hasPower) {
            suspendForPower();
            return failure("INSUFFICIENT_ENERGY", "Computer has no energy");
        }
        if (state == ComputerLifecycleState.BOOTING) {
            return failure("BOOT_IN_PROGRESS", "Computer is already booting");
        }
        if ((state == ComputerLifecycleState.RUNNING || state == ComputerLifecycleState.WAITING)
                && !suspendedForPower) {
            return failure("ALREADY_RUNNING", "Program is already active");
        }
        state = ComputerLifecycleState.BOOTING;
        diagnostic = "BOOTING";
        suspendedForPower = false;
        resetObservation();
        output.append("BOOTING");
        return success(ComputerRuntimeResult.Status.STARTED);
    }

    public ComputerRuntimeResult requestRestart(boolean hasPower) {
        if (!available()) {
            return failure("COMPUTER_UNAVAILABLE", "Computer is not loaded");
        }
        if (runtime.programReference().isEmpty()) {
            return failure("NO_PROGRAM", "No program is installed");
        }
        if (!hasPower) {
            suspendForPower();
            return failure("INSUFFICIENT_ENERGY", "Computer has no energy");
        }
        if (state == ComputerLifecycleState.BOOTING) {
            return failure("BOOT_IN_PROGRESS", "Computer is already booting");
        }
        if (isActive()) {
            runtime.stop();
        }
        state = ComputerLifecycleState.BOOTING;
        diagnostic = "RESTARTING";
        suspendedForPower = false;
        resetObservation();
        output.append("RESTARTING");
        return success(ComputerRuntimeResult.Status.STARTED);
    }

    public ComputerRuntimeResult requestStop(boolean hasPower) {
        if (state == ComputerLifecycleState.BOOTING || state == ComputerLifecycleState.WAITING && suspendedForPower) {
            state = hasPower ? ComputerLifecycleState.READY : ComputerLifecycleState.OFF;
            diagnostic = "STOPPED";
            suspendedForPower = false;
            resetObservation();
            output.append("STOPPED");
            return success(ComputerRuntimeResult.Status.STOPPED);
        }
        if (!isActive()) {
            return failure("NOT_RUNNING", "Program is not active");
        }
        runtime.stop();
        state = hasPower ? ComputerLifecycleState.READY : ComputerLifecycleState.OFF;
        diagnostic = "STOPPED";
        suspendedForPower = false;
        resetObservation();
        output.append("STOPPED");
        return success(ComputerRuntimeResult.Status.STOPPED);
    }

    public ComputerRuntimeResult tick(boolean hasPower) {
        if (state == ComputerLifecycleState.READY && !hasPower) {
            state = ComputerLifecycleState.OFF;
            diagnostic = "INSUFFICIENT_ENERGY";
            output.append("INSUFFICIENT_ENERGY");
            return success(ComputerRuntimeResult.Status.NO_OP);
        }
        if (state == ComputerLifecycleState.OFF && hasPower) {
            state = ComputerLifecycleState.READY;
            diagnostic = "READY";
            output.append("READY");
            return success(ComputerRuntimeResult.Status.NO_OP);
        }
        if (state == ComputerLifecycleState.BOOTING) {
            return boot(hasPower);
        }
        if (state == ComputerLifecycleState.WAITING && suspendedForPower) {
            if (!hasPower) {
                return success(ComputerRuntimeResult.Status.NO_OP);
            }
            state = ComputerLifecycleState.READY;
            diagnostic = "POWER_RESTORED";
            suspendedForPower = false;
            output.append("POWER_RESTORED: run or restart required");
            return success(ComputerRuntimeResult.Status.NO_OP);
        }
        if (!isExecuting()) {
            return success(ComputerRuntimeResult.Status.NO_OP);
        }
        if (!hasPower) {
            suspendForPower();
            return failure(ComputerRuntimeResult.Status.STOPPED, "INSUFFICIENT_ENERGY",
                    "Computer suspended because energy is exhausted");
        }
        ComputerRuntimeResult result = runtime.tick(true);
        ComputerRuntimeState runtimeState = runtime.state();
        String runtimeDiagnostic = runtime.diagnostic();
        captureTask();
        if (runtimeState == ComputerRuntimeState.FAULTED) {
            runtime.stop();
            state = ComputerLifecycleState.ERROR;
            diagnostic = safeCode(runtimeDiagnostic);
            output.append("ERROR " + diagnostic);
        } else if (runtimeState == ComputerRuntimeState.STOPPED) {
            runtime.stop();
            state = hasPower ? ComputerLifecycleState.READY : ComputerLifecycleState.OFF;
            diagnostic = safeCode(runtimeDiagnostic);
            output.append("COMPLETED");
        } else if (runtimeState == ComputerRuntimeState.RUNNING) {
            TaskSnapshot task = runtime.lastTask().orElse(null);
            state = task != null && task.status() == TaskStatus.WAITING
                    ? ComputerLifecycleState.WAITING : ComputerLifecycleState.RUNNING;
            diagnostic = state.name();
        } else {
            state = ComputerLifecycleState.ERROR;
            diagnostic = safeCode(runtime.diagnostic());
            output.append("ERROR " + diagnostic);
        }
        return result;
    }

    public void restored(boolean hasPower) {
        if (!hasPower) {
            runtime.stop();
            state = ComputerLifecycleState.WAITING;
            diagnostic = "INSUFFICIENT_ENERGY";
            suspendedForPower = true;
            output.append("INSUFFICIENT_ENERGY");
            return;
        }
        TaskSnapshot task = runtime.lastTask().orElse(null);
        state = task != null && task.status() == TaskStatus.WAITING
                ? ComputerLifecycleState.WAITING : ComputerLifecycleState.RUNNING;
        diagnostic = "RESTORED";
        suspendedForPower = false;
        resetObservation();
        captureTask();
    }

    private ComputerRuntimeResult boot(boolean hasPower) {
        if (!hasPower) {
            suspendForPower();
            return failure(ComputerRuntimeResult.Status.STOPPED, "INSUFFICIENT_ENERGY",
                    "Boot stopped because energy is exhausted");
        }
        ComputerRuntimeResult result = runtime.start(true);
        captureTask();
        if (result.isSuccess()) {
            state = ComputerLifecycleState.RUNNING;
            diagnostic = "RUNNING";
            output.append("RUNNING");
            return result;
        }
        if ("NO_PROGRAM".equals(result.code())) {
            state = ComputerLifecycleState.READY;
        } else {
            runtime.stop();
            state = ComputerLifecycleState.ERROR;
            output.append("ERROR " + safeCode(result.code()));
        }
        diagnostic = safeCode(result.code());
        return result;
    }

    private void suspendForPower() {
        boolean wasActive = isActive();
        if (wasActive) {
            runtime.stop();
        }
        state = wasActive ? ComputerLifecycleState.WAITING : ComputerLifecycleState.OFF;
        diagnostic = "INSUFFICIENT_ENERGY";
        suspendedForPower = wasActive;
        resetObservation();
        output.append(wasActive ? "INSUFFICIENT_ENERGY: execution suspended" : "INSUFFICIENT_ENERGY");
    }

    private boolean available() {
        return !runtime.isRemoved() && runtime.state() != ComputerRuntimeState.UNAVAILABLE
                && runtime.state() != ComputerRuntimeState.REMOVED;
    }

    private void captureTask() {
        TaskSnapshot task = runtime.lastTask().orElse(null);
        if (task == null) {
            return;
        }
        if (observedTaskId != task.taskId()) {
            observedTaskId = task.taskId();
            observedDiagnostics = 0;
            observedResult = false;
        }
        for (int index = observedDiagnostics; index < task.diagnostics().size(); index++) {
            appendDiagnostic(task.diagnostics().get(index));
        }
        observedDiagnostics = task.diagnostics().size();
        if (!observedResult && task.result().isPresent()) {
            observedResult = true;
            Optional<Value> value = task.result().orElseThrow().value();
            if (value.isPresent()) {
                output.append("return=" + format(value.orElseThrow()));
            }
        }
        if (task.status() == TaskStatus.FAILED && task.diagnostics().isEmpty()) {
            output.append("ERROR TASK_FAILED");
        }
    }

    private void appendDiagnostic(VmDiagnostic diagnostic) {
        String code = safeCode(diagnostic.code());
        String message = code.equals("INTERNAL_ERROR") || code.equals("SCHEDULER_FAILURE")
                ? "Internal runtime failure" : diagnostic.message();
        output.append("ERROR " + code + ": " + message
                + " (function=" + diagnostic.functionId() + ", offset=" + diagnostic.offset() + ")");
    }

    private void resetObservation() {
        observedTaskId = -1;
        observedDiagnostics = 0;
        observedResult = false;
    }

    private ComputerRuntimeResult success(ComputerRuntimeResult.Status status) {
        return ComputerRuntimeResult.success(status, runtime.taskId());
    }

    private ComputerRuntimeResult failure(String code, String message) {
        return ComputerRuntimeResult.failure(ComputerRuntimeResult.Status.DENIED, safeCode(code), message,
                runtime.taskId());
    }

    private ComputerRuntimeResult failure(ComputerRuntimeResult.Status status, String code, String message) {
        return ComputerRuntimeResult.failure(status, safeCode(code), message, runtime.taskId());
    }

    private static String safeCode(String code) {
        if (code == null || code.isBlank() || code.length() > 128) {
            return "RUNTIME_ERROR";
        }
        for (int index = 0; index < code.length(); index++) {
            char character = code.charAt(index);
            if (!Character.isLetterOrDigit(character) && character != '_' && character != '-' && character != '.') {
                return "RUNTIME_ERROR";
            }
        }
        return code;
    }

    private static boolean isActiveStateName(String value) {
        return "BOOTING".equals(value) || "RUNNING".equals(value) || "WAITING".equals(value);
    }

    private static String format(Value value) {
        if (value instanceof StringValue string) {
            return string.value();
        }
        if (value instanceof IntValue integer) {
            return Long.toString(integer.value());
        }
        if (value instanceof BooleanValue bool) {
            return Boolean.toString(bool.value());
        }
        if (value instanceof FloatValue floating) {
            return Double.toString(floating.value());
        }
        if (value instanceof NoneValue) {
            return "none";
        }
        return value.kind().name();
    }
}
