package dev.powerup.runtime.computer.kernel;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.computer.SourceCompiler;
import dev.powerup.runtime.computer.boot.BootCatalog;
import dev.powerup.runtime.computer.boot.BootContentSource;
import dev.powerup.runtime.computer.boot.BootEntry;
import dev.powerup.runtime.computer.boot.BootEntryId;
import dev.powerup.runtime.computer.boot.BootException;
import dev.powerup.runtime.computer.boot.BootHandoff;
import dev.powerup.runtime.computer.boot.BootHardwareView;
import dev.powerup.runtime.computer.boot.BootRecoveryFallback;
import dev.powerup.runtime.computer.boot.BootSelectionPolicy;
import dev.powerup.runtime.computer.boot.BootState;
import dev.powerup.runtime.computer.boot.BootStateMachine;
import dev.powerup.runtime.computer.boot.BootVolumeBinding;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pkg.SemanticVersion;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.vm.VmDeviceBridge;
import dev.powerup.runtime.vm.VmDeviceResult;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.standalone.InMemoryStorageBackend;
import dev.powerup.runtime.storage.StorageBackend;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;

/** OS-4 kernel ABI, guest kernel execution, process model, persistence, security,
 *  and boot-integration tests through the canonical Scheduler and VM. */
class KernelExecutionTest {
    private static final UUID COMPUTER = UUID.nameUUIDFromBytes("kernel-computer".getBytes(StandardCharsets.UTF_8));
    private static final UUID OTHER_COMPUTER = UUID.nameUUIDFromBytes("kernel-other".getBytes(StandardCharsets.UTF_8));
    private static final UUID OWNER = UUID.nameUUIDFromBytes("kernel-owner".getBytes(StandardCharsets.UTF_8));
    private static final BootVolumeBinding BINDING = new BootVolumeBinding(COMPUTER, OWNER);
    private static final BootVolumeBinding OTHER_BINDING = new BootVolumeBinding(OTHER_COMPUTER, OWNER);
    private static final String FINGERPRINT = "hw-fp-1";

    // ========== Fixtures ==========

    private static KernelExecutionProfile profile() {
        return KernelExecutionProfile.createForComputer(COMPUTER, FINGERPRINT);
    }

    private static KernelImage kernelImage() {
        return KernelProvisioner.compile(profile());
    }

    private static BootHardwareView hardware() {
        return new BootHardwareView("DESKTOP", "X86_64", 16L << 30, 1L << 40,
                Set.of("system", "time"), 1, FINGERPRINT);
    }

    private static byte[] loaderPbc() {
        SourceCompilationResult result = SourceCompiler.compile(
                "def loader_main():\n    return 0\n", "kernel-test-loader", VmExecutionProfile.defaults());
        assertTrue(result.success(), result.diagnostics().toString());
        return result.pbc();
    }

    private static PbcModule processModule(String id) {
        String source = id.equals("looper")
                ? "def process_main():\n    while True:\n        a = 1\n"
                : "def process_main():\n    return 0\n";
        SourceCompilationResult result = SourceCompiler.compile(source, "kernel-test-" + id,
                VmExecutionProfile.defaults());
        assertTrue(result.success(), result.diagnostics().toString());
        return PbcCodec.decode(result.pbc(), PbcVerificationProfile.defaults()).moduleOrThrow();
    }

    private static KernelModuleSource moduleSource() {
        PbcModule proc = processModule("proc");
        PbcModule looper = processModule("looper");
        return ref -> switch (ref) {
            case "proc" -> Optional.of(proc);
            case "looper" -> Optional.of(looper);
            default -> Optional.empty();
        };
    }

    private static BootEntry entry(String id) {
        return new BootEntry(BootEntryId.of(id), "test-os-" + id, SemanticVersion.of(1, 0, 0), "vol-" + id,
                "loader_main", "kernel_main", 10, true, 100, Set.of(), Set.of(), 0, 0, Set.of(),
                false, BootRecoveryFallback.NONE, KernelProvisioner.sha256Hex(loaderPbc()), 1);
    }

    private static BootCatalog catalog(BootEntry... entries) {
        return new BootCatalog(1, List.of(entries));
    }

    private static BootContentSource contentSource(Map<BootEntryId, byte[]> contents) {
        return entry -> Optional.ofNullable(contents.get(entry.id()));
    }

    private static KernelCoordinator.KernelStartRequest startRequest(BootVolumeBinding binding,
                                                                     BootCatalog catalog,
                                                                     BootHardwareView hardware,
                                                                     UUID requester) {
        BootEntry entry = catalog.entries().get(0);
        BootHandoff handoff = BootHandoff.fromEntry(entry, binding, catalog.generation(), hardware).orElseThrow();
        KernelImage image = kernelImage();
        Map<BootEntryId, byte[]> contents = new HashMap<>();
        for (BootEntry e : catalog.entries()) {
            contents.put(e.id(), loaderPbc());
        }
        return new KernelCoordinator.KernelStartRequest(handoff, catalog, hardware, binding,
                contentSource(contents), image, image.contentHash(), moduleSource(), requester);
    }

    private static KernelCoordinator startCoordinator() {
        return KernelCoordinator.start(startRequest(BINDING, catalog(entry("alpha")), hardware(), OWNER));
    }

    private static void tickUntil(BooleanSupplier condition, KernelCoordinator coordinator, int maxTicks) {
        for (int i = 0; i < maxTicks && !condition.getAsBoolean(); i++) {
            coordinator.tick();
        }
    }

    private static boolean isTerminal(TaskStatus status) {
        return status == TaskStatus.COMPLETED || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED;
    }

    private static String startupJson(int abiVersion, String hardwareFp, String expectedFp, String owner) {
        return "{\"abi_version\":" + abiVersion + ",\"boot_generation\":1,\"hardware_fingerprint\":\""
                + hardwareFp + "\",\"expected_fingerprint\":\"" + expectedFp + "\",\"owner_id\":\"" + owner + "\"}";
    }

    /** Records bridge calls so guest-side policy can be asserted directly. */
    private static final class RecordingBridge implements VmDeviceBridge {
        final List<String> calls = new ArrayList<>();
        final List<String> panicCodes = new ArrayList<>();
        final ValueRuntime values = new ValueRuntime(new ResourceAccounting(1_000_000));

        @Override
        public boolean isKnownModule(String modulePath) {
            return KernelAbi.ABI_MODULE.equals(modulePath);
        }

        @Override
        public boolean isKnownFunction(String module, String function) {
            return KernelAbi.ABI_MODULE.equals(module) && KernelAbi.isKnownOperation(function);
        }

        @Override
        public VmDeviceResult invoke(String module, String function, List<Value> args) {
            calls.add(function);
            if (function.equals(KernelAbi.OP_PANIC) && args.size() > 1 && args.get(1) instanceof StringValue code) {
                panicCodes.add(code.value());
            }
            return switch (function) {
                case KernelAbi.OP_NEXT_REQUEST -> VmDeviceResult.success(values.string(""));
                case KernelAbi.OP_PROCESS_SPAWN -> VmDeviceResult.success(
                        values.integer(KernelAbi.ERR_INVALID_MODULE));
                default -> VmDeviceResult.success(values.integer(0));
            };
        }
    }

    private static RecordingBridge runKernelGuest(KernelImage image, String startupJson, int cycles) {
        KernelExecutionProfile profile = profile();
        Scheduler scheduler = new Scheduler(profile.toSchedulerProfile());
        RecordingBridge bridge = new RecordingBridge();
        ValueRuntime runtime = new ValueRuntime(new ResourceAccounting(1_000_000));
        PbcModule module = PbcCodec.decode(image.pbcBytes(), PbcVerificationProfile.defaults()).moduleOrThrow();
        TaskSnapshot registered = scheduler.register(module, profile.toVmExecutionProfile(),
                KernelAbi.ENTRY_MAIN, List.of(runtime.string(startupJson)), taskId -> bridge);
        assertNotEquals(TaskStatus.FAILED, registered.status(), "kernel registration failed");
        for (int i = 0; i < cycles; i++) {
            if (isTerminal(scheduler.task(registered.taskId()).status())) {
                break;
            }
            scheduler.advanceCycle(100_000);
        }
        return bridge;
    }

    // ========== A. Kernel guest ==========

    @Test
    void kernelSourceCompilesThroughCanonicalPipeline() {
        KernelImage image = kernelImage();
        assertEquals(KernelProvisioner.KERNEL_ID, image.id());
        assertEquals(64, image.contentHash().length());
        assertTrue(image.pbcBytes().length > 0);
        assertTrue(PbcCodec.decode(image.pbcBytes(), PbcVerificationProfile.defaults()).isSuccess());
    }

    @Test
    void kernelGuestReportsReadyOnValidStartup() {
        RecordingBridge bridge = runKernelGuest(kernelImage(),
                startupJson(KernelAbi.ABI_VERSION, FINGERPRINT, FINGERPRINT, OWNER.toString()), 2);
        assertTrue(bridge.calls.contains(KernelAbi.OP_READY), bridge.calls.toString());
        assertTrue(bridge.panicCodes.isEmpty(), bridge.panicCodes.toString());
    }

    @Test
    void kernelGuestPanicsOnInvalidAbiVersion() {
        RecordingBridge bridge = runKernelGuest(kernelImage(),
                startupJson(99, FINGERPRINT, FINGERPRINT, OWNER.toString()), 2);
        assertTrue(bridge.panicCodes.contains("INVALID_ABI_VERSION"), bridge.panicCodes.toString());
        assertFalse(bridge.calls.contains(KernelAbi.OP_READY), bridge.calls.toString());
    }

    @Test
    void kernelGuestPanicsOnStaleHardwareProfile() {
        RecordingBridge bridge = runKernelGuest(kernelImage(),
                startupJson(KernelAbi.ABI_VERSION, "fp-old", "fp-new", OWNER.toString()), 2);
        assertTrue(bridge.panicCodes.contains("STALE_HARDWARE_PROFILE"), bridge.panicCodes.toString());
    }

    @Test
    void kernelGuestPanicsOnEmptyOwner() {
        RecordingBridge bridge = runKernelGuest(kernelImage(),
                startupJson(KernelAbi.ABI_VERSION, FINGERPRINT, FINGERPRINT, ""), 2);
        assertTrue(bridge.panicCodes.contains("INVALID_OWNER"), bridge.panicCodes.toString());
    }

    @Test
    void kernelGuestEventLoopExecutesBoundedIterations() {
        RecordingBridge bridge = runKernelGuest(kernelImage(),
                startupJson(KernelAbi.ABI_VERSION, FINGERPRINT, FINGERPRINT, OWNER.toString()), 3);
        long nextRequests = bridge.calls.stream().filter(KernelAbi.OP_NEXT_REQUEST::equals).count();
        assertTrue(nextRequests >= 2, "guest event loop did not iterate: " + bridge.calls);
    }

    // ========== E. End-to-end through KernelCoordinator ==========

    @Test
    void kernelStartRegistersSessionAndBecomesReady() {
        KernelCoordinator coordinator = startCoordinator();
        assertEquals(KernelCoordinator.KernelStatus.STARTING, coordinator.kernelStatus());
        tickUntil(() -> coordinator.kernelStatus() == KernelCoordinator.KernelStatus.READY, coordinator, 10);
        assertEquals(KernelCoordinator.KernelStatus.READY, coordinator.kernelStatus());
        assertTrue(coordinator.diagnostics().stream().anyMatch(d -> d.contains("KERNEL_READY")));
        coordinator.shutdown();
    }

    @Test
    void endToEndSpawnRequestApprovedByGuestAndHost() {
        KernelCoordinator coordinator = startCoordinator();
        tickUntil(() -> coordinator.kernelStatus() == KernelCoordinator.KernelStatus.READY, coordinator, 10);
        assertTrue(coordinator.submitRequest(
                KernelRequest.processSpawn(1, "proc", "process_main", 1_048_576, 100_000)));
        tickUntil(() -> coordinator.responseFor(1).isPresent(), coordinator, 40);
        String response = coordinator.responseFor(1).orElseThrow();
        assertTrue(response.contains("approved"), response);
        assertTrue(response.contains("process_id"), response);
        tickUntil(() -> coordinator.processes().size() == 1
                && coordinator.processes().get(0).state() == ProcessState.TERMINATED, coordinator, 40);
        assertEquals(1, coordinator.processes().size());
        ProcessRecord record = coordinator.processes().get(0);
        assertEquals(record.processId().value(), record.schedulerTaskId());
        assertEquals(COMPUTER, record.computerId());
        assertEquals(OWNER, record.ownerId());
        coordinator.shutdown();
    }

    @Test
    void guestPolicyDeniesUnsupportedOperation() {
        KernelCoordinator coordinator = startedReadyCoordinator();
        assertTrue(coordinator.submitRequest(new KernelRequest(2, "reboot", "", "", 0, 0)));
        tickUntil(() -> coordinator.responseFor(2).isPresent(), coordinator, 40);
        assertTrue(coordinator.responseFor(2).orElseThrow().contains("unsupported_op"));
        coordinator.shutdown();
    }

    @Test
    void guestPolicyDeniesMemoryPolicy() {
        KernelCoordinator coordinator = startedReadyCoordinator();
        assertTrue(coordinator.submitRequest(
                KernelRequest.processSpawn(3, "proc", "process_main", 20_000_000, 100_000)));
        tickUntil(() -> coordinator.responseFor(3).isPresent(), coordinator, 40);
        assertTrue(coordinator.responseFor(3).orElseThrow().contains("memory_policy"));
        coordinator.shutdown();
    }

    @Test
    void guestPolicyDeniesInstructionPolicy() {
        KernelCoordinator coordinator = startedReadyCoordinator();
        assertTrue(coordinator.submitRequest(
                KernelRequest.processSpawn(4, "proc", "process_main", 1_048_576, 2_000_000)));
        tickUntil(() -> coordinator.responseFor(4).isPresent(), coordinator, 40);
        assertTrue(coordinator.responseFor(4).orElseThrow().contains("instruction_policy"));
        coordinator.shutdown();
    }

    @Test
    void guestPolicyDeniesEntryPointPolicy() {
        KernelCoordinator coordinator = startedReadyCoordinator();
        assertTrue(coordinator.submitRequest(
                KernelRequest.processSpawn(5, "proc", "", 1_048_576, 100_000)));
        tickUntil(() -> coordinator.responseFor(5).isPresent(), coordinator, 40);
        assertTrue(coordinator.responseFor(5).orElseThrow().contains("entry_point_policy"));
        coordinator.shutdown();
    }

    @Test
    void hostEnforcementRejectsUnknownModuleWithoutProcessRecord() {
        KernelCoordinator coordinator = startedReadyCoordinator();
        assertTrue(coordinator.submitRequest(
                KernelRequest.processSpawn(6, "missing-module", "process_main", 1_048_576, 100_000)));
        tickUntil(() -> coordinator.responseFor(6).isPresent(), coordinator, 40);
        assertTrue(coordinator.responseFor(6).orElseThrow().contains("host_enforcement"));
        assertTrue(coordinator.processes().isEmpty());
        coordinator.shutdown();
    }

    @Test
    void hostEnforcementRejectsInvalidEntryPointWithoutProcessRecord() {
        KernelCoordinator coordinator = startedReadyCoordinator();
        assertTrue(coordinator.submitRequest(
                KernelRequest.processSpawn(7, "proc", "no_such_function", 1_048_576, 100_000)));
        tickUntil(() -> coordinator.responseFor(7).isPresent(), coordinator, 40);
        assertTrue(coordinator.responseFor(7).orElseThrow().contains("host_enforcement"));
        assertTrue(coordinator.processes().isEmpty());
        coordinator.shutdown();
    }

    private static KernelCoordinator startedReadyCoordinator() {
        KernelCoordinator coordinator = startCoordinator();
        tickUntil(() -> coordinator.kernelStatus() == KernelCoordinator.KernelStatus.READY, coordinator, 10);
        assertEquals(KernelCoordinator.KernelStatus.READY, coordinator.kernelStatus());
        return coordinator;
    }

    @Test
    void boundedRequestQueueRejectsOverflow() {
        KernelCoordinator coordinator = startCoordinator();
        for (int i = 1; i <= KernelCoordinator.MAX_QUEUED_REQUESTS; i++) {
            assertTrue(coordinator.submitRequest(
                    KernelRequest.processSpawn(i, "proc", "process_main", 1_048_576, 100_000)));
        }
        assertFalse(coordinator.submitRequest(
                KernelRequest.processSpawn(999, "proc", "process_main", 1_048_576, 100_000)));
        coordinator.shutdown();
    }

    @Test
    void tickExecutionIsBounded() {
        KernelCoordinator coordinator = startCoordinator();
        for (int i = 0; i < 10; i++) {
            coordinator.tick();
        }
        long instructions = coordinator.totalInstructions();
        assertTrue(instructions > 0);
        assertTrue(instructions <= 10L * 100_000, "tick work not bounded: " + instructions);
        coordinator.shutdown();
    }

    @Test
    void terminateKernelAfterReadyIsIdempotent() {
        KernelCoordinator coordinator = startedReadyCoordinator();
        assertTrue(coordinator.terminateKernel());
        tickUntil(() -> coordinator.kernelStatus() == KernelCoordinator.KernelStatus.TERMINATED, coordinator, 10);
        assertEquals(KernelCoordinator.KernelStatus.TERMINATED, coordinator.kernelStatus());
        assertFalse(coordinator.terminateKernel(), "repeated termination must be safe");
        coordinator.shutdown();
    }

    @Test
    void shutdownCleansUpKernelAndProcesses() {
        KernelCoordinator coordinator = startedReadyCoordinator();
        assertTrue(coordinator.submitRequest(
                KernelRequest.processSpawn(8, "looper", "process_main", 1_048_576, 1_000_000)));
        tickUntil(() -> coordinator.responseFor(8).isPresent(), coordinator, 40);
        assertTrue(coordinator.responseFor(8).orElseThrow().contains("approved"));
        tickUntil(() -> !coordinator.processes().isEmpty(), coordinator, 20);
        coordinator.shutdown();
        assertEquals(KernelCoordinator.KernelStatus.TERMINATED, coordinator.kernelStatus());
        assertTrue(coordinator.processes().stream().allMatch(r ->
                r.state() == ProcessState.TERMINATED || r.state() == ProcessState.FAILED),
                coordinator.processes().toString());
    }

    // ========== F. Startup validation / security ==========

    @Test
    void startRejectsNonOwnerRequester() {
        assertThrows(KernelException.class, () -> KernelCoordinator.start(
                startRequest(BINDING, catalog(entry("alpha")), hardware(), UUID.randomUUID())));
    }

    @Test
    void startRejectsStaleHandoff() {
        BootEntry entry = entry("alpha");
        BootHandoff staleHandoff = BootHandoff.fromEntry(entry, BINDING, 1, hardware()).orElseThrow();
        BootCatalog currentCatalog = new BootCatalog(2, List.of(entry));
        KernelImage image = kernelImage();
        KernelCoordinator.KernelStartRequest request = new KernelCoordinator.KernelStartRequest(
                staleHandoff, currentCatalog, hardware(), BINDING,
                contentSource(Map.of(entry.id(), loaderPbc())), image, image.contentHash(),
                moduleSource(), OWNER);
        KernelException error = assertThrows(KernelException.class, () -> KernelCoordinator.start(request));
        assertEquals("HANDOFF_REVALIDATION_FAILED", error.code());
    }

    @Test
    void startRejectsTamperedKernelImage() {
        KernelCoordinator.KernelStartRequest request = startRequest(BINDING, catalog(entry("alpha")),
                hardware(), OWNER);
        KernelCoordinator.KernelStartRequest tampered = new KernelCoordinator.KernelStartRequest(
                request.handoff(), request.catalog(), request.hardware(), request.binding(),
                request.contentSource(), request.kernelImage(), "0".repeat(64),
                request.moduleSource(), request.requesterId());
        KernelException error = assertThrows(KernelException.class, () -> KernelCoordinator.start(tampered));
        assertEquals("KERNEL_IMAGE_INTEGRITY", error.code());
    }

    @Test
    void startRejectsKernelWithoutEntryPoint() {
        SourceCompilationResult result = SourceCompiler.compile("def other_main():\n    return 0\n",
                "kernel-no-entry", profile().toVmExecutionProfile());
        assertTrue(result.success(), result.diagnostics().toString());
        byte[] pbc = result.pbc();
        KernelImage image = new KernelImage("test-kernel", "1.0.0",
                KernelProvisioner.sha256Hex(pbc), pbc);
        KernelCoordinator.KernelStartRequest base = startRequest(BINDING, catalog(entry("alpha")),
                hardware(), OWNER);
        KernelCoordinator.KernelStartRequest request = new KernelCoordinator.KernelStartRequest(
                base.handoff(), base.catalog(), base.hardware(), base.binding(), base.contentSource(),
                image, image.contentHash(), base.moduleSource(), base.requesterId());
        KernelException error = assertThrows(KernelException.class, () -> KernelCoordinator.start(request));
        assertEquals("KERNEL_ENTRY_POINT_INVALID", error.code());
    }

    @Test
    void kernelProfileEnforcesCapabilityAllowlistAndBounds() {
        assertThrows(IllegalArgumentException.class, () -> new KernelExecutionProfile(COMPUTER,
                Set.of(dev.powerup.runtime.device.Capability.SYSTEM, dev.powerup.runtime.device.Capability.NETWORK),
                1024, 1000, 4, 1000, FINGERPRINT));
        assertThrows(IllegalArgumentException.class, () -> new KernelExecutionProfile(COMPUTER,
                Set.of(), 0, 1000, 4, 1000, FINGERPRINT));
        assertThrows(IllegalArgumentException.class, () -> new KernelExecutionProfile(COMPUTER,
                Set.of(), 1024, 1_000_000, 4, 1000, FINGERPRINT));
        KernelExecutionProfile profile = profile();
        assertEquals(Set.of(dev.powerup.runtime.device.Capability.SYSTEM,
                dev.powerup.runtime.device.Capability.TIME), profile.supportedCapabilities());
        assertEquals(268_435_456L, KernelExecutionProfile.MAX_COMPUTER_RAM_BYTES);
    }

    @Test
    void perComputerIsolationAndStaleSessionSafety() {
        KernelCoordinator first = startCoordinator();
        KernelCoordinator second = KernelCoordinator.start(
                startRequest(OTHER_BINDING, catalog(entry("alpha")), hardware(), OWNER));
        tickUntil(() -> first.kernelStatus() == KernelCoordinator.KernelStatus.READY, first, 10);
        assertTrue(first.terminateKernel());
        tickUntil(() -> first.kernelStatus() == KernelCoordinator.KernelStatus.TERMINATED, first, 10);
        assertNotEquals(KernelCoordinator.KernelStatus.TERMINATED, second.kernelStatus());
        assertTrue(second.processes().isEmpty());
        first.shutdown();
        second.shutdown();
    }

    // ========== C. Process model (direct ProcessManager) ==========

    private static ProcessManager newProcessManager(Scheduler scheduler) {
        return new ProcessManager(scheduler, moduleSource(), profile(), COMPUTER, OWNER);
    }

    @Test
    void processIdEqualsCanonicalSchedulerTaskId() {
        Scheduler scheduler = new Scheduler(profile().toSchedulerProfile());
        ProcessManager manager = newProcessManager(scheduler);
        long processId = manager.spawn("proc", "process_main", 1_048_576, 100_000);
        assertTrue(processId > 0);
        ProcessRecord record = manager.inspect(processId).orElseThrow();
        assertEquals(processId, record.processId().value());
        assertEquals(record.processId().value(), record.schedulerTaskId());
        assertEquals(ProcessState.RUNNABLE, record.state());
    }

    @Test
    void spawnCapacityExceeded() {
        Scheduler scheduler = new Scheduler(profile().toSchedulerProfile());
        ProcessManager manager = newProcessManager(scheduler);
        for (int i = 0; i < ProcessManager.MAX_PROCESSES; i++) {
            assertTrue(manager.spawn("proc", "process_main", 1_048_576, 100_000) > 0);
        }
        assertEquals(KernelAbi.ERR_PROCESS_LIMIT_EXCEEDED,
                manager.spawn("proc", "process_main", 1_048_576, 100_000));
        assertEquals(ProcessManager.MAX_PROCESSES, manager.records().size());
    }

    @Test
    void spawnRejectsInvalidBudgets() {
        Scheduler scheduler = new Scheduler(profile().toSchedulerProfile());
        ProcessManager manager = newProcessManager(scheduler);
        assertEquals(KernelAbi.ERR_MEMORY_LIMIT_EXCEEDED,
                manager.spawn("proc", "process_main", 0, 100_000));
        assertEquals(KernelAbi.ERR_MEMORY_LIMIT_EXCEEDED,
                manager.spawn("proc", "process_main", 20_000_000, 100_000));
        assertEquals(KernelAbi.ERR_INSTRUCTION_LIMIT_EXCEEDED,
                manager.spawn("proc", "process_main", 1_048_576, 0));
        assertEquals(KernelAbi.ERR_INSTRUCTION_LIMIT_EXCEEDED,
                manager.spawn("proc", "process_main", 1_048_576, 2_000_000));
        assertTrue(manager.records().isEmpty());
    }

    @Test
    void memoryAndInstructionLimitFailuresAreIndependent() {
        Scheduler scheduler = new Scheduler(profile().toSchedulerProfile());
        ProcessManager manager = newProcessManager(scheduler);
        // Memory violation with a valid instruction budget.
        assertEquals(KernelAbi.ERR_MEMORY_LIMIT_EXCEEDED,
                manager.spawn("proc", "process_main", ProcessManager.MAX_PROCESS_MEMORY_BYTES + 1, 100_000));
        // Instruction violation with a valid memory budget.
        assertEquals(KernelAbi.ERR_INSTRUCTION_LIMIT_EXCEEDED,
                manager.spawn("proc", "process_main", 1_048_576, ProcessManager.MAX_PROCESS_INSTRUCTIONS + 1));
        // Both within bounds succeeds and is classified as a process, not an error.
        assertTrue(manager.spawn("proc", "process_main", 1_048_576, 100_000) > 0);
        assertEquals(1, manager.records().size());
        // The ABI codes are stable, distinct, and do not reuse existing meanings.
        assertEquals(-5, KernelAbi.ERR_MEMORY_LIMIT_EXCEEDED);
        assertEquals(-11, KernelAbi.ERR_INSTRUCTION_LIMIT_EXCEEDED);
        assertNotEquals(KernelAbi.ERR_MEMORY_LIMIT_EXCEEDED, KernelAbi.ERR_INSTRUCTION_LIMIT_EXCEEDED);
    }

    @Test
    void spawnRejectsUnknownModuleAtomically() {
        Scheduler scheduler = new Scheduler(profile().toSchedulerProfile());
        ProcessManager manager = newProcessManager(scheduler);
        assertEquals(KernelAbi.ERR_INVALID_MODULE,
                manager.spawn("missing-module", "process_main", 1_048_576, 100_000));
        assertTrue(manager.records().isEmpty());
        assertEquals(0, scheduler.statistics().activeTasks());
    }

    @Test
    void spawnRejectsInvalidEntryPointAtomically() {
        Scheduler scheduler = new Scheduler(profile().toSchedulerProfile());
        ProcessManager manager = newProcessManager(scheduler);
        assertEquals(KernelAbi.ERR_INVALID_ENTRY_POINT,
                manager.spawn("proc", "no_such_function", 1_048_576, 100_000));
        assertTrue(manager.records().isEmpty());
        assertEquals(0, scheduler.statistics().activeTasks());
    }

    @Test
    void cancelProcessReachesTerminalCleanup() {
        Scheduler scheduler = new Scheduler(profile().toSchedulerProfile());
        ProcessManager manager = newProcessManager(scheduler);
        long processId = manager.spawn("looper", "process_main", 1_048_576, 1_000_000);
        assertTrue(processId > 0);
        for (int i = 0; i < 5; i++) {
            scheduler.advanceCycle(1_000);
        }
        assertTrue(manager.cancel(processId));
        assertEquals(ProcessState.TERMINATING, manager.inspect(processId).orElseThrow().state());
        for (int i = 0; i < 10; i++) {
            scheduler.advanceCycle(1_000);
            manager.reconcile();
        }
        ProcessRecord record = manager.inspect(processId).orElseThrow();
        assertEquals(ProcessState.TERMINATED, record.state());
        assertFalse(manager.cancel(processId), "repeated cancellation must be safe");
        assertThrows(RuntimeException.class, () -> scheduler.task(record.schedulerTaskId()));
    }

    @Test
    void memoryUsageReportingIsHostAuthoritative() {
        Scheduler scheduler = new Scheduler(profile().toSchedulerProfile());
        ProcessManager manager = newProcessManager(scheduler);
        assertEquals(scheduler.memoryUsageBytes(), manager.memoryUsage(0));
        assertEquals(-1, manager.memoryUsage(999_999));
        long processId = manager.spawn("proc", "process_main", 1_048_576, 100_000);
        assertTrue(manager.memoryUsage(processId) >= 0);
        assertEquals(-1, manager.memoryUsage(-5));
    }

    @Test
    void suspendResumeAreExplicitlyUnsupported() {
        assertTrue(KernelAbi.operations().stream().noneMatch(op ->
                op.contains("suspend") || op.contains("resume")));
        assertEquals(ProcessState.SUSPENDED, ProcessState.valueOf("SUSPENDED"));
    }

    // ========== B. ABI codec and persistence ==========

    private static KernelRecordCodec.KernelPersistentState sampleState(long generation) {
        KernelRecordCodec.KernelIdentity identity = new KernelRecordCodec.KernelIdentity(
                KernelProvisioner.KERNEL_ID, KernelProvisioner.KERNEL_VERSION, "a".repeat(64),
                KernelAbi.ABI_VERSION, KernelAbi.ENTRY_MAIN);
        ProcessRecord first = new ProcessRecord(ProcessId.of(101), "proc", "process_main",
                COMPUTER, OWNER, ProcessState.RUNNABLE, 101, List.of());
        ProcessRecord second = new ProcessRecord(ProcessId.of(102), "looper", "process_main",
                COMPUTER, OWNER, ProcessState.TERMINATING, 102, List.of("CANCELLED: cancelled"));
        return new KernelRecordCodec.KernelPersistentState(generation, Optional.of(identity),
                List.of(first, second));
    }

    @Test
    void codecRoundTripAndDeterministicEncoding() {
        KernelRecordCodec.KernelPersistentState state = sampleState(7);
        byte[] encoded = KernelRecordCodec.encode(state);
        assertArrayEquals(encoded, KernelRecordCodec.encode(state));
        assertEquals(state, KernelRecordCodec.decode(encoded));
    }

    @Test
    void codecRejectsTruncationTrailingDataAndCorruption() {
        byte[] encoded = KernelRecordCodec.encode(sampleState(1));
        assertThrows(IllegalArgumentException.class,
                () -> KernelRecordCodec.decode(Arrays.copyOf(encoded, encoded.length - 10)));
        byte[] trailing = Arrays.copyOf(encoded, encoded.length + 1);
        assertThrows(IllegalArgumentException.class, () -> KernelRecordCodec.decode(trailing));
        byte[] corrupt = encoded.clone();
        corrupt[20] ^= 0x5A;
        assertThrows(IllegalArgumentException.class, () -> KernelRecordCodec.decode(corrupt));
        assertThrows(IllegalArgumentException.class, () -> KernelRecordCodec.decode(new byte[10]));
    }

    @Test
    void codecRejectsUnsupportedVersionAndBadMagic() {
        assertThrows(IllegalArgumentException.class,
                () -> KernelRecordCodec.decode(seal(header(9, 0, 1))));
        byte[] badMagic = header(1, 0, 1);
        badMagic[0] = 'X';
        assertThrows(IllegalArgumentException.class, () -> KernelRecordCodec.decode(seal(badMagic)));
    }

    @Test
    void codecRejectsDuplicateProcessIds() {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.writeBytes(header(1, 2, 1));
        body.writeBytes(manualProcessRecord(101));
        body.writeBytes(manualProcessRecord(101));
        assertThrows(IllegalArgumentException.class, () -> KernelRecordCodec.decode(seal(body.toByteArray())));
    }

    @Test
    void stateRejectsDuplicateProcessIds() {
        ProcessRecord record = new ProcessRecord(ProcessId.of(101), "proc", "process_main",
                COMPUTER, OWNER, ProcessState.RUNNABLE, 101, List.of());
        assertThrows(IllegalArgumentException.class, () -> new KernelRecordCodec.KernelPersistentState(
                1, Optional.empty(), List.of(record, record)));
    }

    private static byte[] header(int version, int recordCount, long generation) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write('K');
        out.write('P');
        out.write('R');
        out.write('1');
        out.write(version);
        out.write(0);
        out.write((recordCount >>> 8) & 0xFF);
        out.write(recordCount & 0xFF);
        for (int shift = 56; shift >= 0; shift -= 8) {
            out.write((int) (generation >>> shift) & 0xFF);
        }
        return out.toByteArray();
    }

    private static byte[] manualProcessRecord(long processId) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(2);
        writeU64(out, processId);
        writeText(out, "proc");
        writeText(out, "process_main");
        writeU64(out, COMPUTER.getMostSignificantBits());
        writeU64(out, COMPUTER.getLeastSignificantBits());
        writeU64(out, OWNER.getMostSignificantBits());
        writeU64(out, OWNER.getLeastSignificantBits());
        out.write(3);
        writeU64(out, processId);
        out.write(0);
        out.write(0);
        return out.toByteArray();
    }

    private static void writeText(ByteArrayOutputStream out, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.write((bytes.length >>> 8) & 0xFF);
        out.write(bytes.length & 0xFF);
        out.writeBytes(bytes);
    }

    private static void writeU64(ByteArrayOutputStream out, long value) {
        for (int shift = 56; shift >= 0; shift -= 8) {
            out.write((int) (value >>> shift) & 0xFF);
        }
    }

    private static byte[] seal(byte[] body) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.writeBytes(body);
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(body);
            out.writeBytes(hash);
            CRC32 crc = new CRC32();
            crc.update(body);
            crc.update(hash);
            long value = crc.getValue();
            out.write((int) value & 0xFF);
            out.write((int) (value >>> 8) & 0xFF);
            out.write((int) (value >>> 16) & 0xFF);
            out.write((int) (value >>> 24) & 0xFF);
            return out.toByteArray();
        } catch (java.security.NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    @Test
    void storeRoundTripAndGenerationChecks() {
        StorageBackend backend = new InMemoryStorageBackend();
        KernelProcessStore store = new KernelProcessStore(backend, BINDING);
        assertEquals(KernelProcessStore.KernelStateLoadResult.Status.MISSING, store.load().status());
        assertTrue(store.store(sampleState(1), 0).stored());
        assertEquals(1, store.currentGeneration());
        assertEquals(sampleState(1), store.load().state().orElseThrow());
        KernelProcessStore.KernelStateStoreResult conflict = store.store(sampleState(2), 0);
        assertFalse(conflict.stored());
        assertEquals(sampleState(1), store.load().state().orElseThrow());
        assertTrue(store.store(sampleState(2), 1).stored());
        assertEquals(2, store.currentGeneration());
        assertEquals(sampleState(2), store.load().state().orElseThrow());
    }

    @Test
    void storeFailedWritePreservesPreviousCommittedState() {
        StorageBackend backend = new InMemoryStorageBackend();
        KernelProcessStore store = new KernelProcessStore(backend, BINDING);
        assertTrue(store.store(sampleState(1), 0).stored());
        KernelProcessStore.KernelStateStoreResult conflict = store.store(sampleState(3), 0);
        assertFalse(conflict.stored());
        assertEquals(sampleState(1), store.load().state().orElseThrow());
    }

    @Test
    void storeLoadMissingAndCorruptAreExplicit() {
        StorageBackend fresh = new InMemoryStorageBackend();
        KernelProcessStore store = new KernelProcessStore(fresh, BINDING);
        assertEquals(KernelProcessStore.KernelStateLoadResult.Status.MISSING, store.load().status());
        StorageBackend corruptBackend = new InMemoryStorageBackend();
        corruptBackend.write(KernelProcessStore.STATE_RECORD, new byte[]{1, 2, 3});
        KernelProcessStore corruptStore = new KernelProcessStore(corruptBackend, BINDING);
        assertEquals(KernelProcessStore.KernelStateLoadResult.Status.CORRUPT, corruptStore.load().status());
    }

    @Test
    void storeCrossComputerIsolation() {
        KernelProcessStore first = new KernelProcessStore(new InMemoryStorageBackend(), BINDING);
        KernelProcessStore second = new KernelProcessStore(new InMemoryStorageBackend(), OTHER_BINDING);
        assertTrue(first.store(sampleState(1), 0).stored());
        assertEquals(KernelProcessStore.KernelStateLoadResult.Status.MISSING, second.load().status());
        assertEquals(BINDING, first.binding());
        assertEquals(OTHER_BINDING, second.binding());
    }

    // ========== G. Boot state integration ==========

    @Test
    void bootStateMachineKernelInitTransitions() {
        BootStateMachine machine = new BootStateMachine(BootSelectionPolicy.defaults());
        machine.powerOn();
        machine.firmwareLoaded();
        machine.postPassed();
        machine.catalogScanned(true);
        machine.bootloaderStarted();
        BootEntry entry = entry("alpha");
        BootHandoff handoff = BootHandoff.fromEntry(entry, BINDING, 1, hardware()).orElseThrow();
        machine.selectionCompleted(handoff);
        assertEquals(BootState.OS_LOADER, machine.state());
        machine.kernelStarted();
        assertEquals(BootState.KERNEL_INIT, machine.state());
        machine.kernelReady("KERNEL_READY");
        assertEquals(BootState.KERNEL_INIT, machine.state());
        machine.kernelFailed("KERNEL_PANIC", "test panic", false);
        assertEquals(BootState.FAULT, machine.state());
    }

    @Test
    void bootStateMachineRejectsInvalidKernelTransitions() {
        BootStateMachine machine = new BootStateMachine(BootSelectionPolicy.defaults());
        assertThrows(BootException.class, machine::kernelStarted);
        machine.powerOn();
        assertThrows(BootException.class, () -> machine.kernelReady("x"));
    }

    @Test
    void kernelFailureCanEnterRecoveryWhenAvailable() {
        BootStateMachine machine = new BootStateMachine(BootSelectionPolicy.defaults());
        machine.powerOn();
        machine.firmwareLoaded();
        machine.postPassed();
        machine.catalogScanned(true);
        machine.bootloaderStarted();
        BootEntry entry = entry("alpha");
        BootHandoff handoff = BootHandoff.fromEntry(entry, BINDING, 1, hardware()).orElseThrow();
        machine.selectionCompleted(handoff);
        machine.kernelStarted();
        machine.kernelFailed("KERNEL_PANIC", "test panic", true);
        assertEquals(BootState.RECOVERY, machine.state());
    }

    // ========== H. Adversarial security remediation: PBC-to-module execution invariant ==========

    private static KernelCoordinator.KernelStartRequest requestWithImage(KernelImage image, String expectedHash) {
        KernelCoordinator.KernelStartRequest base = startRequest(BINDING, catalog(entry("alpha")),
                hardware(), OWNER);
        return new KernelCoordinator.KernelStartRequest(
                base.handoff(), base.catalog(), base.hardware(), base.binding(), base.contentSource(),
                image, expectedHash, base.moduleSource(), base.requesterId());
    }

    private static KernelImage imageFromSource(String programId, String source) {
        SourceCompilationResult result = SourceCompiler.compile(source, programId,
                profile().toVmExecutionProfile());
        assertTrue(result.success(), result.diagnostics().toString());
        byte[] pbc = result.pbc();
        return new KernelImage(programId, "1.0.0", KernelProvisioner.sha256Hex(pbc), pbc);
    }

    @Test
    void mismatchedModuleCombinationIsImpossibleByConstruction() {
        // The KernelImage record must not carry an independently supplied PbcModule:
        // pairing valid PBC bytes with a different module object must be impossible.
        java.lang.reflect.RecordComponent[] components = KernelImage.class.getRecordComponents();
        assertEquals(4, components.length);
        for (java.lang.reflect.RecordComponent component : components) {
            assertNotEquals(PbcModule.class, component.getType(),
                    "KernelImage must not carry a PbcModule component: " + component.getName());
        }
        for (java.lang.reflect.Method method : KernelImage.class.getDeclaredMethods()) {
            assertNotEquals(PbcModule.class, method.getReturnType(),
                    "KernelImage must not expose a PbcModule: " + method.getName());
        }
        // Compile two distinguishable modules; the image can only ever be built from bytes.
        KernelImage first = imageFromSource("kernel-A", "def kernel_main(startup_json):\n    return 0\n");
        KernelImage second = imageFromSource("kernel-B",
                "def kernel_main(startup_json):\n    powerup.kernel.panic(1, \"MARKER_MODULE_B\")\n    return -3\n");
        assertFalse(java.util.Arrays.equals(first.pbcBytes(), second.pbcBytes()));
    }

    @Test
    void exactDecodedModuleIsWhatExecutes() {
        // A distinguishable marker kernel: if the scheduler executed any module other than
        // the one decoded from this image's verified PBC bytes, the MARKER_MODULE_B panic
        // diagnostic could not appear.
        KernelImage marker = imageFromSource("kernel-marker",
                "def kernel_main(startup_json):\n    powerup.kernel.panic(1, \"MARKER_MODULE_B\")\n    return -3\n");
        KernelCoordinator coordinator = KernelCoordinator.start(requestWithImage(marker, marker.contentHash()));
        tickUntil(() -> coordinator.kernelStatus() == KernelCoordinator.KernelStatus.FAILED, coordinator, 10);
        assertEquals(KernelCoordinator.KernelStatus.FAILED, coordinator.kernelStatus());
        assertTrue(coordinator.diagnostics().stream().anyMatch(d -> d.contains("MARKER_MODULE_B")),
                coordinator.diagnostics().toString());
        coordinator.shutdown();
    }

    @Test
    void tamperedPbcBytesAreRejectedBeforeRegistration() {
        KernelImage valid = kernelImage();
        byte[] original = valid.pbcBytes();
        byte[] tampered = original.clone();
        tampered[tampered.length / 2] ^= 0x5A;
        // Claim the original hash while carrying tampered bytes.
        KernelImage forged = new KernelImage(valid.id(), valid.version(), valid.contentHash(), tampered);
        KernelException error = assertThrows(KernelException.class,
                () -> KernelCoordinator.start(requestWithImage(forged, valid.contentHash())));
        assertEquals("KERNEL_IMAGE_INTEGRITY", error.code());
    }

    @Test
    void malformedTruncatedAndCorruptPbcAreRejectedBeforeRegistration() {
        KernelImage valid = kernelImage();
        byte[] pbc = valid.pbcBytes();
        // Garbage bytes with a self-consistent hash pass integrity but fail canonical decode.
        byte[] garbage = "not-a-pbc-module".getBytes(StandardCharsets.UTF_8);
        KernelImage garbageImage = new KernelImage("garbage", "1.0.0",
                KernelProvisioner.sha256Hex(garbage), garbage);
        KernelException garbageError = assertThrows(KernelException.class,
                () -> KernelCoordinator.start(requestWithImage(garbageImage, garbageImage.contentHash())));
        assertEquals("KERNEL_PBC_INVALID", garbageError.code());
        // Truncated PBC.
        byte[] truncated = new byte[pbc.length / 2];
        System.arraycopy(pbc, 0, truncated, 0, truncated.length);
        KernelImage truncatedImage = new KernelImage("truncated", "1.0.0",
                KernelProvisioner.sha256Hex(truncated), truncated);
        KernelException truncatedError = assertThrows(KernelException.class,
                () -> KernelCoordinator.start(requestWithImage(truncatedImage, truncatedImage.contentHash())));
        assertEquals("KERNEL_PBC_INVALID", truncatedError.code());
        // Corrupted PBC (decode checksum detects the modification).
        byte[] corrupted = pbc.clone();
        corrupted[pbc.length / 2] ^= 0x5A;
        KernelImage corruptedImage = new KernelImage("corrupted", "1.0.0",
                KernelProvisioner.sha256Hex(corrupted), corrupted);
        KernelException corruptedError = assertThrows(KernelException.class,
                () -> KernelCoordinator.start(requestWithImage(corruptedImage, corruptedImage.contentHash())));
        assertEquals("KERNEL_PBC_INVALID", corruptedError.code());
    }

    @Test
    void defensiveCopiesPreventByteArrayAliasAttacks() {
        KernelImage valid = kernelImage();
        byte[] authoritative = valid.pbcBytes();
        // Mutating the caller's original array after construction must not alter the image.
        byte[] callerArray = valid.pbcBytes();
        KernelImage copy = new KernelImage(valid.id(), valid.version(), valid.contentHash(), callerArray);
        callerArray[0] ^= 0xFF;
        assertArrayEquals(authoritative, copy.pbcBytes());
        // Mutating an array returned by the accessor must not alter the image either.
        byte[] leaked = copy.pbcBytes();
        leaked[0] ^= 0xFF;
        assertArrayEquals(authoritative, copy.pbcBytes());
        // Behavioral: start from an image whose caller array was mutated after construction;
        // the authoritative bytes are unchanged, so startup still reaches READY.
        byte[] mutable = valid.pbcBytes();
        KernelImage image = new KernelImage(valid.id(), valid.version(), valid.contentHash(), mutable);
        mutable[10] ^= 0xFF;
        KernelCoordinator coordinator = KernelCoordinator.start(requestWithImage(image, valid.contentHash()));
        tickUntil(() -> coordinator.kernelStatus() == KernelCoordinator.KernelStatus.READY, coordinator, 10);
        assertEquals(KernelCoordinator.KernelStatus.READY, coordinator.kernelStatus());
        coordinator.shutdown();
    }

    @Test
    void entryPointValidationInspectsTheDecodedAuthoritativeModule() {
        // A PBC whose only function is a differently-cased entry name must be rejected:
        // the entry-point check runs against the module decoded from the image bytes.
        KernelImage wrongCase = imageFromSource("kernel-wrong-case",
                "def Kernel_main(startup_json):\n    return 0\n");
        KernelException error = assertThrows(KernelException.class,
                () -> KernelCoordinator.start(requestWithImage(wrongCase, wrongCase.contentHash())));
        assertEquals("KERNEL_ENTRY_POINT_INVALID", error.code());
        // Positive control: the real kernel image (kernel_main present) starts and becomes ready.
        KernelImage valid = kernelImage();
        KernelCoordinator coordinator = KernelCoordinator.start(requestWithImage(valid, valid.contentHash()));
        tickUntil(() -> coordinator.kernelStatus() == KernelCoordinator.KernelStatus.READY, coordinator, 10);
        assertEquals(KernelCoordinator.KernelStatus.READY, coordinator.kernelStatus());
        coordinator.shutdown();
    }
}
