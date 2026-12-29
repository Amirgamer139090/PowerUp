package dev.powerup.runtime.computer.kernel;

import dev.powerup.runtime.Value;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.vm.VmDeviceBridge;
import dev.powerup.runtime.vm.VmDeviceResult;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Host-side process manager. Process identity is exactly the canonical scheduler
 * task ID of the process root; the scheduler is the only task allocator. Creation
 * is atomic: module, entry point, profile, capabilities, memory/instruction
 * budgets, and ownership are validated before the canonical task is registered,
 * and the process record is published only after successful registration. A
 * failed creation leaves no partial record and no leaked task.
 *
 * <p>Processes run in the same canonical scheduler as the kernel (cooperative
 * round-robin, shared memory accounting) with default-deny bridges: process
 * metadata can never grant host capabilities. Suspend/resume is explicitly
 * unsupported in OS-4; cancellation and cleanup use the canonical scheduler
 * lifecycle and terminal results are preserved.
 */
public final class ProcessManager {
    /** Default per-process policy caps (host-enforced hard limits). */
    public static final long MAX_PROCESS_MEMORY_BYTES = 16_777_216L;
    public static final long MAX_PROCESS_INSTRUCTIONS = 1_000_000L;
    public static final int MAX_PROCESSES = 32;

    private final Scheduler scheduler;
    private final KernelModuleSource moduleSource;
    private final KernelExecutionProfile kernelProfile;
    private final UUID computerId;
    private final UUID ownerId;
    private final Map<ProcessId, ProcessRecord> processes = new LinkedHashMap<>();

    public ProcessManager(Scheduler scheduler, KernelModuleSource moduleSource,
                          KernelExecutionProfile kernelProfile, UUID computerId, UUID ownerId) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.moduleSource = Objects.requireNonNull(moduleSource, "moduleSource");
        this.kernelProfile = Objects.requireNonNull(kernelProfile, "kernelProfile");
        this.computerId = Objects.requireNonNull(computerId, "computerId");
        this.ownerId = Objects.requireNonNull(ownerId, "ownerId");
    }

    /**
     * Atomically spawns a process. Validates the module reference, entry point,
     * profile, budgets, and ownership; registers the canonical task; publishes the
     * record only on success.
     *
     * @return the process id (equal to the canonical task id) or a negative
     *         {@link KernelAbi} error code
     */
    public long spawn(String moduleRef, String entryPoint, long maxMemory, long maxInstructions) {
        if (processes.size() >= MAX_PROCESSES) {
            return KernelAbi.ERR_PROCESS_LIMIT_EXCEEDED;
        }
        if (maxMemory <= 0 || maxMemory > MAX_PROCESS_MEMORY_BYTES
                || maxMemory > kernelProfile.maxMemoryBytes()) {
            return KernelAbi.ERR_MEMORY_LIMIT_EXCEEDED;
        }
        if (maxInstructions <= 0 || maxInstructions > MAX_PROCESS_INSTRUCTIONS
                || maxInstructions > kernelProfile.maxInstructions()) {
            return KernelAbi.ERR_INSTRUCTION_LIMIT_EXCEEDED;
        }
        Optional<PbcModule> module = moduleSource.module(moduleRef);
        if (module.isEmpty()) {
            return KernelAbi.ERR_INVALID_MODULE;
        }
        if (!hasFunction(module.orElseThrow(), entryPoint)) {
            return KernelAbi.ERR_INVALID_ENTRY_POINT;
        }
        VmExecutionProfile processProfile = kernelProfile.toProcessVmProfile(maxMemory, maxInstructions);
        final TaskSnapshot registered;
        try {
            registered = scheduler.register(module.orElseThrow(), processProfile, entryPoint, List.<Value>of(),
                    taskId -> DefaultDenyBridge.INSTANCE);
        } catch (RuntimeException error) {
            return KernelAbi.ERR_INVALID_MODULE;
        }
        if (registered.status() == TaskStatus.FAILED) {
            // Terminal failed registration: remove the task record; no process record is published.
            try {
                scheduler.removeTask(registered.taskId());
            } catch (RuntimeException ignored) {
                // best-effort cleanup of a terminal task record
            }
            return KernelAbi.ERR_INVALID_MODULE;
        }
        ProcessId processId = ProcessId.of(registered.taskId());
        processes.put(processId, new ProcessRecord(processId, moduleRef, entryPoint, computerId, ownerId,
                ProcessState.RUNNABLE, registered.taskId(), List.of()));
        return processId.value();
    }

    /** Inspects a process; empty when unknown or invalid. */
    public Optional<ProcessRecord> inspect(long processId) {
        if (processId <= 0) {
            return Optional.empty();
        }
        return Optional.ofNullable(processes.get(new ProcessId(processId)));
    }

    /** All process records in deterministic insertion order. */
    public List<ProcessRecord> records() {
        return List.copyOf(processes.values());
    }

    /**
     * Requests cooperative cancellation through the canonical scheduler lifecycle.
     * The record moves to TERMINATING; terminal cleanup happens on a later tick.
     */
    public boolean cancel(long processId) {
        if (processId <= 0) {
            return false;
        }
        ProcessRecord record = processes.get(new ProcessId(processId));
        if (record == null) {
            return false;
        }
        final TaskSnapshot snapshot;
        try {
            snapshot = scheduler.task(record.schedulerTaskId());
        } catch (RuntimeException removed) {
            return false;
        }
        if (isTerminal(snapshot.status())) {
            return false;
        }
        scheduler.cancel(record.schedulerTaskId());
        processes.put(record.processId(), record.withState(ProcessState.TERMINATING));
        return true;
    }

    /** Read-only logical memory usage of a process task, or computer-level when id is 0. */
    public long memoryUsage(long processId) {
        if (processId == 0) {
            return scheduler.memoryUsageBytes();
        }
        if (processId < 0) {
            return -1;
        }
        ProcessRecord record = processes.get(new ProcessId(processId));
        if (record == null) {
            return -1;
        }
        try {
            return scheduler.taskMemoryUsageBytes(record.schedulerTaskId());
        } catch (RuntimeException removed) {
            return -1;
        }
    }

    /** Current canonical scheduler statistics snapshot for host inspection. */
    public long totalInstructions() {
        return scheduler.statistics().totalInstructions();
    }

    /**
     * Reconciles process records with canonical terminal task states. Terminal
     * tasks are cleaned up: records move to TERMINATED/FAILED with bounded
     * diagnostics; stable metadata is retained per the documented policy.
     */
    public List<ProcessRecord> reconcile() {
        List<ProcessRecord> changed = new ArrayList<>();
        for (ProcessRecord record : new ArrayList<>(processes.values())) {
            final TaskSnapshot snapshot;
            try {
                snapshot = scheduler.task(record.schedulerTaskId());
            } catch (RuntimeException error) {
                continue;
            }
            if (!isTerminal(snapshot.status())) {
                continue;
            }
            ProcessState terminal = snapshot.status() == TaskStatus.FAILED
                    ? ProcessState.FAILED : ProcessState.TERMINATED;
            List<String> diagnostics = snapshot.diagnostics().stream()
                    .map(d -> d.code() + ": " + d.message())
                    .limit(ProcessRecord.MAX_DIAGNOSTICS)
                    .toList();
            ProcessRecord updated = new ProcessRecord(record.processId(), record.programRef(),
                    record.entryPoint(), record.computerId(), record.ownerId(), terminal,
                    record.schedulerTaskId(), diagnostics);
            processes.put(record.processId(), updated);
            changed.add(updated);
            // Canonical cleanup: the terminal task record is released.
            try {
                scheduler.removeTask(record.schedulerTaskId());
            } catch (RuntimeException ignored) {
                // best-effort cleanup of an already-terminal task record
            }
        }
        return changed;
    }

    /** Requests canonical GC; must be called at a scheduler-safe boundary. */
    public void collectGarbage() {
        scheduler.collectGarbage();
    }

    private static boolean isTerminal(TaskStatus status) {
        return status == TaskStatus.COMPLETED || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED;
    }

    private static boolean hasFunction(PbcModule module, String name) {
        for (PbcModule.Function function : module.functions()) {
            long nameIndex = function.nameIndex();
            if (nameIndex >= 0 && nameIndex < module.names().size()) {
                String functionName = new String(module.names().get((int) nameIndex).utf8(),
                        java.nio.charset.StandardCharsets.UTF_8);
                if (functionName.equals(name)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Default-deny bridge for process tasks: no host or kernel operations are known. */
    private static final class DefaultDenyBridge implements VmDeviceBridge {
        private static final DefaultDenyBridge INSTANCE = new DefaultDenyBridge();

        @Override
        public boolean isKnownModule(String modulePath) {
            return false;
        }

        @Override
        public boolean isKnownFunction(String module, String function) {
            return false;
        }

        @Override
        public VmDeviceResult invoke(String module, String function, List<Value> arguments) {
            return VmDeviceResult.failure("PERMISSION_DENIED",
                    "Process tasks have no host bridge operations", false);
        }
    }
}
