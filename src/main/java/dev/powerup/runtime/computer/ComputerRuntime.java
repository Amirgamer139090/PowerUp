package dev.powerup.runtime.computer;

import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.CapabilityProfile;
import dev.powerup.runtime.device.DeviceAdapter;
import dev.powerup.runtime.device.DeviceBindingRegistry;
import dev.powerup.runtime.device.DeviceCheckpointManager;
import dev.powerup.runtime.device.DeviceCheckpointResult;
import dev.powerup.runtime.device.DeviceError;
import dev.powerup.runtime.device.DeviceExecutionContext;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceRegistry;
import dev.powerup.runtime.device.DeviceRestoreResult;
import dev.powerup.runtime.device.DeviceState;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.SchedulerCycleResult;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.vm.VmCheckpointProfile;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmOutput;
import dev.powerup.runtime.vm.VmModuleLoader;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class ComputerRuntime {
    private final DeviceId deviceId;
    private final RuntimeHardwareProfile profile;
    private final ComputerHardwareProfile hardware;
    private VmOutput output;
    private final DeviceRegistry devices;
    private final DeviceBindingRegistry bindings;
    private final DeviceCheckpointManager checkpointManager;
    private final VmModuleLoader moduleLoader;
    private final Map<Long, DeviceExecutionContext> contexts = new LinkedHashMap<>();
    private Scheduler scheduler;
    private ComputerProgramReference programReference;
    private PbcModule installedModule;
    private ComputerRuntimeState state = ComputerRuntimeState.STOPPED;
    private long taskId = -1;
    private final Map<Long, ComputerProgramReference> taskPrograms = new HashMap<>();
    private final Map<Long, PbcModule> taskModules = new HashMap<>();
    private String diagnostic = "STOPPED";
    private boolean removed;
    private boolean paused;
    private SchedulerCycleResult lastCycle;
    private TaskSnapshot lastTask;

    public ComputerRuntime(DeviceId deviceId, ComputerHardwareProfile hardware, DeviceAdapter adapter) {
        this(deviceId, hardware, adapter, null);
    }

    public ComputerRuntime(DeviceId deviceId, ComputerHardwareProfile hardware, DeviceAdapter adapter,
                           VmOutput output) {
        this(deviceId, (RuntimeHardwareProfile) hardware, adapter, output, hardware, null);
    }

    public ComputerRuntime(DeviceId deviceId, ComputerHardwareProfile hardware, DeviceAdapter adapter,
                           VmOutput output, VmModuleLoader moduleLoader) {
        this(deviceId, (RuntimeHardwareProfile) hardware, adapter, output, hardware, moduleLoader);
    }

    public ComputerRuntime(DeviceId deviceId, RuntimeHardwareProfile profile, DeviceAdapter adapter,
                           VmOutput output) {
        this(deviceId, profile, adapter, output, null, null);
    }

    public ComputerRuntime(DeviceId deviceId, RuntimeHardwareProfile profile, DeviceAdapter adapter,
                           VmOutput output, VmModuleLoader moduleLoader) {
        this(deviceId, profile, adapter, output, null, moduleLoader);
    }

    private ComputerRuntime(DeviceId deviceId, RuntimeHardwareProfile profile, DeviceAdapter adapter,
                            VmOutput output, ComputerHardwareProfile hardware, VmModuleLoader moduleLoader) {
        this.deviceId = Objects.requireNonNull(deviceId, "deviceId");
        this.profile = Objects.requireNonNull(profile, "profile");
        this.hardware = hardware;
        this.output = output;
        this.moduleLoader = moduleLoader;
        Objects.requireNonNull(adapter, "adapter");
        if (!adapter.metadata().id().equals(deviceId)) {
            throw new IllegalArgumentException("Computer adapter identity does not match");
        }
        this.devices = new DeviceRegistry();
        this.bindings = DeviceBindingRegistry.standard();
        this.checkpointManager = new DeviceCheckpointManager(devices, bindings);
        this.devices.register(adapter);
    }

    public void setOutput(VmOutput output) {
        this.output = output;
    }

    private boolean writeOutput(String line) {
        VmOutput current = output;
        return current != null && current.write(line);
    }

    public boolean activate() {
        if (removed || state == ComputerRuntimeState.FAULTED
                || devices.metadata(deviceId).orElseThrow().state() == DeviceState.REMOVED) {
            return false;
        }
        devices.setState(deviceId, DeviceState.AVAILABLE);
        if (state == ComputerRuntimeState.UNAVAILABLE) {
            state = ComputerRuntimeState.STOPPED;
        }
        diagnostic = "READY";
        return true;
    }

    public void deactivate() {
        if (removed) {
            return;
        }
        suspendExecution();
        clearAttachedDevices();
        devices.setState(deviceId, DeviceState.UNAVAILABLE);
        if (state != ComputerRuntimeState.FAULTED) {
            state = ComputerRuntimeState.UNAVAILABLE;
        }
        diagnostic = "CHUNK_UNLOADED";
    }

    public void remove() {
        if (removed) {
            return;
        }
        suspendExecution();
        clearAttachedDevices();
        devices.remove(deviceId);
        removed = true;
        state = ComputerRuntimeState.REMOVED;
        diagnostic = "REMOVED";
    }

    public void installProgram(ComputerProgramReference reference, PbcModule module) {
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(module, "module");
        if (removed) {
            throw new IllegalStateException("Computer has been removed");
        }
        suspendExecution();
        this.programReference = reference;
        this.installedModule = module;
        if (state != ComputerRuntimeState.UNAVAILABLE) {
            state = ComputerRuntimeState.STOPPED;
        }
        diagnostic = "PROGRAM_INSTALLED";
    }

    public ComputerRuntimeResult start(boolean hasPower) {
        if (removed) {
            return failure(ComputerRuntimeResult.Status.DENIED, "COMPUTER_REMOVED", "Computer has been removed");
        }
        if (state == ComputerRuntimeState.UNAVAILABLE) {
            return failure(ComputerRuntimeResult.Status.DENIED, "COMPUTER_UNAVAILABLE", "Computer is not loaded");
        }
        if (state == ComputerRuntimeState.RUNNING) {
            return ComputerRuntimeResult.success(ComputerRuntimeResult.Status.RUNNING, taskId);
        }
        if (programReference == null || installedModule == null) {
            return failure(ComputerRuntimeResult.Status.DENIED, "NO_PROGRAM", "No program is installed");
        }
        if (!hasPower) {
            return failure(ComputerRuntimeResult.Status.DENIED, "INSUFFICIENT_ENERGY", "Computer has no energy");
        }
        if (state == ComputerRuntimeState.FAULTED) {
            suspendExecution();
            state = ComputerRuntimeState.STOPPED;
        }
        ComputerProgramReference reference = programReference;
        PbcModule module = installedModule;
        try {
            Scheduler created = new Scheduler(profile.toSchedulerProfile(), this::writeOutput, moduleLoader);
            TaskSnapshot task = registerTask(created, reference, module);
            scheduler = created;
            contexts.clear();
            taskPrograms.clear();
            taskModules.clear();
            taskPrograms.put(task.taskId(), reference);
            taskModules.put(task.taskId(), module);
            taskId = task.taskId();
            lastTask = task;
            lastCycle = null;
            if (task.status() != TaskStatus.READY) {
                state = ComputerRuntimeState.FAULTED;
                diagnostic = firstDiagnostic(task);
                return failure(ComputerRuntimeResult.Status.FAULTED, diagnostic, "Program could not be started");
            }
            state = ComputerRuntimeState.RUNNING;
            diagnostic = "RUNNING";
            return ComputerRuntimeResult.success(ComputerRuntimeResult.Status.STARTED, taskId);
        } catch (RuntimeException error) {
            state = ComputerRuntimeState.FAULTED;
            diagnostic = "SCHEDULER_FAILURE";
            return failure(ComputerRuntimeResult.Status.FAULTED, diagnostic, "Scheduler could not start the program");
        }
    }

    public ComputerRuntimeResult startProgram(ComputerProgramReference reference, PbcModule module,
                                               boolean hasPower) {
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(module, "module");
        if (removed) {
            return failure(ComputerRuntimeResult.Status.DENIED, "COMPUTER_REMOVED", "Computer has been removed");
        }
        if (state == ComputerRuntimeState.UNAVAILABLE) {
            return failure(ComputerRuntimeResult.Status.DENIED, "COMPUTER_UNAVAILABLE", "Computer is not loaded");
        }
        if (!hasPower) {
            return failure(ComputerRuntimeResult.Status.DENIED, "INSUFFICIENT_ENERGY", "Computer has no energy");
        }
        if (state == ComputerRuntimeState.FAULTED) {
            suspendExecution();
            state = ComputerRuntimeState.STOPPED;
        }
        if (scheduler != null && scheduler.tasks().stream().allMatch(task -> isTerminal(task.status()))) {
            suspendExecution();
            state = ComputerRuntimeState.STOPPED;
        }
        if (scheduler != null && scheduler.tasks().stream().anyMatch(task -> {
            ComputerProgramReference active = taskPrograms.get(task.taskId());
            return active != null && !isTerminal(task.status()) && active.programId().equals(reference.programId());
        })) {
            return failure(ComputerRuntimeResult.Status.DENIED, "DUPLICATE_PROGRAM",
                    "Program is already active on this computer");
        }
        boolean createdScheduler = scheduler == null;
        ComputerRuntimeState previousState = state;
        try {
            Scheduler target = createdScheduler
                    ? new Scheduler(profile.toSchedulerProfile(), this::writeOutput, moduleLoader) : scheduler;
            TaskSnapshot task = registerTask(target, reference, module);
            if (createdScheduler) {
                scheduler = target;
                contexts.clear();
            }
            taskPrograms.put(task.taskId(), reference);
            taskModules.put(task.taskId(), module);
            if (taskId <= 0 || isTerminal(target.task(taskId).status())) {
                taskId = task.taskId();
                programReference = reference;
                installedModule = module;
            }
            lastTask = task;
            if (task.status() != TaskStatus.READY) {
                if (createdScheduler) {
                    state = ComputerRuntimeState.FAULTED;
                    diagnostic = firstDiagnostic(task);
                    return failure(ComputerRuntimeResult.Status.FAULTED, diagnostic, "Program could not be started");
                }
                return ComputerRuntimeResult.failure(ComputerRuntimeResult.Status.DENIED, "PROGRAM_START_FAILED",
                        "Additional program could not be started", task.taskId());
            }
            state = ComputerRuntimeState.RUNNING;
            diagnostic = "RUNNING";
            return ComputerRuntimeResult.success(ComputerRuntimeResult.Status.STARTED, task.taskId());
        } catch (RuntimeException error) {
            if (!createdScheduler) {
                state = previousState;
                diagnostic = "PROGRAM_START_FAILED";
                return failure(ComputerRuntimeResult.Status.DENIED, "SCHEDULER_FAILURE",
                        "Scheduler could not start the additional program");
            }
            state = ComputerRuntimeState.FAULTED;
            diagnostic = "SCHEDULER_FAILURE";
            return failure(ComputerRuntimeResult.Status.FAULTED, diagnostic, "Scheduler could not start the program");
        }
    }

    public ComputerRuntimeResult stop() {
        if (removed) {
            return failure(ComputerRuntimeResult.Status.DENIED, "COMPUTER_REMOVED", "Computer has been removed");
        }
        long stoppedTask = taskId;
        if (scheduler != null && taskId > 0) {
            try {
                scheduler.cancel(taskId);
            } catch (RuntimeException ignored) {
            }
        }
        suspendExecution();
        state = ComputerRuntimeState.STOPPED;
        diagnostic = "STOPPED";
        return ComputerRuntimeResult.success(ComputerRuntimeResult.Status.STOPPED, stoppedTask);
    }

    public ComputerRuntimeResult pause() {
        if (removed) {
            return failure(ComputerRuntimeResult.Status.DENIED, "COMPUTER_REMOVED", "Computer has been removed");
        }
        if (state != ComputerRuntimeState.RUNNING) {
            return failure(ComputerRuntimeResult.Status.DENIED, "NOT_RUNNING", "Computer program is not running");
        }
        if (!paused) {
            paused = true;
            diagnostic = "PAUSED";
        }
        return ComputerRuntimeResult.success(ComputerRuntimeResult.Status.NO_OP, taskId);
    }

    public ComputerRuntimeResult resume() {
        if (removed) {
            return failure(ComputerRuntimeResult.Status.DENIED, "COMPUTER_REMOVED", "Computer has been removed");
        }
        if (state != ComputerRuntimeState.RUNNING) {
            return failure(ComputerRuntimeResult.Status.DENIED, "NOT_RUNNING", "Computer program is not paused");
        }
        if (paused) {
            paused = false;
            diagnostic = "RUNNING";
        }
        return ComputerRuntimeResult.success(ComputerRuntimeResult.Status.NO_OP, taskId);
    }

    public boolean isPaused() {
        return paused;
    }

    public ComputerRuntimeResult tick(boolean hasPower) {
        return tick(hasPower, Long.MAX_VALUE);
    }

    public ComputerRuntimeResult tick(boolean hasPower, long maximumInstructions) {
        if (paused) {
            return ComputerRuntimeResult.success(ComputerRuntimeResult.Status.NO_OP, taskId);
        }
        if (state != ComputerRuntimeState.RUNNING) {
            return ComputerRuntimeResult.success(ComputerRuntimeResult.Status.NO_OP, taskId);
        }
        if (!hasPower) {
            long stoppedTask = taskId;
            stop();
            diagnostic = "INSUFFICIENT_ENERGY";
            return ComputerRuntimeResult.failure(ComputerRuntimeResult.Status.STOPPED, "INSUFFICIENT_ENERGY",
                    "Computer stopped because energy is exhausted", stoppedTask);
        }
        if (scheduler == null || devices.metadata(deviceId).orElseThrow().state() != DeviceState.AVAILABLE
                || devices.adapter(deviceId).isEmpty()) {
            suspendExecution();
            state = ComputerRuntimeState.UNAVAILABLE;
            diagnostic = "DEVICE_UNAVAILABLE";
            return failure(ComputerRuntimeResult.Status.DENIED, diagnostic, "Computer device is unavailable");
        }
        try {
            lastCycle = scheduler.advanceCycle(maximumInstructions);
            cleanupTerminalTasks();
            if (scheduler == null) {
                state = ComputerRuntimeState.STOPPED;
                return ComputerRuntimeResult.success(ComputerRuntimeResult.Status.STOPPED, taskId);
            }
            TaskSnapshot primary = scheduler.task(taskId);
            lastTask = primary;
            if (!isTerminal(primary.status())) {
                return ComputerRuntimeResult.success(ComputerRuntimeResult.Status.RUNNING, taskId);
            }
            Optional<TaskSnapshot> active = scheduler.tasks().stream()
                    .filter(task -> !isTerminal(task.status())).findFirst();
            if (active.isPresent()) {
                TaskSnapshot next = active.get();
                taskId = next.taskId();
                programReference = taskPrograms.get(taskId);
                installedModule = taskModules.get(taskId);
                lastTask = next;
                state = ComputerRuntimeState.RUNNING;
                diagnostic = "RUNNING";
                return ComputerRuntimeResult.success(ComputerRuntimeResult.Status.RUNNING, taskId);
            }
            Optional<TaskSnapshot> failed = scheduler.tasks().stream()
                    .filter(task -> task.status() == TaskStatus.FAILED || task.status() == TaskStatus.CANCELLED)
                    .findFirst();
            if (failed.isPresent()) {
                state = ComputerRuntimeState.FAULTED;
                diagnostic = firstDiagnostic(failed.orElseThrow());
                return failure(ComputerRuntimeResult.Status.FAULTED, diagnostic, "Program task failed");
            }
            if (primary.status() == TaskStatus.COMPLETED) {
                state = ComputerRuntimeState.STOPPED;
                diagnostic = "COMPLETED";
                return ComputerRuntimeResult.success(ComputerRuntimeResult.Status.STOPPED, taskId);
            }
            state = ComputerRuntimeState.FAULTED;
            diagnostic = firstDiagnostic(primary);
            return failure(ComputerRuntimeResult.Status.FAULTED, diagnostic, "Program task failed");
        } catch (RuntimeException error) {
            state = ComputerRuntimeState.FAULTED;
            diagnostic = "SCHEDULER_FAILURE";
            return failure(ComputerRuntimeResult.Status.FAULTED, diagnostic, "Scheduler cycle failed");
        }
    }

    public DeviceExecutionContext deviceContext(long requestedTaskId) {
        if (scheduler == null || requestedTaskId <= 0) {
            throw new IllegalStateException("Computer task is not active");
        }
        TaskSnapshot requested = scheduler.task(requestedTaskId);
        ComputerProgramReference reference = taskPrograms.get(requestedTaskId);
        if (reference == null || isTerminal(requested.status())) {
            throw new IllegalStateException("Computer task is not active");
        }
        return contexts.computeIfAbsent(requestedTaskId, id -> new DeviceExecutionContext(scheduler, id,
                reference.programId(), deviceId, CapabilityProfile.of(profile.supportedCapabilities().toArray(Capability[]::new)),
                devices, bindings, profile.toDeviceQuota()));
    }

    public long memoryUsageBytes() {
        return scheduler == null ? 0L : scheduler.memoryUsageBytes();
    }

    public RuntimeHardwareProfile runtimeHardwareProfile() {
        return profile;
    }

    public int activeTaskCount() {
        if (scheduler == null) {
            return 0;
        }
        return (int) scheduler.tasks().stream().filter(task -> !isTerminal(task.status())).count();
    }

    public DeviceCheckpointResult checkpoint(VmCheckpointProfile profile) {
        Objects.requireNonNull(profile, "profile");
        if (scheduler == null || taskId <= 0) {
            return DeviceCheckpointResult.failure(List.of(new DeviceError("CHECKPOINT_NOT_AVAILABLE",
                    "Computer has no checkpointable task", false)));
        }
        try {
            return checkpointManager.checkpoint(deviceContext(taskId), profile);
        } catch (RuntimeException error) {
            return DeviceCheckpointResult.failure(List.of(new DeviceError("CHECKPOINT_INVALID",
                    "Computer checkpoint could not be created", false)));
        }
    }

    public DeviceRestoreResult restore(byte[] record, PbcModule module, VmExecutionProfile vmProfile,
                                       VmCheckpointProfile checkpointProfile) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(module, "module");
        Objects.requireNonNull(vmProfile, "vmProfile");
        Objects.requireNonNull(checkpointProfile, "checkpointProfile");
        if (removed || state == ComputerRuntimeState.UNAVAILABLE || programReference == null) {
            return DeviceRestoreResult.failure(List.of(new DeviceError("CHECKPOINT_RESTORE_REJECTED",
                    "Computer cannot restore a task in its current state", false)));
        }
        try {
            Scheduler candidate = new Scheduler(profile.toSchedulerProfile(), this::writeOutput, moduleLoader);
            DeviceRestoreResult restored = checkpointManager.restore(record, candidate, module, vmProfile,
                    checkpointProfile, programReference.programId(),
                    CapabilityProfile.of(profile.supportedCapabilities().toArray(Capability[]::new)), profile.toDeviceQuota());
            if (restored.isSuccess()) {
                suspendExecution();
                scheduler = candidate;
                DeviceExecutionContext context = restored.contextOrThrow();
                taskId = context.schedulerTaskId();
                contexts.clear();
                contexts.put(taskId, context);
                taskPrograms.clear();
                taskModules.clear();
                taskPrograms.put(taskId, programReference);
                taskModules.put(taskId, installedModule);
                lastTask = candidate.task(taskId);
                state = ComputerRuntimeState.RUNNING;
                diagnostic = "RESTORED";
                paused = false;
                lastCycle = null;
            }
            return restored;
        } catch (RuntimeException error) {
            return DeviceRestoreResult.failure(List.of(new DeviceError("CHECKPOINT_RESTORE_FAILED",
                    "Computer checkpoint could not be restored", false)));
        }
    }

    public DeviceId deviceId() {
        return deviceId;
    }

    public ComputerHardwareProfile hardware() {
        return hardware;
    }

    public ComputerRuntimeState state() {
        return state;
    }

    public String diagnostic() {
        return diagnostic;
    }

    public long taskId() {
        return taskId;
    }

    public Optional<ComputerProgramReference> programReference() {
        return Optional.ofNullable(programReference);
    }

    public Optional<PbcModule> installedModule() {
        return Optional.ofNullable(installedModule);
    }

    public Optional<Scheduler> scheduler() {
        return Optional.ofNullable(scheduler);
    }

    public Map<ComputerProgramReference, PbcModule> activePrograms() {
        Map<ComputerProgramReference, PbcModule> result = new LinkedHashMap<>();
        if (scheduler == null) {
            return result;
        }
        for (TaskSnapshot task : scheduler.tasks()) {
            if (!isTerminal(task.status())) {
                ComputerProgramReference reference = taskPrograms.get(task.taskId());
                PbcModule module = taskModules.get(task.taskId());
                if (reference != null && module != null) {
                    result.put(reference, module);
                }
            }
        }
        return result;
    }

    public Optional<SchedulerCycleResult> lastCycle() {
        return Optional.ofNullable(lastCycle);
    }

    public Optional<TaskSnapshot> lastTask() {
        return Optional.ofNullable(lastTask);
    }

    public boolean registerAttachedDevice(DeviceAdapter adapter) {
        Objects.requireNonNull(adapter, "adapter");
        if (removed) {
            return false;
        }
        try {
            devices.register(adapter);
        } catch (RuntimeException error) {
            return false;
        }
        try {
            devices.assign(deviceId, adapter.metadata().id());
            return true;
        } catch (RuntimeException error) {
            devices.detach(adapter.metadata().id());
            return false;
        }
    }

    public void unregisterAttachedDevice(DeviceId id) {
        Objects.requireNonNull(id, "id");
        if (devices.isAssigned(deviceId, id)) {
            devices.unassign(deviceId, id);
            devices.detach(id);
        }
    }

    public void clearAttachedDevices() {
        devices.detachAssigned(deviceId);
    }

    public DeviceRegistry deviceRegistry() {
        return devices;
    }

    public boolean isRemoved() {
        return removed;
    }

    private void suspendExecution() {
        if (scheduler != null) {
            for (TaskSnapshot task : scheduler.tasks()) {
                if (!isTerminal(task.status())) {
                    try {
                        scheduler.cancel(task.taskId());
                    } catch (RuntimeException ignored) {
                    }
                }
            }
        }
        scheduler = null;
        taskId = -1;
        paused = false;
        closeContexts();
        taskPrograms.clear();
        taskModules.clear();
        lastCycle = null;
        lastTask = null;
        if (state == ComputerRuntimeState.RUNNING) {
            state = ComputerRuntimeState.STOPPED;
        }
    }

    private TaskSnapshot registerTask(Scheduler target, ComputerProgramReference reference, PbcModule module) {
        String entrypoint = ComputerProgramReference.MODULE_ENTRYPOINT.equals(reference.entrypoint())
                ? null : reference.entrypoint();
        java.util.List<dev.powerup.runtime.Value> arguments = entrypoint == null ? null : List.of();
        return target.register(module, profile.toVmExecutionProfile(), entrypoint, arguments,
                taskId -> new dev.powerup.runtime.device.DeviceVmBridge(contextFor(target, taskId, reference)));
    }

    private DeviceExecutionContext contextFor(Scheduler target, long requestedTaskId,
                                               ComputerProgramReference reference) {
        return contexts.computeIfAbsent(requestedTaskId, id -> new DeviceExecutionContext(target, id,
                reference.programId(), deviceId, CapabilityProfile.of(profile.supportedCapabilities().toArray(Capability[]::new)),
                devices, bindings, profile.toDeviceQuota()));
    }

    private void cleanupTerminalTasks() {
        if (scheduler == null) {
            return;
        }
        for (TaskSnapshot task : scheduler.tasks()) {
            if (isTerminal(task.status())) {
                DeviceExecutionContext context = contexts.remove(task.taskId());
                if (context != null) {
                    context.close();
                }
            }
        }
    }

    private void closeContexts() {
        for (DeviceExecutionContext context : contexts.values()) {
            context.close();
        }
        contexts.clear();
    }

    private ComputerRuntimeResult failure(ComputerRuntimeResult.Status status, String code, String message) {
        return ComputerRuntimeResult.failure(status, code, message, taskId);
    }

    private static String firstDiagnostic(TaskSnapshot task) {
        return task.diagnostics().isEmpty() ? "TASK_FAILED" : task.diagnostics().get(0).code();
    }

    private static boolean isTerminal(TaskStatus status) {
        return status == TaskStatus.COMPLETED || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED;
    }
}
