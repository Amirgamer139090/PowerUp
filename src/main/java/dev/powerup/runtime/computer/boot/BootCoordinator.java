package dev.powerup.runtime.computer.boot;

import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.vm.VmExecutionResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Host-side guest-bootloader coordinator. Executes the real Power Up! bootloader
 * through the canonical Scheduler and VM with a restricted profile, using the
 * proven OS-2 lifecycle strategy:
 * <ul>
 *   <li>one per-computer monitor guards registration, tick advancement,
 *       termination, shutdown, inspection, and final-state publication;</li>
 *   <li>terminal results are preserved — termination never overwrites a real
 *       selection result with a fabricated state;</li>
 *   <li>non-terminal tasks are cancelled and finalized through the normal bounded
 *       scheduler path into a real terminal snapshot (cancellation-pending
 *       fallback otherwise — no invented result);</li>
 *   <li>stale session operations cannot overwrite a newer session's final state.</li>
 * </ul>
 *
 * <p>Startup returns a registered/pending state; it never falsely reports a
 * successful OS boot. The guest performs selection policy; the host validates
 * every entry, revalidates the guest's selection, and only then produces a
 * {@link BootHandoff}.
 */
public final class BootCoordinator {
    private static final long TICK_INSTRUCTION_BUDGET = 100_000;
    private static final int MAX_CANCELLATION_FINALIZE_CYCLES = 4;

    private final BootloaderImage bootloader;
    private final BootSelectionPolicy policy;
    private final ConcurrentHashMap<UUID, BootSession> activeSessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, BootSessionState> finalStates = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Object> computerLocks = new ConcurrentHashMap<>();

    public BootCoordinator(BootloaderImage bootloader, BootSelectionPolicy policy) {
        this.bootloader = Objects.requireNonNull(bootloader, "bootloader");
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    private Object lockFor(UUID computerId) {
        return computerLocks.computeIfAbsent(computerId, k -> new Object());
    }

    /** Starts guest bootloader execution for one computer. Returns pending/registered or a failure. */
    public BootStartupResult startBoot(BootStartRequest request) {
        Objects.requireNonNull(request, "request");
        UUID computerId = request.binding().computerId();

        BootSession placeholder = new BootSession(computerId, request.binding(), null, -1, null, null, null, null);
        if (activeSessions.putIfAbsent(computerId, placeholder) != null) {
            return BootStartupResult.failure(BootStartupStatus.DUPLICATE_SESSION,
                    List.of(BootFailureDiagnostic.of("DUPLICATE_SESSION", "A boot session is already active")));
        }
        try {
            if (!request.binding().ownerId().equals(request.requesterId())) {
                activeSessions.remove(computerId, placeholder);
                return BootStartupResult.failure(BootStartupStatus.NOT_OWNER,
                        List.of(BootFailureDiagnostic.of("NOT_OWNER", "Requester does not own this boot volume")));
            }
            BootCatalogValidationResult catalogValidation = request.catalog().validate();
            if (!catalogValidation.valid()) {
                activeSessions.remove(computerId, placeholder);
                return BootStartupResult.failure(BootStartupStatus.INVALID_CATALOG, catalogValidation.diagnostics());
            }

            // Host root-of-trust validation of every entry before guest selection.
            List<BootEntryValidator.Candidate> candidates = BootEntryValidator.validate(
                    request.catalog(), request.hardware(), request.contentSource());
            String candidateJson = BootEntryValidator.toJson(candidates);

            BootloaderExecutionProfile profile = BootloaderExecutionProfile.createForComputer(
                    computerId, request.hardware().fingerprint());
            Scheduler scheduler = new Scheduler(profile.toSchedulerProfile());
            ValueRuntime runtime = new ValueRuntime(new ResourceAccounting(policy.maxBootAttempts() * 1_000_000L));
            BootSelectionRequest selection = request.selection();
            List<Value> args = List.of(
                    runtime.string(candidateJson),
                    runtime.string(selection.manualEntry().map(BootEntryId::value).orElse("")),
                    runtime.integer(selection.manualActive() ? 1 : 0),
                    runtime.integer(selection.recoveryRequested() ? 1 : 0),
                    runtime.integer(selection.elapsedTicks()),
                    runtime.integer(selection.timeoutTicks()));
            TaskSnapshot registered = scheduler.register(
                    bootloader.module(), profile.toVmExecutionProfile(), BootloaderProvisioner.ENTRY_POINT, args);
            if (registered.status() == TaskStatus.FAILED) {
                activeSessions.remove(computerId, placeholder);
                return BootStartupResult.failure(BootStartupStatus.FAILED,
                        registered.diagnostics().stream()
                                .map(d -> BootFailureDiagnostic.of(d.code(), d.message()))
                                .toList());
            }

            BootSession session = new BootSession(computerId, request.binding(), scheduler,
                    registered.taskId(), profile, request.catalog(), candidates, request.hardware());
            synchronized (lockFor(computerId)) {
                if (!activeSessions.replace(computerId, placeholder, session)) {
                    scheduler.cancel(registered.taskId());
                    return BootStartupResult.failure(BootStartupStatus.FAILED,
                            List.of(BootFailureDiagnostic.of("SESSION_SUPERSEDED",
                                    "The boot session was terminated during startup")));
                }
                finalStates.remove(computerId);
            }
            return BootStartupResult.registered();
        } catch (RuntimeException error) {
            activeSessions.remove(computerId, placeholder);
            return BootStartupResult.failure(BootStartupStatus.FAILED,
                    List.of(BootFailureDiagnostic.of("RUNTIME_ERROR", error.getMessage())));
        }
    }

    /** Advances all active boot sessions by one bounded tick. */
    public void tickBoot() {
        for (BootSession session : activeSessions.values()) {
            if (session.scheduler == null) continue;
            tickSession(session);
        }
    }

    private void tickSession(BootSession session) {
        synchronized (lockFor(session.computerId)) {
            if (activeSessions.get(session.computerId) != session || session.scheduler == null) {
                return;
            }
            try {
                TaskSnapshot snapshot = session.scheduler.task(session.taskId);
                if (isTerminal(snapshot.status())) {
                    completeSessionLocked(session, snapshot);
                    return;
                }
                session.scheduler.advanceCycle(TICK_INSTRUCTION_BUDGET);
                TaskSnapshot after = session.scheduler.task(session.taskId);
                if (isTerminal(after.status())) {
                    completeSessionLocked(session, after);
                }
            } catch (RuntimeException error) {
                failSessionLocked(session, error);
            }
        }
    }

    /** Terminates an active boot session, preserving any actual terminal result. */
    public boolean terminateBoot(UUID computerId) {
        synchronized (lockFor(computerId)) {
            BootSession session = activeSessions.get(computerId);
            if (session == null) {
                return false;
            }
            finalizeSessionLocked(session);
            return true;
        }
    }

    public boolean hasActiveSession(UUID computerId) {
        return activeSessions.containsKey(computerId);
    }

    /** Inspects the current or final boot session state. */
    public Optional<BootSessionState> getBootState(UUID computerId) {
        synchronized (lockFor(computerId)) {
            BootSession session = activeSessions.get(computerId);
            if (session == null) {
                return Optional.ofNullable(finalStates.get(computerId));
            }
            if (session.scheduler == null) {
                return Optional.of(BootSessionState.active(computerId, BootState.BOOT_DEVICE_SCAN));
            }
            TaskSnapshot snapshot = session.scheduler.task(session.taskId);
            if (isTerminal(snapshot.status())) {
                return Optional.of(stateFromSnapshot(session, snapshot));
            }
            long instructions = snapshot.instructionsExecuted();
            BootState stage = instructions == 0 ? BootState.BOOT_DEVICE_SCAN : BootState.BOOTLOADER;
            return Optional.of(BootSessionState.active(computerId, stage));
        }
    }

    /** Shuts down all active boot sessions with terminal-state preservation. */
    public void shutdown() {
        for (UUID computerId : List.copyOf(activeSessions.keySet())) {
            synchronized (lockFor(computerId)) {
                BootSession session = activeSessions.get(computerId);
                if (session != null) {
                    finalizeSessionLocked(session);
                }
            }
        }
    }

    private void finalizeSessionLocked(BootSession session) {
        if (session.scheduler == null) {
            activeSessions.remove(session.computerId, session);
            finalStates.put(session.computerId, BootSessionState.terminated(session.computerId));
            return;
        }
        try {
            TaskSnapshot snapshot = session.scheduler.task(session.taskId);
            if (!isTerminal(snapshot.status())) {
                session.scheduler.cancel(session.taskId);
                for (int i = 0; i < MAX_CANCELLATION_FINALIZE_CYCLES && !isTerminal(snapshot.status()); i++) {
                    session.scheduler.advanceCycle(TICK_INSTRUCTION_BUDGET);
                    snapshot = session.scheduler.task(session.taskId);
                }
                if (!isTerminal(snapshot.status())) {
                    return; // cancellation-pending; next tick finalizes
                }
            }
            completeSessionLocked(session, snapshot);
        } catch (RuntimeException error) {
            failSessionLocked(session, error);
        }
    }

    private void completeSessionLocked(BootSession session, TaskSnapshot snapshot) {
        activeSessions.remove(session.computerId, session);
        finalStates.put(session.computerId, stateFromSnapshot(session, snapshot));
    }

    private void failSessionLocked(BootSession session, RuntimeException error) {
        activeSessions.remove(session.computerId, session);
        finalStates.put(session.computerId, new BootSessionState(session.computerId, BootState.FAULT,
                BootSelectionResult.refused(BootSelectionResult.Status.INVALID_RESULT,
                        "BOOTLOADER_ERROR", error.getMessage()),
                Optional.empty(), Optional.empty(), 0,
                List.of(BootFailureDiagnostic.of("BOOTLOADER_ERROR", error.getMessage()))));
    }

    /** Converts a terminal task snapshot into the final boot session state. */
    private BootSessionState stateFromSnapshot(BootSession session, TaskSnapshot snapshot) {
        if (snapshot.status() == TaskStatus.CANCELLED) {
            return BootSessionState.terminated(session.computerId);
        }
        if (snapshot.status() == TaskStatus.FAILED) {
            List<BootFailureDiagnostic> diagnostics = snapshot.diagnostics().stream()
                    .map(d -> BootFailureDiagnostic.of(d.code(), d.message()))
                    .toList();
            return new BootSessionState(session.computerId, BootState.FAULT,
                    BootSelectionResult.refused(BootSelectionResult.Status.INVALID_RESULT,
                            "BOOTLOADER_FAILED", "The guest bootloader failed"),
                    Optional.empty(), snapshot.result(), snapshot.instructionsExecuted(), diagnostics);
        }
        // COMPLETED: interpret the guest's strictly validated result.
        Optional<Value> value = snapshot.result().flatMap(VmExecutionResult::value);
        if (value.isEmpty()) {
            return invalidResult(session, snapshot, "The guest returned no selection result");
        }
        Value result = value.orElseThrow();
        if (result instanceof StringValue selected) {
            return selectionFromEntryId(session, snapshot, selected.value());
        }
        if (result instanceof IntValue refusal && refusal.value() < 0) {
            int code = (int) refusal.value();
            BootSelectionResult selection = BootSelectionResult.fromRefusalCode(code);
            return new BootSessionState(session.computerId, BootState.FAULT, selection,
                    Optional.empty(), snapshot.result(), snapshot.instructionsExecuted(), selection.diagnostics());
        }
        return invalidResult(session, snapshot, "The guest returned an unrecognized result type");
    }

    private BootSessionState selectionFromEntryId(BootSession session, TaskSnapshot snapshot, String entryId) {
        Optional<BootEntryValidator.Candidate> candidate = session.candidates().stream()
                .filter(c -> c.entry().id().value().equals(entryId))
                .findFirst();
        if (candidate.isEmpty() || !candidate.orElseThrow().valid()) {
            return invalidResult(session, snapshot, "The guest selected an unknown or invalid entry");
        }
        BootEntry entry = candidate.orElseThrow().entry();
        Optional<BootHandoff> handoff = BootHandoff.fromEntry(entry, session.binding(),
                session.catalog().generation(), session.hardware());
        if (handoff.isEmpty()) {
            return invalidResult(session, snapshot, "The guest selection produced no handoff");
        }
        List<BootFailureDiagnostic> revalidation = handoff.orElseThrow()
                .revalidate(session.catalog(), session.hardware());
        if (!revalidation.isEmpty()) {
            return new BootSessionState(session.computerId, BootState.FAULT,
                    BootSelectionResult.refused(BootSelectionResult.Status.INVALID_RESULT,
                            "STALE_HANDOFF", "The guest selection failed host revalidation"),
                    Optional.empty(), snapshot.result(), snapshot.instructionsExecuted(), revalidation);
        }
        return new BootSessionState(session.computerId, BootState.OS_LOADER,
                BootSelectionResult.selected(entry.id()), handoff, snapshot.result(),
                snapshot.instructionsExecuted(), List.of());
    }

    private BootSessionState invalidResult(BootSession session, TaskSnapshot snapshot, String message) {
        return new BootSessionState(session.computerId, BootState.FAULT,
                BootSelectionResult.refused(BootSelectionResult.Status.INVALID_RESULT,
                        "INVALID_RESULT", message),
                Optional.empty(), snapshot.result(), snapshot.instructionsExecuted(),
                List.of(BootFailureDiagnostic.of("INVALID_RESULT", message)));
    }

    private boolean isTerminal(TaskStatus status) {
        return status == TaskStatus.COMPLETED || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED;
    }

    /** Immutable inputs for one boot attempt. */
    public record BootStartRequest(BootVolumeBinding binding, BootCatalog catalog,
                                   BootHardwareView hardware, BootContentSource contentSource,
                                   BootSelectionRequest selection, UUID requesterId) {
        public BootStartRequest {
            Objects.requireNonNull(binding, "binding");
            Objects.requireNonNull(catalog, "catalog");
            Objects.requireNonNull(hardware, "hardware");
            Objects.requireNonNull(selection, "selection");
            Objects.requireNonNull(requesterId, "requesterId");
        }
    }

    /** Startup outcome: registered/pending or a bounded failure. */
    public record BootStartupResult(BootStartupStatus status, List<BootFailureDiagnostic> diagnostics) {
        public BootStartupResult {
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(diagnostics, "diagnostics");
            diagnostics = List.copyOf(diagnostics);
        }

        static BootStartupResult registered() {
            return new BootStartupResult(BootStartupStatus.REGISTERED, List.of());
        }

        static BootStartupResult failure(BootStartupStatus status, List<BootFailureDiagnostic> diagnostics) {
            return new BootStartupResult(status, diagnostics);
        }
    }

    public enum BootStartupStatus {
        REGISTERED,
        FAILED,
        DUPLICATE_SESSION,
        NOT_OWNER,
        INVALID_CATALOG
    }

    /** Inspectable boot session state: stage, selection, handoff, usage, diagnostics. */
    public record BootSessionState(UUID computerId, BootState stage, BootSelectionResult selection,
                                   Optional<BootHandoff> handoff, Optional<VmExecutionResult> result,
                                   long instructionsExecuted, List<BootFailureDiagnostic> diagnostics) {
        public BootSessionState {
            Objects.requireNonNull(computerId, "computerId");
            Objects.requireNonNull(stage, "stage");
            Objects.requireNonNull(selection, "selection");
            Objects.requireNonNull(handoff, "handoff");
            Objects.requireNonNull(result, "result");
            Objects.requireNonNull(diagnostics, "diagnostics");
            if (instructionsExecuted < 0) {
                throw new IllegalArgumentException("instructionsExecuted must be non-negative");
            }
            diagnostics = List.copyOf(diagnostics);
        }

        static BootSessionState active(UUID computerId, BootState stage) {
            return new BootSessionState(computerId, stage, BootSelectionResult.inProgress(),
                    Optional.empty(), Optional.empty(), 0, List.of());
        }

        static BootSessionState terminated(UUID computerId) {
            return new BootSessionState(computerId, BootState.FAULT,
                    BootSelectionResult.refused(BootSelectionResult.Status.INVALID_RESULT,
                            "BOOT_TERMINATED", "The boot session was terminated by the host"),
                    Optional.empty(), Optional.empty(), 0,
                    List.of(BootFailureDiagnostic.of("BOOT_TERMINATED", "Boot session terminated")));
        }
    }

    private record BootSession(UUID computerId, BootVolumeBinding binding, Scheduler scheduler,
                               long taskId, BootloaderExecutionProfile profile, BootCatalog catalog,
                               List<BootEntryValidator.Candidate> candidates, BootHardwareView hardware) {
    }
}
