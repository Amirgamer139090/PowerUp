package dev.powerup.runtime.scheduler;

import dev.powerup.runtime.Value;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.vm.NativeRegistries;
import dev.powerup.runtime.vm.VmCheckpointProfile;
import dev.powerup.runtime.vm.VmCheckpointResult;
import dev.powerup.runtime.vm.VmDiagnostic;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmExecutionResult;
import dev.powerup.runtime.vm.VmExecutionSession;
import dev.powerup.runtime.vm.VmExecutionSlice;
import dev.powerup.runtime.vm.VmExecutionStatus;
import dev.powerup.runtime.vm.VmOutput;
import dev.powerup.runtime.vm.VmModuleLoader;
import dev.powerup.runtime.vm.VmSessionCreationResult;
import dev.powerup.runtime.vm.VirtualMachine;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

public final class Scheduler {
    private static final long TASK_METADATA_BYTES = 128;

    private final SchedulerProfile profile;
    private final VmOutput output;
    private final VmModuleLoader moduleLoader;
    private final LinkedHashMap<Long, Task> tasks = new LinkedHashMap<>();
    private final ArrayDeque<Long> readyQueue = new ArrayDeque<>();
    private long nextTaskId = 1;
    private long logicalTime;
    private long cycleCount;
    private long totalInstructions;
    private long totalSchedulerWork;
    private long schedulerUsedBytes;
    private long peakSchedulerBytes;
    private int activeTasks;
    private boolean advancing;

    public Scheduler() {
        this(SchedulerProfile.defaults(), null);
    }

    public Scheduler(SchedulerProfile profile) {
        this(profile, null);
    }

    public Scheduler(SchedulerProfile profile, VmOutput output) {
        this(profile, output, null);
    }

    public Scheduler(SchedulerProfile profile, VmOutput output, VmModuleLoader moduleLoader) {
        this.profile = Objects.requireNonNull(profile, "profile");
        this.output = output;
        this.moduleLoader = moduleLoader;
    }

    public TaskSnapshot register(PbcModule module, VmExecutionProfile vmProfile) {
        return register(module, vmProfile, null, null, null);
    }

    public TaskSnapshot register(PbcModule module, VmExecutionProfile vmProfile,
                                 String functionName, List<Value> arguments) {
        return register(module, vmProfile, functionName, arguments, null);
    }

    public TaskSnapshot register(PbcModule module, VmExecutionProfile vmProfile,
                                 String functionName, List<Value> arguments,
                                 java.util.function.Function<Long, dev.powerup.runtime.vm.VmDeviceBridge> bridgeFactory) {
        Objects.requireNonNull(module, "module");
        Objects.requireNonNull(vmProfile, "vmProfile");
        if (tasks.size() >= profile.maxTaskRecords()) {
            throw new IllegalStateException("Scheduler task-record limit exceeded");
        }
        if (activeTasks >= profile.maxTasks()) {
            throw new IllegalStateException("Scheduler active-task limit exceeded");
        }
        if (readyQueue.size() >= profile.maxReadyTasks()) {
            throw new IllegalStateException("Scheduler ready-task limit exceeded");
        }
        checkMetadataCapacity();
        long id = allocateTaskId();
        chargeMetadata();
        Task task = new Task(id);
        tasks.put(id, task);
        dev.powerup.runtime.vm.VmDeviceBridge bridge = bridgeFactory != null ? bridgeFactory.apply(id) : null;
        VmSessionCreationResult created = VirtualMachine.createSession(module, vmProfile, functionName, arguments,
                bridge, output, moduleLoader, NativeRegistries.createDefault());
        if (!created.isSuccess()) {
            task.status = TaskStatus.FAILED;
            task.diagnostics = created.diagnostics();
            task.result = VmExecutionResult.failure(VmExecutionStatus.FAILED, firstDiagnostic(task.diagnostics),
                    Map.of());
            return snapshot(task);
        }
        task.session = created.sessionOrThrow();
        activeTasks++;
        enqueue(task);
        return snapshot(task);
    }

    public VmCheckpointResult checkpoint(long taskId, VmCheckpointProfile checkpointProfile) {
        Objects.requireNonNull(checkpointProfile, "checkpointProfile");
        if (advancing) {
            throw new IllegalStateException("Cannot checkpoint during a scheduler cycle");
        }
        Task task = requireTask(taskId);
        if (isTerminal(task.status) || task.session == null || task.cancellationRequested
                || (task.status != TaskStatus.READY && task.status != TaskStatus.WAITING)) {
            return VmCheckpointResult.failure(List.of(new VmDiagnostic("CHECKPOINT_NOT_ELIGIBLE",
                    "Only active ready or waiting tasks can be checkpointed", -1, -1)));
        }
        VmCheckpointResult vm = task.session.checkpoint(checkpointProfile);
        if (!vm.isSuccess()) {
            return vm;
        }
        try {
            SchedulerCheckpoint checkpoint = new SchedulerCheckpoint(task.id, task.status, task.deadline,
                    task.instructionsExecuted, logicalTime, vm.bytesOrThrow());
            return VmCheckpointResult.success(checkpoint.toBytes());
        } catch (RuntimeException error) {
            return VmCheckpointResult.failure(List.of(new VmDiagnostic("CHECKPOINT_INVALID",
                    "Cannot encode scheduler checkpoint: " + error.getMessage(), -1, -1)));
        }
    }

    public SchedulerRestoreResult restoreCheckpoint(byte[] record, PbcModule module, VmExecutionProfile vmProfile,
                                                    VmCheckpointProfile checkpointProfile) {
        return restoreCheckpoint(record, module, vmProfile, checkpointProfile, null);
    }

    public SchedulerRestoreResult restoreCheckpoint(byte[] record, PbcModule module, VmExecutionProfile vmProfile,
                                                    VmCheckpointProfile checkpointProfile,
                                                    java.util.function.Function<Long, dev.powerup.runtime.vm.VmDeviceBridge> bridgeFactory) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(module, "module");
        Objects.requireNonNull(vmProfile, "vmProfile");
        Objects.requireNonNull(checkpointProfile, "checkpointProfile");
        if (advancing) {
            throw new IllegalStateException("Cannot restore during a scheduler cycle");
        }
        final SchedulerCheckpoint checkpoint;
        try {
            long maximum = Math.addExact(checkpointProfile.maxBytes(), SchedulerCheckpoint.overhead());
            checkpoint = SchedulerCheckpoint.fromBytes(record, maximum);
        } catch (RuntimeException error) {
            return SchedulerRestoreResult.failure(List.of(new VmDiagnostic("CHECKPOINT_INVALID",
                    error.getMessage(), -1, -1)));
        }
        if (tasks.containsKey(checkpoint.taskId())) {
            return SchedulerRestoreResult.failure(List.of(new VmDiagnostic("CHECKPOINT_DUPLICATE_TASK",
                    "Checkpoint task ID is already registered", -1, -1)));
        }
        boolean freshScheduler = tasks.isEmpty() && logicalTime == 0 && cycleCount == 0;
        if (!freshScheduler && checkpoint.schedulerTime() != logicalTime) {
            return SchedulerRestoreResult.failure(List.of(new VmDiagnostic("CHECKPOINT_COMPATIBILITY",
                    "Checkpoint scheduler time does not match the target scheduler", -1, -1)));
        }
        if (tasks.size() >= profile.maxTaskRecords() || activeTasks >= profile.maxTasks()) {
            return SchedulerRestoreResult.failure(List.of(new VmDiagnostic("CHECKPOINT_CAPACITY",
                    "Scheduler task capacity is exhausted", -1, -1)));
        }
        if (checkpoint.status() == TaskStatus.READY && readyQueue.size() >= profile.maxReadyTasks()) {
            return SchedulerRestoreResult.failure(List.of(new VmDiagnostic("CHECKPOINT_CAPACITY",
                    "Scheduler ready-task capacity is exhausted", -1, -1)));
        }
        if (checkpoint.status() == TaskStatus.WAITING && waitingTasks() >= profile.maxWaitingTasks()) {
            return SchedulerRestoreResult.failure(List.of(new VmDiagnostic("CHECKPOINT_CAPACITY",
                    "Scheduler waiting-task capacity is exhausted", -1, -1)));
        }
        if (checkpoint.status() == TaskStatus.WAITING
                && (checkpoint.deadline() < checkpoint.schedulerTime()
                || checkpoint.deadline() > profile.maxLogicalTime())) {
            return SchedulerRestoreResult.failure(List.of(new VmDiagnostic("CHECKPOINT_COMPATIBILITY",
                    "Checkpoint waiting deadline is outside the scheduler time range", -1, -1)));
        }
        try {
            checkMetadataCapacity();
        } catch (RuntimeException error) {
            return SchedulerRestoreResult.failure(List.of(new VmDiagnostic("CHECKPOINT_CAPACITY",
                    error.getMessage(), -1, -1)));
        }
        dev.powerup.runtime.vm.VmDeviceBridge bridge = bridgeFactory != null
                ? bridgeFactory.apply(checkpoint.taskId()) : null;
        VmSessionCreationResult restored = moduleLoader == null
                ? VirtualMachine.restoreSession(module, vmProfile, checkpoint.vmCheckpoint(), checkpointProfile, bridge, output)
                : VirtualMachine.restoreSession(module, vmProfile, checkpoint.vmCheckpoint(), checkpointProfile, bridge, output,
                        moduleLoader, NativeRegistries.createDefault());
        if (!restored.isSuccess()) {
            return SchedulerRestoreResult.failure(restored.diagnostics());
        }
        if (freshScheduler) {
            logicalTime = checkpoint.schedulerTime();
        }
        Task task = new Task(checkpoint.taskId());
        task.status = checkpoint.status();
        task.session = restored.sessionOrThrow();
        task.instructionsExecuted = checkpoint.instructionsExecuted();
        task.deadline = checkpoint.deadline();
        tasks.put(task.id, task);
        activeTasks++;
        chargeMetadata();
        if (task.status == TaskStatus.READY) {
            enqueue(task);
        }
        if (checkpoint.taskId() >= nextTaskId) {
            nextTaskId = checkpoint.taskId() == Long.MAX_VALUE ? 0 : checkpoint.taskId() + 1;
        }
        return SchedulerRestoreResult.success(snapshot(task));
    }

    public SchedulerCycleResult advanceCycle() {
        return advanceCycle(profile.maxInstructionsPerCycle());
    }

    public SchedulerCycleResult advanceCycle(long maximumInstructions) {
        if (maximumInstructions <= 0) {
            throw new IllegalArgumentException("maximumInstructions must be positive");
        }
        final long cycleInstructionLimit = Math.min(profile.maxInstructionsPerCycle(), maximumInstructions);
        if (advancing) {
            throw new IllegalStateException("Scheduler cycle cannot be reentered");
        }
        if (logicalTime >= profile.maxLogicalTime()) {
            throw new IllegalStateException("Scheduler logical-time limit exhausted");
        }
        if (cycleCount == Long.MAX_VALUE || totalInstructions > Long.MAX_VALUE - cycleInstructionLimit
                || totalSchedulerWork > Long.MAX_VALUE - profile.maxSchedulerWorkPerCycle()) {
            throw new IllegalStateException("Scheduler counter overflow limit exhausted");
        }
        advancing = true;
        long cycleInstructions = 0;
        long cycleWork = 1;
        boolean instructionBudgetExhausted = false;
        boolean workBudgetExhausted = false;
        try {
            wakeElapsedTasks();
            while (!readyQueue.isEmpty()) {
                if (cycleInstructions >= cycleInstructionLimit) {
                    instructionBudgetExhausted = true;
                    break;
                }
                if (cycleWork >= profile.maxSchedulerWorkPerCycle()) {
                    workBudgetExhausted = true;
                    break;
                }
                Long id = readyQueue.pollFirst();
                cycleWork = Math.addExact(cycleWork, 1);
                Task task = tasks.get(id);
                if (task == null || !task.queued || task.status != TaskStatus.READY) {
                    continue;
                }
                task.queued = false;
                long slice = Math.min(profile.instructionsPerQuantum(),
                        cycleInstructionLimit - cycleInstructions);
                slice = Math.min(slice, profile.maxSchedulerWorkPerCycle() - cycleWork);
                if (slice <= 0) {
                    readyQueue.addFirst(id);
                    task.queued = true;
                    workBudgetExhausted = true;
                    break;
                }
                if (task.instructionsExecuted > Long.MAX_VALUE - slice) {
                    readyQueue.addFirst(id);
                    task.queued = true;
                    throw new IllegalStateException("Task instruction counter overflow limit exhausted");
                }
                task.status = TaskStatus.RUNNING;
                VmExecutionSlice sliceResult;
                try {
                    sliceResult = task.session.runSlice((int) slice);
                } catch (RuntimeException error) {
                    failTask(task, error);
                    continue;
                }
                cycleInstructions = Math.addExact(cycleInstructions, sliceResult.instructionsExecuted());
                cycleWork = Math.addExact(cycleWork, sliceResult.instructionsExecuted());
                task.instructionsExecuted = Math.addExact(task.instructionsExecuted,
                        sliceResult.instructionsExecuted());
                if (sliceResult.isTerminal()) {
                    completeTask(task, sliceResult);
                } else if (task.status != TaskStatus.WAITING) {
                    task.status = TaskStatus.READY;
                    enqueue(task);
                }
                if (cycleInstructions >= cycleInstructionLimit) {
                    instructionBudgetExhausted = true;
                    break;
                }
                if (cycleWork >= profile.maxSchedulerWorkPerCycle()) {
                    workBudgetExhausted = true;
                    break;
                }
            }
            logicalTime = Math.addExact(logicalTime, 1);
            cycleCount = Math.addExact(cycleCount, 1);
            totalInstructions = Math.addExact(totalInstructions, cycleInstructions);
            totalSchedulerWork = Math.addExact(totalSchedulerWork, cycleWork);
            return new SchedulerCycleResult(logicalTime, cycleInstructions, cycleWork,
                    instructionBudgetExhausted, workBudgetExhausted);
        } finally {
            advancing = false;
        }
    }

    public TaskSnapshot waitFor(long taskId, long durationTicks) {
        if (durationTicks < 0) {
            throw new IllegalArgumentException("durationTicks must be non-negative");
        }
        requireTask(taskId);
        final long deadline;
        try {
            deadline = Math.addExact(logicalTime, durationTicks);
        } catch (ArithmeticException error) {
            throw new IllegalArgumentException("Waiting deadline overflow", error);
        }
        return waitUntil(taskId, deadline);
    }

    public TaskSnapshot waitUntil(long taskId, long deadline) {
        Task task = requireTask(taskId);
        if (task.status != TaskStatus.READY && !(advancing && task.status == TaskStatus.RUNNING)) {
            throw new IllegalStateException("Only ready tasks can wait");
        }
        if (task.cancellationRequested) {
            throw new IllegalStateException("A cancelled task cannot wait");
        }
        if (deadline < logicalTime || deadline > profile.maxLogicalTime()) {
            throw new IllegalArgumentException("Waiting deadline is outside the scheduler time range");
        }
        if (waitingTasks() >= profile.maxWaitingTasks()) {
            throw new IllegalStateException("Scheduler waiting-task limit exceeded");
        }
        removeFromReady(task);
        task.status = TaskStatus.WAITING;
        task.deadline = deadline;
        return snapshot(task);
    }

    public TaskSnapshot cancel(long taskId) {
        Task task = requireTask(taskId);
        if (isTerminal(task.status)) {
            return snapshot(task);
        }
        if (task.status == TaskStatus.RUNNING) {
            throw new IllegalStateException("Cannot cancel a task while it is running");
        }
        task.cancellationRequested = true;
        if (task.session != null) {
            task.session.requestCancellation();
        }
        if (task.status == TaskStatus.WAITING) {
            task.deadline = logicalTime;
            if (readyQueue.size() < profile.maxReadyTasks()) {
                task.status = TaskStatus.READY;
                task.deadline = -1;
                enqueue(task);
            }
        } else if (task.status == TaskStatus.READY && !task.queued) {
            enqueue(task);
        }
        return snapshot(task);
    }

    public TaskSnapshot removeTask(long taskId) {
        Task task = requireTask(taskId);
        if (!isTerminal(task.status)) {
            throw new IllegalStateException("Only terminal tasks can be removed");
        }
        TaskSnapshot removed = snapshot(task);
        tasks.remove(taskId);
        schedulerUsedBytes -= TASK_METADATA_BYTES;
        return removed;
    }

    public TaskSnapshot task(long taskId) {
        return snapshot(requireTask(taskId));
    }

    public Map<String, Value> globalsSnapshot(long taskId) {
        Task task = requireTask(taskId);
        if (task.session != null) {
            return task.session.globalsSnapshot();
        }
        return task.result == null ? Map.of() : task.result.globals();
    }

    public List<TaskSnapshot> tasks() {
        List<TaskSnapshot> result = new ArrayList<>(tasks.size());
        for (Task task : tasks.values()) {
            result.add(snapshot(task));
        }
        return List.copyOf(result);
    }

    public long taskMemoryUsageBytes(long taskId) {
        Task task = requireTask(taskId);
        return task.session == null ? 0L : task.session.memoryUsageBytes();
    }

    public long memoryUsageBytes() {
        long total = 0L;
        for (Task task : tasks.values()) {
            if (task.session != null) {
                total = Math.addExact(total, task.session.memoryUsageBytes());
            }
        }
        return total;
    }

    public SchedulerStatistics statistics() {
        return new SchedulerStatistics(logicalTime, cycleCount, tasks.size(), activeTasks, readyQueue.size(),
                waitingTasks(), totalInstructions, totalSchedulerWork, schedulerUsedBytes, peakSchedulerBytes);
    }

    public void collectGarbage() {
        if (advancing) {
            throw new IllegalStateException("Cannot collect during a scheduler cycle");
        }
        for (Task task : tasks.values()) {
            if (!isTerminal(task.status) && task.session != null) {
                task.session.collectGarbage();
            }
        }
    }

    private void wakeElapsedTasks() {
        List<Task> eligible = new ArrayList<>();
        for (Task task : tasks.values()) {
            if (task.status == TaskStatus.WAITING && task.deadline <= logicalTime) {
                eligible.add(task);
            }
        }
        eligible.sort(Comparator.comparingLong((Task task) -> task.deadline).thenComparingLong(task -> task.id));
        for (Task task : eligible) {
            if (readyQueue.size() >= profile.maxReadyTasks()) {
                break;
            }
            task.status = TaskStatus.READY;
            task.deadline = -1;
            enqueue(task);
        }
    }

    private void completeTask(Task task, VmExecutionSlice slice) {
        task.result = slice.result().orElseThrow();
        task.diagnostics = task.result.diagnostics();
        task.status = switch (slice.status()) {
            case COMPLETED -> TaskStatus.COMPLETED;
            case FAILED -> TaskStatus.FAILED;
            case CANCELLED -> TaskStatus.CANCELLED;
            default -> throw new IllegalStateException("Non-terminal slice produced a terminal task");
        };
        terminateTask(task);
    }

    private void failTask(Task task, RuntimeException error) {
        VmDiagnostic diagnostic = new VmDiagnostic("INTERNAL_ERROR",
                "Scheduler VM failure: " + error.getClass().getSimpleName(), -1, -1);
        task.status = TaskStatus.FAILED;
        task.diagnostics = List.of(diagnostic);
        task.result = VmExecutionResult.failure(VmExecutionStatus.FAILED, diagnostic, Map.of());
        terminateTask(task);
    }

    private void terminateTask(Task task) {
        task.deadline = -1;
        activeTasks--;
        VmExecutionSession session = task.session;
        task.session = null;
        if (session != null) {
            session.release();
        }
    }

    private void enqueue(Task task) {
        if (task.status != TaskStatus.READY || task.queued) {
            return;
        }
        if (readyQueue.size() >= profile.maxReadyTasks()) {
            throw new IllegalStateException("Scheduler ready-task limit exceeded");
        }
        readyQueue.addLast(task.id);
        task.queued = true;
    }

    private void removeFromReady(Task task) {
        if (!task.queued) {
            return;
        }
        if (!readyQueue.remove(Long.valueOf(task.id))) {
            throw new IllegalStateException("Ready queue does not contain the task");
        }
        task.queued = false;
    }

    private Task requireTask(long taskId) {
        Task task = tasks.get(taskId);
        if (task == null) {
            throw new IllegalArgumentException("Unknown task ID: " + taskId);
        }
        return task;
    }

    private TaskSnapshot snapshot(Task task) {
        return new TaskSnapshot(task.id, task.status, task.instructionsExecuted,
                task.deadline < 0 ? OptionalLong.empty() : OptionalLong.of(task.deadline),
                task.cancellationRequested, task.diagnostics, Optional.ofNullable(task.result));
    }

    private int waitingTasks() {
        int count = 0;
        for (Task task : tasks.values()) {
            if (task.status == TaskStatus.WAITING) {
                count++;
            }
        }
        return count;
    }

    private static boolean isTerminal(TaskStatus status) {
        return status == TaskStatus.COMPLETED || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED;
    }

    private long allocateTaskId() {
        if (nextTaskId <= 0) {
            throw new IllegalStateException("Scheduler task ID space exhausted");
        }
        long id = nextTaskId;
        nextTaskId = nextTaskId == Long.MAX_VALUE ? 0 : nextTaskId + 1;
        return id;
    }

    private void checkMetadataCapacity() {
        long requested = Math.addExact(schedulerUsedBytes, TASK_METADATA_BYTES);
        if (requested > profile.maxSchedulerMemoryBytes()) {
            throw new IllegalStateException("Scheduler metadata memory limit exceeded");
        }
    }

    private void chargeMetadata() {
        schedulerUsedBytes = Math.addExact(schedulerUsedBytes, TASK_METADATA_BYTES);
        peakSchedulerBytes = Math.max(peakSchedulerBytes, schedulerUsedBytes);
    }

    private static VmDiagnostic firstDiagnostic(List<VmDiagnostic> diagnostics) {
        return diagnostics.isEmpty() ? new VmDiagnostic("INTERNAL_ERROR", "Session creation failed", -1, -1)
                : diagnostics.get(0);
    }

    private static final class Task {
        private final long id;
        private TaskStatus status = TaskStatus.READY;
        private VmExecutionSession session;
        private VmExecutionResult result;
        private List<VmDiagnostic> diagnostics = List.of();
        private long deadline = -1;
        private boolean cancellationRequested;
        private boolean queued;
        private long instructionsExecuted;

        private Task(long id) {
            this.id = id;
        }
    }
}
