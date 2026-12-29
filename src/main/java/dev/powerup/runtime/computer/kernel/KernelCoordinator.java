package dev.powerup.runtime.computer.kernel;

import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.computer.boot.BootCatalog;
import dev.powerup.runtime.computer.boot.BootContentSource;
import dev.powerup.runtime.computer.boot.BootFailureDiagnostic;
import dev.powerup.runtime.computer.boot.BootHandoff;
import dev.powerup.runtime.computer.boot.BootHardwareView;
import dev.powerup.runtime.computer.boot.BootVolumeBinding;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.vm.VmDeviceResult;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Host-side kernel coordinator. Owns one canonical {@link Scheduler} per boot,
 * the kernel guest task, the bounded request queue, and the {@link ProcessManager}.
 * The kernel guest executes through the canonical pipeline with a restricted
 * profile; the host revalidates the OS-3 handoff strongly before kernel startup,
 * verifies the kernel image identity, and records KERNEL_INIT success or panic.
 *
 * <p>Lifecycle: start (strong handoff revalidation → kernel PBC verification →
 * canonical registration) → tick (bounded scheduler cycles, process reconciliation,
 * deferred GC at safe boundaries) → shutdown/terminate (canonical cancellation and
 * cleanup). Terminal results are preserved; stale operations cannot overwrite newer
 * state; per-computer isolation is enforced by construction.
 */
public final class KernelCoordinator {
    public static final int MAX_QUEUED_REQUESTS = 32;
    public static final int MAX_RESPONSES = 64;
    public static final int MAX_RESPONSE_BYTES = 1024;
    public static final int MAX_DIAGNOSTICS = 64;
    private static final long TICK_INSTRUCTION_BUDGET = 100_000;

    /** Kernel lifecycle status observed by the host. */
    public enum KernelStatus {
        STARTING,
        READY,
        FAILED,
        TERMINATED
    }

    private final KernelImage kernelImage;
    private final KernelExecutionProfile profile;
    private final BootVolumeBinding binding;
    private final BootHardwareView hardware;
    private final Scheduler scheduler;
    private final ProcessManager processManager;
    private final Deque<KernelRequest> requestQueue = new ArrayDeque<>();
    private final Map<Long, String> responses = new LinkedHashMap<>();
    private final List<String> diagnostics = new ArrayList<>();
    private long kernelTaskId = -1;
    private KernelStatus kernelStatus = KernelStatus.STARTING;
    private boolean gcRequested;

    private KernelCoordinator(KernelImage kernelImage, KernelExecutionProfile profile,
                              BootVolumeBinding binding, BootHardwareView hardware,
                              Scheduler scheduler, ProcessManager processManager) {
        this.kernelImage = kernelImage;
        this.profile = profile;
        this.binding = binding;
        this.hardware = hardware;
        this.scheduler = scheduler;
        this.processManager = processManager;
    }

    /**
     * Starts kernel execution. Strongly revalidates the OS-3 handoff (catalog,
     * binding, hardware fingerprint, and re-read content), verifies the kernel
     * image identity and PBC, then registers the kernel task through the canonical
     * scheduler with the kernel ABI bridge.
     */
    public static KernelCoordinator start(KernelStartRequest request) {
        Objects.requireNonNull(request, "request");
        if (!request.requesterId().equals(request.binding().ownerId())) {
            throw new KernelException("NOT_OWNER", "Requester does not own this boot volume");
        }
        // Strong OS-3 handoff revalidation, including content re-read.
        List<BootFailureDiagnostic> revalidation = request.handoff().revalidate(
                request.catalog(), request.hardware(), request.binding(), request.contentSource());
        if (!revalidation.isEmpty()) {
            throw new KernelException("HANDOFF_REVALIDATION_FAILED",
                    revalidation.get(0).code() + ": " + revalidation.get(0).message());
        }
        KernelImage image = request.kernelImage();
        // Kernel image identity and tamper verification.
        if (!image.contentHash().equals(request.expectedKernelHash())
                || !KernelProvisioner.sha256Hex(image.pbcBytes()).equals(request.expectedKernelHash())) {
            throw new KernelException("KERNEL_IMAGE_INTEGRITY", "Kernel image content hash mismatch");
        }
        // Authoritative execution invariant: the exact module registered with the
        // canonical scheduler is the module produced by decoding and verifying the
        // exact PBC bytes whose hash was validated above. No caller-supplied module
        // object participates in startup.
        var decoded = PbcCodec.decode(image.pbcBytes(), PbcVerificationProfile.defaults());
        if (!decoded.isSuccess()
                || !PbcVerifier.verify(decoded.moduleOrThrow(), PbcVerificationProfile.defaults()).isValid()) {
            throw new KernelException("KERNEL_PBC_INVALID", "Kernel PBC failed canonical verification");
        }
        PbcModule verifiedModule = decoded.moduleOrThrow();
        if (!hasFunction(verifiedModule, KernelAbi.ENTRY_MAIN)) {
            throw new KernelException("KERNEL_ENTRY_POINT_INVALID",
                    "Kernel entry point " + KernelAbi.ENTRY_MAIN + " is not present");
        }

        UUID computerId = request.binding().computerId();
        KernelExecutionProfile profile = KernelExecutionProfile.createForComputer(
                computerId, request.hardware().fingerprint());
        Scheduler scheduler = new Scheduler(profile.toSchedulerProfile());
        KernelCoordinator coordinator = new KernelCoordinator(image, profile, request.binding(),
                request.hardware(), scheduler,
                new ProcessManager(scheduler, request.moduleSource(), profile,
                        computerId, request.binding().ownerId()));

        String startupJson = "{\"abi_version\":" + KernelAbi.ABI_VERSION
                + ",\"boot_generation\":" + request.handoff().catalogGeneration()
                + ",\"hardware_fingerprint\":\"" + request.hardware().fingerprint() + "\""
                + ",\"expected_fingerprint\":\"" + request.hardware().fingerprint() + "\""
                + ",\"owner_id\":\"" + request.binding().ownerId() + "\"}";
        ValueRuntime startupValues = new ValueRuntime(
                new ResourceAccounting(KernelExecutionProfile.MAX_MEMORY_BYTES));
        TaskSnapshot registered = scheduler.register(verifiedModule, profile.toVmExecutionProfile(),
                KernelAbi.ENTRY_MAIN, List.of(startupValues.string(startupJson)),
                taskId -> new KernelAbiBridge(coordinator, taskId));
        if (registered.status() == TaskStatus.FAILED) {
            throw new KernelException("KERNEL_REGISTRATION_FAILED", "Kernel task registration failed");
        }
        coordinator.kernelTaskId = registered.taskId();
        return coordinator;
    }

    /** Advances the kernel and all process tasks by one bounded tick. */
    public void tick() {
        if (hasActiveTasks()) {
            scheduler.advanceCycle(Math.min(profile.maxInstructionsPerTick(), TICK_INSTRUCTION_BUDGET));
        }
        processManager.reconcile();
        if (gcRequested) {
            gcRequested = false;
            scheduler.collectGarbage();
        }
        updateKernelStatus();
    }

    private void updateKernelStatus() {
        TaskSnapshot kernel = kernelSnapshot();
        if (isTerminal(kernel.status()) && kernelStatus != KernelStatus.FAILED) {
            if (kernel.status() == TaskStatus.FAILED) {
                kernelStatus = KernelStatus.FAILED;
                addDiagnostic("KERNEL_TASK_FAILED");
            } else {
                // COMPLETED or CANCELLED: the kernel task reached a terminal state.
                kernelStatus = KernelStatus.TERMINATED;
            }
        }
    }

    /** Enqueues a host request for the guest kernel (bounded queue). */
    public boolean submitRequest(KernelRequest request) {
        Objects.requireNonNull(request, "request");
        if (requestQueue.size() >= MAX_QUEUED_REQUESTS) {
            return false;
        }
        requestQueue.addLast(request);
        return true;
    }

    /** Host inspection of the latest response for a request, if recorded. */
    public Optional<String> responseFor(long requestId) {
        return Optional.ofNullable(responses.get(requestId));
    }

    public KernelStatus kernelStatus() {
        return kernelStatus;
    }

    public long kernelTaskId() {
        return kernelTaskId;
    }

    public Optional<ProcessRecord> process(long processId) {
        return processManager.inspect(processId);
    }

    public List<ProcessRecord> processes() {
        return processManager.records();
    }

    public long totalInstructions() {
        return processManager.totalInstructions();
    }

    public List<String> diagnostics() {
        return List.copyOf(diagnostics);
    }

    /** Requests cooperative cancellation of the kernel task. */
    public boolean terminateKernel() {
        if (kernelTaskId <= 0) {
            return false;
        }
        TaskSnapshot snapshot = kernelSnapshot();
        if (isTerminal(snapshot.status())) {
            return false;
        }
        scheduler.cancel(kernelTaskId);
        return true;
    }

    /** Shuts down the kernel and all processes through the canonical lifecycle.
     *  Cancellations are drained through bounded scheduler cycles so every active
     *  task reaches a real terminal state before this method returns. */
    public void shutdown() {
        terminateKernel();
        for (ProcessRecord record : processManager.records()) {
            try {
                if (!isTerminal(kernelSnapshot(record.schedulerTaskId()).status())) {
                    scheduler.cancel(record.schedulerTaskId());
                }
            } catch (RuntimeException removed) {
                // Terminal task record already released; nothing to cancel.
            }
        }
        requestQueue.clear();
        for (int i = 0; i < 10 && hasActiveTasks(); i++) {
            scheduler.advanceCycle(TICK_INSTRUCTION_BUDGET);
            processManager.reconcile();
        }
        updateKernelStatus();
    }

    private boolean hasActiveTasks() {
        if (kernelTaskId > 0 && !isTerminal(kernelSnapshot().status())) {
            return true;
        }
        for (ProcessRecord record : processManager.records()) {
            try {
                if (!isTerminal(kernelSnapshot(record.schedulerTaskId()).status())) {
                    return true;
                }
            } catch (RuntimeException removed) {
                // Terminal task record already released; nothing to advance.
            }
        }
        return false;
    }

    // ========== Kernel ABI bridge operations ==========

    /** Dispatches one kernel ABI bridge operation with strict validation. */
    VmDeviceResult invokeAbi(String function, List<Value> args, KernelAbiBridge bridge) {
        try {
            return switch (function) {
                case KernelAbi.OP_NEXT_REQUEST -> opNextRequest(args, bridge);
                case KernelAbi.OP_RESPOND -> opRespond(args, bridge);
                case KernelAbi.OP_PROCESS_SPAWN -> opSpawn(args, bridge);
                case KernelAbi.OP_PROCESS_STATE -> opState(args, bridge);
                case KernelAbi.OP_PROCESS_CANCEL -> opCancel(args, bridge);
                case KernelAbi.OP_MEMORY_USAGE -> opMemoryUsage(args, bridge);
                case KernelAbi.OP_MEMORY_COLLECT -> opMemoryCollect(args, bridge);
                case KernelAbi.OP_READY -> opReady(args, bridge);
                case KernelAbi.OP_PANIC -> opPanic(args, bridge);
                case KernelAbi.OP_DIAGNOSTICS -> opDiagnostics(args, bridge);
                default -> VmDeviceResult.failure("UNKNOWN_OPERATION", "Unknown kernel ABI operation", false);
            };
        } catch (RuntimeException error) {
            return VmDeviceResult.failure("KERNEL_ABI_ERROR", String.valueOf(error.getMessage()), false);
        }
    }

    private VmDeviceResult opNextRequest(List<Value> args, KernelAbiBridge bridge) {
        if (args.size() != 2 || !(args.get(0) instanceof IntValue version)
                || !(args.get(1) instanceof IntValue waitTicks)) {
            return VmDeviceResult.failure("INVALID_ARGUMENT", "next_request expects (version, wait_ticks)", true);
        }
        if (version.value() != KernelAbi.ABI_VERSION) {
            return VmDeviceResult.failure("INVALID_ABI_VERSION", "Unsupported kernel ABI version", false);
        }
        long ticks = waitTicks.value();
        if (ticks < 0 || ticks > 1000) {
            return VmDeviceResult.failure("INVALID_ARGUMENT", "wait_ticks out of range", true);
        }
        KernelRequest request = requestQueue.pollFirst();
        if (request != null) {
            return VmDeviceResult.success(bridge.values().string(request.toJson()));
        }
        try {
            scheduler.waitFor(kernelTaskId, ticks);
            bridge.markWaitPending();
            return VmDeviceResult.success(bridge.values().string(""));
        } catch (RuntimeException error) {
            return VmDeviceResult.failure("WAIT_REJECTED", "Scheduler rejected the kernel wait", false);
        }
    }

    private VmDeviceResult opRespond(List<Value> args, KernelAbiBridge bridge) {
        if (args.size() != 3 || !(args.get(0) instanceof IntValue version)
                || !(args.get(1) instanceof IntValue requestId)
                || !(args.get(2) instanceof StringValue response)) {
            return VmDeviceResult.failure("INVALID_ARGUMENT", "respond expects (version, request_id, json)", true);
        }
        if (version.value() != KernelAbi.ABI_VERSION) {
            return VmDeviceResult.failure("INVALID_ABI_VERSION", "Unsupported kernel ABI version", false);
        }
        if (response.value().length() > MAX_RESPONSE_BYTES) {
            return VmDeviceResult.failure("RESPONSE_TOO_LARGE", "Response payload too large", true);
        }
        if (responses.size() >= MAX_RESPONSES && !responses.containsKey(requestId.value())) {
            return VmDeviceResult.failure("RESPONSE_LIMIT", "Response log is full", false);
        }
        responses.put(requestId.value(), response.value());
        return VmDeviceResult.success(bridge.values().integer(0));
    }

    private VmDeviceResult opSpawn(List<Value> args, KernelAbiBridge bridge) {
        if (args.size() != 5 || !(args.get(0) instanceof IntValue version)
                || !(args.get(1) instanceof StringValue moduleRef)
                || !(args.get(2) instanceof StringValue entryPoint)
                || !(args.get(3) instanceof IntValue maxMemory)
                || !(args.get(4) instanceof IntValue maxInstructions)) {
            return VmDeviceResult.failure("INVALID_ARGUMENT",
                    "spawn expects (version, module_ref, entry_point, max_memory, max_instructions)", true);
        }
        if (version.value() != KernelAbi.ABI_VERSION) {
            return VmDeviceResult.failure("INVALID_ABI_VERSION", "Unsupported kernel ABI version", false);
        }
        long result = processManager.spawn(moduleRef.value(), entryPoint.value(),
                maxMemory.value(), maxInstructions.value());
        // Business rejections are returned as negative ABI error codes so the
        // guest kernel can apply its policy without a guest exception.
        return VmDeviceResult.success(bridge.values().integer(result));
    }

    private VmDeviceResult opState(List<Value> args, KernelAbiBridge bridge) {
        if (args.size() != 2 || !(args.get(0) instanceof IntValue version)
                || !(args.get(1) instanceof IntValue processId)) {
            return VmDeviceResult.failure("INVALID_ARGUMENT", "state expects (version, process_id)", true);
        }
        if (version.value() != KernelAbi.ABI_VERSION) {
            return VmDeviceResult.failure("INVALID_ABI_VERSION", "Unsupported kernel ABI version", false);
        }
        Optional<ProcessRecord> record = processManager.inspect(processId.value());
        if (record.isEmpty()) {
            return VmDeviceResult.success(bridge.values().integer(KernelAbi.ERR_PROCESS_NOT_FOUND));
        }
        ProcessRecord r = record.orElseThrow();
        return VmDeviceResult.success(bridge.values().string("{\"process_id\":" + r.processId().value()
                + ",\"state\":\"" + r.state() + "\",\"program_ref\":\"" + r.programRef() + "\"}"));
    }

    private VmDeviceResult opCancel(List<Value> args, KernelAbiBridge bridge) {
        if (args.size() != 2 || !(args.get(0) instanceof IntValue version)
                || !(args.get(1) instanceof IntValue processId)) {
            return VmDeviceResult.failure("INVALID_ARGUMENT", "cancel expects (version, process_id)", true);
        }
        if (version.value() != KernelAbi.ABI_VERSION) {
            return VmDeviceResult.failure("INVALID_ABI_VERSION", "Unsupported kernel ABI version", false);
        }
        if (!processManager.cancel(processId.value())) {
            return VmDeviceResult.success(bridge.values().integer(KernelAbi.ERR_PROCESS_NOT_FOUND));
        }
        return VmDeviceResult.success(bridge.values().integer(0));
    }

    private VmDeviceResult opMemoryUsage(List<Value> args, KernelAbiBridge bridge) {
        if (args.size() != 2 || !(args.get(0) instanceof IntValue version)
                || !(args.get(1) instanceof IntValue processId)) {
            return VmDeviceResult.failure("INVALID_ARGUMENT", "memory_usage expects (version, process_id)", true);
        }
        if (version.value() != KernelAbi.ABI_VERSION) {
            return VmDeviceResult.failure("INVALID_ABI_VERSION", "Unsupported kernel ABI version", false);
        }
        long usage = processManager.memoryUsage(processId.value());
        if (usage < 0) {
            return VmDeviceResult.success(bridge.values().integer(KernelAbi.ERR_PROCESS_NOT_FOUND));
        }
        return VmDeviceResult.success(bridge.values().integer(usage));
    }

    private VmDeviceResult opMemoryCollect(List<Value> args, KernelAbiBridge bridge) {
        if (args.size() != 1 || !(args.get(0) instanceof IntValue version)) {
            return VmDeviceResult.failure("INVALID_ARGUMENT", "memory_collect expects (version)", true);
        }
        if (version.value() != KernelAbi.ABI_VERSION) {
            return VmDeviceResult.failure("INVALID_ABI_VERSION", "Unsupported kernel ABI version", false);
        }
        // GC is deferred to the next scheduler-safe boundary (after the cycle).
        gcRequested = true;
        return VmDeviceResult.success(bridge.values().integer(0));
    }

    private VmDeviceResult opReady(List<Value> args, KernelAbiBridge bridge) {
        if (args.size() != 2 || !(args.get(0) instanceof IntValue version)
                || !(args.get(1) instanceof StringValue status)) {
            return VmDeviceResult.failure("INVALID_ARGUMENT", "ready expects (version, status)", true);
        }
        if (version.value() != KernelAbi.ABI_VERSION) {
            return VmDeviceResult.failure("INVALID_ABI_VERSION", "Unsupported kernel ABI version", false);
        }
        kernelStatus = KernelStatus.READY;
        addDiagnostic("KERNEL_READY: " + status.value());
        return VmDeviceResult.success(bridge.values().integer(0));
    }

    private VmDeviceResult opPanic(List<Value> args, KernelAbiBridge bridge) {
        if (args.size() != 2 || !(args.get(0) instanceof IntValue version)
                || !(args.get(1) instanceof StringValue code)) {
            return VmDeviceResult.failure("INVALID_ARGUMENT", "panic expects (version, code)", true);
        }
        if (version.value() != KernelAbi.ABI_VERSION) {
            return VmDeviceResult.failure("INVALID_ABI_VERSION", "Unsupported kernel ABI version", false);
        }
        kernelStatus = KernelStatus.FAILED;
        addDiagnostic("KERNEL_PANIC: " + code.value());
        return VmDeviceResult.success(bridge.values().integer(0));
    }

    private VmDeviceResult opDiagnostics(List<Value> args, KernelAbiBridge bridge) {
        if (args.size() != 1 || !(args.get(0) instanceof IntValue version)) {
            return VmDeviceResult.failure("INVALID_ARGUMENT", "diagnostics expects (version)", true);
        }
        if (version.value() != KernelAbi.ABI_VERSION) {
            return VmDeviceResult.failure("INVALID_ABI_VERSION", "Unsupported kernel ABI version", false);
        }
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < diagnostics.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append('"').append(diagnostics.get(i).replace("\"", "'")).append('"');
        }
        sb.append(']');
        return VmDeviceResult.success(bridge.values().string(sb.toString()));
    }

    private void addDiagnostic(String diagnostic) {
        if (diagnostics.size() < MAX_DIAGNOSTICS) {
            diagnostics.add(diagnostic);
        }
    }

    private TaskSnapshot kernelSnapshot() {
        return kernelSnapshot(kernelTaskId);
    }

    private TaskSnapshot kernelSnapshot(long taskId) {
        return scheduler.task(taskId);
    }

    private static boolean isTerminal(TaskStatus status) {
        return status == TaskStatus.COMPLETED || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED;
    }

    private static boolean hasFunction(PbcModule module, String name) {
        for (PbcModule.Function function : module.functions()) {
            long nameIndex = function.nameIndex();
            if (nameIndex >= 0 && nameIndex < module.names().size()) {
                String functionName = new String(module.names().get((int) nameIndex).utf8(),
                        StandardCharsets.UTF_8);
                if (functionName.equals(name)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Immutable kernel startup inputs. */
    public record KernelStartRequest(BootHandoff handoff, BootCatalog catalog, BootHardwareView hardware,
                                     BootVolumeBinding binding, BootContentSource contentSource,
                                     KernelImage kernelImage, String expectedKernelHash,
                                     KernelModuleSource moduleSource, UUID requesterId) {
        public KernelStartRequest {
            Objects.requireNonNull(handoff, "handoff");
            Objects.requireNonNull(catalog, "catalog");
            Objects.requireNonNull(hardware, "hardware");
            Objects.requireNonNull(binding, "binding");
            Objects.requireNonNull(kernelImage, "kernelImage");
            Objects.requireNonNull(expectedKernelHash, "expectedKernelHash");
            Objects.requireNonNull(moduleSource, "moduleSource");
            Objects.requireNonNull(requesterId, "requesterId");
        }
    }
}
