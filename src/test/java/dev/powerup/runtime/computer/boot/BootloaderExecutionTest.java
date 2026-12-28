package dev.powerup.runtime.computer.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.computer.SourceCompiler;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pkg.SemanticVersion;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmExecutionStatus;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** OS-3 guest bootloader execution, selection policy, end-to-end handoff, and
 *  concurrency/lifecycle tests through the canonical Scheduler and VM. */
class BootloaderExecutionTest {
    private static final UUID COMPUTER = UUID.nameUUIDFromBytes("boot-exec-computer".getBytes(StandardCharsets.UTF_8));
    private static final UUID OTHER_COMPUTER = UUID.nameUUIDFromBytes("boot-exec-other".getBytes(StandardCharsets.UTF_8));
    private static final UUID OWNER = UUID.nameUUIDFromBytes("boot-exec-owner".getBytes(StandardCharsets.UTF_8));
    private static final BootVolumeBinding BINDING = new BootVolumeBinding(COMPUTER, OWNER);
    private static final BootVolumeBinding OTHER_BINDING = new BootVolumeBinding(OTHER_COMPUTER, OWNER);
    private static final String FINGERPRINT = "hw-fp-1";

    // ========== Fixtures ==========

    private static BootloaderExecutionProfile profile() {
        return BootloaderExecutionProfile.createForComputer(COMPUTER, FINGERPRINT);
    }

    private static BootloaderImage bootloader() {
        return BootloaderProvisioner.compile(profile());
    }

    private static BootHardwareView hardware() {
        return new BootHardwareView("DESKTOP", "X86_64", 16L << 30, 1L << 40,
                Set.of("system", "time"), 1, FINGERPRINT);
    }

    private static byte[] loaderPbc() {
        SourceCompilationResult result = SourceCompiler.compile(
                "def loader_main():\n    return 0\n", "loader-test", VmExecutionProfile.defaults());
        assertTrue(result.success(), result.diagnostics().toString());
        return result.pbc();
    }

    private static BootEntry entry(String id, int priority, boolean def, boolean recovery) {
        return entry(id, priority, def, recovery, loaderPbc(), "loader_main",
                Set.of(), Set.of(), 0, 0, Set.of());
    }

    private static BootEntry entry(String id, int priority, boolean def, boolean recovery,
                                   byte[] content, String loaderEntry, Set<String> families,
                                   Set<String> architectures, long minRam, long minStorage,
                                   Set<String> capabilities) {
        return new BootEntry(BootEntryId.of(id), "test-os-" + id, SemanticVersion.of(1, 0, 0), "vol-" + id,
                loaderEntry, "kernel_main", priority, def, 100, families, architectures,
                minRam, minStorage, capabilities, recovery, BootRecoveryFallback.NONE,
                BootloaderProvisioner.sha256Hex(content), 1);
    }

    private static BootCatalog catalog(BootEntry... entries) {
        return new BootCatalog(1, List.of(entries));
    }

    private static BootContentSource contentSource(Map<BootEntryId, byte[]> contents) {
        return entry -> Optional.ofNullable(contents.get(entry.id()));
    }

    private static Map<BootEntryId, byte[]> contents(BootEntry... entries) {
        Map<BootEntryId, byte[]> map = new HashMap<>();
        for (BootEntry entry : entries) {
            map.put(entry.id(), loaderPbc());
        }
        return map;
    }

    private static BootCoordinator.BootStartRequest request(BootVolumeBinding binding, BootCatalog catalog,
                                                            BootHardwareView hardware,
                                                            BootContentSource source,
                                                            BootSelectionRequest selection) {
        return new BootCoordinator.BootStartRequest(binding, catalog, hardware, source, selection, OWNER);
    }

    private static BootSelectionRequest noSelection() {
        return BootSelectionRequest.of(Optional.empty(), false, false, 0, 0);
    }

    private static BootCoordinator.BootSessionState runToCompletion(BootCoordinator coordinator,
                                                                    BootVolumeBinding binding) {
        int ticks = 0;
        while (coordinator.hasActiveSession(binding.computerId()) && ticks < 20) {
            coordinator.tickBoot();
            ticks++;
        }
        return coordinator.getBootState(binding.computerId()).orElseThrow();
    }

    // ========== E. Guest bootloader ==========

    @Test
    void bootloaderSourceCompilesThroughCanonicalPipeline() {
        BootloaderImage image = bootloader();
        assertEquals(BootloaderProvisioner.BOOTLOADER_ID, image.id());
        assertTrue(image.pbcBytes().length > 0);
        assertEquals(64, image.contentHash().length());
        assertTrue(PbcCodec.decode(image.pbcBytes(), PbcVerificationProfile.defaults()).isSuccess());
    }

    @Test
    void guestSelectionDefaultEntry() {
        BootEntry def = entry("alpha", 10, true, false);
        BootEntry other = entry("beta", 99, false, false);
        BootCatalog catalog = catalog(def, other);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        assertEquals(BootCoordinator.BootStartupStatus.REGISTERED,
                coordinator.startBoot(request(BINDING, catalog, hardware(), contentSource(contents(def, other)),
                        noSelection())).status());

        BootCoordinator.BootSessionState state = runToCompletion(coordinator, BINDING);
        assertEquals(BootState.OS_LOADER, state.stage());
        assertEquals(BootSelectionResult.Status.SELECTED, state.selection().status());
        assertEquals(BootEntryId.of("alpha"), state.selection().selectedEntry().orElseThrow());
        assertTrue(state.handoff().isPresent());
        assertFalse(coordinator.hasActiveSession(COMPUTER));
    }

    @Test
    void guestSelectionPriorityAndTieBreak() {
        // No default: highest priority wins; equal priority breaks by smallest id.
        BootEntry low = entry("zeta", 5, false, false);
        BootEntry highB = entry("beta", 50, false, false);
        BootEntry highA = entry("alpha", 50, false, false);
        BootCatalog catalog = catalog(low, highB, highA);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        coordinator.startBoot(request(BINDING, catalog, hardware(), contentSource(contents(low, highB, highA)),
                noSelection()));
        BootCoordinator.BootSessionState state = runToCompletion(coordinator, BINDING);
        assertEquals(BootEntryId.of("alpha"), state.selection().selectedEntry().orElseThrow());
    }

    @Test
    void guestSelectionManualOverride() {
        BootEntry def = entry("alpha", 10, true, false);
        BootEntry manual = entry("beta", 1, false, false);
        BootCatalog catalog = catalog(def, manual);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        BootSelectionRequest selection = BootSelectionRequest.of(Optional.of(BootEntryId.of("beta")),
                true, false, 0, 100);
        coordinator.startBoot(request(BINDING, catalog, hardware(), contentSource(contents(def, manual)), selection));
        BootCoordinator.BootSessionState state = runToCompletion(coordinator, BINDING);
        assertEquals(BootEntryId.of("beta"), state.selection().selectedEntry().orElseThrow());
    }

    @Test
    void guestSelectionInvalidManualFallsThroughToDefault() {
        BootEntry def = entry("alpha", 10, true, false);
        // beta requires a capability the hardware does not have -> host-invalid.
        BootEntry invalid = entry("beta", 99, false, false, loaderPbc(), "loader_main",
                Set.of(), Set.of(), 0, 0, Set.of("energy"));
        BootCatalog catalog = catalog(def, invalid);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        BootSelectionRequest selection = BootSelectionRequest.of(Optional.of(BootEntryId.of("beta")),
                true, false, 0, 100);
        coordinator.startBoot(request(BINDING, catalog, hardware(), contentSource(contents(def, invalid)), selection));
        BootCoordinator.BootSessionState state = runToCompletion(coordinator, BINDING);
        // The invalid manual candidate is never selected; default policy applies.
        assertEquals(BootEntryId.of("alpha"), state.selection().selectedEntry().orElseThrow());
    }

    @Test
    void guestSelectionManualTimeoutFallback() {
        BootEntry def = entry("alpha", 10, true, false);
        BootEntry manual = entry("beta", 99, false, false);
        BootCatalog catalog = catalog(def, manual);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        // Manual selection active but timed out (elapsed >= timeout): deterministic fallback.
        BootSelectionRequest selection = BootSelectionRequest.of(Optional.of(BootEntryId.of("beta")),
                true, false, 150, 100);
        coordinator.startBoot(request(BINDING, catalog, hardware(), contentSource(contents(def, manual)), selection));
        BootCoordinator.BootSessionState state = runToCompletion(coordinator, BINDING);
        assertEquals(BootEntryId.of("alpha"), state.selection().selectedEntry().orElseThrow());
    }

    @Test
    void guestSelectionRecoveryPrecedence() {
        BootEntry def = entry("alpha", 10, true, false);
        BootEntry recoveryLow = entry("rec-z", 5, false, true);
        BootEntry recoveryHigh = entry("rec-a", 50, false, true);
        BootCatalog catalog = catalog(def, recoveryLow, recoveryHigh);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        BootSelectionRequest selection = BootSelectionRequest.of(Optional.empty(), false, true, 0, 0);
        coordinator.startBoot(request(BINDING, catalog, hardware(),
                contentSource(contents(def, recoveryLow, recoveryHigh)), selection));
        BootCoordinator.BootSessionState state = runToCompletion(coordinator, BINDING);
        // Recovery policy outranks the default entry; highest recovery priority wins.
        assertEquals(BootEntryId.of("rec-a"), state.selection().selectedEntry().orElseThrow());
    }

    @Test
    void guestSelectionRecoveryUnavailable() {
        BootEntry def = entry("alpha", 10, true, false);
        BootCatalog catalog = catalog(def);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        BootSelectionRequest selection = BootSelectionRequest.of(Optional.empty(), false, true, 0, 0);
        coordinator.startBoot(request(BINDING, catalog, hardware(), contentSource(contents(def)), selection));
        BootCoordinator.BootSessionState state = runToCompletion(coordinator, BINDING);
        assertEquals(BootState.FAULT, state.stage());
        assertEquals(BootSelectionResult.Status.RECOVERY_UNAVAILABLE, state.selection().status());
        assertTrue(state.handoff().isEmpty());
    }

    @Test
    void guestRefusesWhenNoValidEntries() {
        // All entries reference missing OS images -> host-invalid -> no valid candidates.
        BootEntry missing = entry("alpha", 10, true, false);
        BootCatalog catalog = catalog(missing);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        coordinator.startBoot(request(BINDING, catalog, hardware(), entry -> Optional.empty(), noSelection()));
        BootCoordinator.BootSessionState state = runToCompletion(coordinator, BINDING);
        assertEquals(BootState.FAULT, state.stage());
        assertEquals(BootSelectionResult.Status.NO_VALID_ENTRY, state.selection().status());
        assertTrue(state.handoff().isEmpty());
    }

    @Test
    void guestExecutionIsBoundedAndInspectable() {
        BootEntry def = entry("alpha", 10, true, false);
        BootCatalog catalog = catalog(def);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        coordinator.startBoot(request(BINDING, catalog, hardware(), contentSource(contents(def)), noSelection()));

        // Before any tick: registered/pending, never a false selection.
        BootCoordinator.BootSessionState pending = coordinator.getBootState(COMPUTER).orElseThrow();
        assertEquals(BootSelectionResult.Status.IN_PROGRESS, pending.selection().status());
        assertTrue(pending.handoff().isEmpty());

        coordinator.tickBoot();
        BootCoordinator.BootSessionState state = coordinator.getBootState(COMPUTER).orElseThrow();
        assertEquals(BootSelectionResult.Status.SELECTED, state.selection().status());
        assertTrue(state.instructionsExecuted() > 0);
        assertTrue(state.instructionsExecuted() <= BootloaderExecutionProfile.MAX_INSTRUCTIONS);
    }

    @Test
    void profileEnforcesInstructionBudget() {
        // An infinite-loop guest registered with the restricted bootloader profile
        // must fail with INSTRUCTION_LIMIT_EXCEEDED through the canonical scheduler.
        SourceCompilationResult compiled = SourceCompiler.compile(
                "def loop_forever():\n    while True:\n        pass\n    return 0\n",
                "loop-test", VmExecutionProfile.defaults());
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        var decoded = PbcCodec.decode(compiled.pbc(), PbcVerificationProfile.defaults());
        Scheduler scheduler = new Scheduler(profile().toSchedulerProfile());
        TaskSnapshot registered = scheduler.register(decoded.moduleOrThrow(),
                profile().toVmExecutionProfile(), "loop_forever", List.of());
        assertNotEquals(TaskStatus.FAILED, registered.status());
        TaskSnapshot snapshot = registered;
        for (int i = 0; i < 40 && !isTerminal(snapshot.status()); i++) {
            scheduler.advanceCycle(100_000);
            snapshot = scheduler.task(registered.taskId());
        }
        assertEquals(TaskStatus.FAILED, snapshot.status());
        assertTrue(snapshot.result().isPresent());
        assertEquals(VmExecutionStatus.INSTRUCTION_LIMIT_EXCEEDED, snapshot.result().get().status());
    }

    @Test
    void guestCancellationIsRealTerminalState() {
        BootEntry def = entry("alpha", 10, true, false);
        BootCatalog catalog = catalog(def);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        coordinator.startBoot(request(BINDING, catalog, hardware(), contentSource(contents(def)), noSelection()));
        assertTrue(coordinator.terminateBoot(COMPUTER));
        assertFalse(coordinator.hasActiveSession(COMPUTER));
        BootCoordinator.BootSessionState state = coordinator.getBootState(COMPUTER).orElseThrow();
        assertEquals(BootState.FAULT, state.stage());
        assertEquals("BOOT_TERMINATED", state.diagnostics().get(0).code());
        // Repeated termination is idempotent and preserves the final state.
        assertFalse(coordinator.terminateBoot(COMPUTER));
        assertEquals(state.diagnostics(), coordinator.getBootState(COMPUTER).orElseThrow().diagnostics());
    }

    // ========== F. End-to-end ==========

    @Test
    void endToEndCatalogToGuestToValidatedHandoff() {
        BootEntry def = entry("alpha", 10, true, false);
        BootCatalog catalog = catalog(def);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        coordinator.startBoot(request(BINDING, catalog, hardware(), contentSource(contents(def)), noSelection()));
        BootCoordinator.BootSessionState state = runToCompletion(coordinator, BINDING);

        assertEquals(BootState.OS_LOADER, state.stage());
        BootHandoff handoff = state.handoff().orElseThrow();
        assertEquals(BootEntryId.of("alpha"), handoff.entryId());
        assertEquals("test-os-alpha", handoff.osId());
        assertEquals(SemanticVersion.of(1, 0, 0), handoff.osVersion());
        assertEquals(BINDING, handoff.volumeBinding());
        assertEquals("loader_main", handoff.loaderEntry());
        assertEquals("kernel_main", handoff.kernelEntry());
        assertEquals(catalog.generation(), handoff.catalogGeneration());
        assertEquals(FINGERPRINT, handoff.hardwareFingerprint());
        assertEquals(def.contentHash(), handoff.contentHash());
        // Host revalidation of the handoff is clean.
        assertTrue(handoff.revalidate(catalog, hardware()).isEmpty());
    }

    @Test
    void hostRejectsStaleOrTamperedHandoff() {
        BootEntry def = entry("alpha", 10, true, false);
        BootHandoff handoff = BootHandoff.fromEntry(def, BINDING, 1, hardware()).orElseThrow();

        // Stale catalog generation.
        BootCatalog otherGeneration = new BootCatalog(2, List.of(def));
        assertFalse(handoff.revalidate(otherGeneration, hardware()).isEmpty());
        // Stale hardware profile.
        BootHardwareView otherHardware = new BootHardwareView("DESKTOP", "X86_64", 16L << 30, 1L << 40,
                Set.of("system", "time"), 1, "hw-fp-2");
        assertFalse(handoff.revalidate(catalog(def), otherHardware).isEmpty());
        // Tampered entry identity.
        BootHandoff tampered = new BootHandoff(BootEntryId.of("beta"), "test-os-alpha",
                SemanticVersion.of(1, 0, 0), BINDING, "loader_main", "kernel_main", 1, FINGERPRINT,
                def.contentHash());
        assertFalse(tampered.revalidate(catalog(def), hardware()).isEmpty());
    }

    @Test
    void hostRefusesCorruptLoaderPbc() {
        byte[] garbage = new byte[]{1, 2, 3, 4, 5};
        BootEntry corrupt = entry("alpha", 10, true, false, garbage, "loader_main",
                Set.of(), Set.of(), 0, 0, Set.of());
        // contentHash matches the garbage bytes so integrity passes; PBC decode must fail.
        BootCatalog catalog = catalog(corrupt);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        coordinator.startBoot(request(BINDING, catalog, hardware(),
                entry -> Optional.of(garbage), noSelection()));
        BootCoordinator.BootSessionState state = runToCompletion(coordinator, BINDING);
        assertEquals(BootState.FAULT, state.stage());
        assertEquals(BootSelectionResult.Status.NO_VALID_ENTRY, state.selection().status());
        assertTrue(state.handoff().isEmpty());
    }

    @Test
    void hostRefusesIncompatibleEntry() {
        BootEntry incompatible = entry("alpha", 10, true, false, loaderPbc(), "loader_main",
                Set.of("SERVER"), Set.of(), 0, 0, Set.of());
        BootCatalog catalog = catalog(incompatible);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        coordinator.startBoot(request(BINDING, catalog, hardware(), contentSource(contents(incompatible)),
                noSelection()));
        BootCoordinator.BootSessionState state = runToCompletion(coordinator, BINDING);
        assertEquals(BootSelectionResult.Status.NO_VALID_ENTRY, state.selection().status());
        assertTrue(state.handoff().isEmpty());
    }

    // ========== D. Host entry validation ==========

    @Test
    void entryValidationDiagnostics() {
        BootHardwareView hardware = hardware();
        // Platform mismatch.
        BootEntry wrongPlatform = entry("p", 1, false, false, loaderPbc(), "loader_main",
                Set.of("SERVER"), Set.of(), 0, 0, Set.of());
        assertEquals("INCOMPATIBLE_PLATFORM", onlyCandidate(wrongPlatform, hardware).reason());
        // Unknown architecture metadata with an architecture requirement.
        BootHardwareView unknownHw = new BootHardwareView("DESKTOP", BootHardwareView.UNKNOWN,
                1L << 30, 1L << 30, Set.of("system"), 1, FINGERPRINT);
        BootEntry needsArch = entry("a", 1, false, false, loaderPbc(), "loader_main",
                Set.of(), Set.of("X86_64"), 0, 0, Set.of());
        assertEquals("INSUFFICIENT_INFORMATION", onlyCandidate(needsArch, unknownHw).reason());
        // Missing capability.
        BootEntry needsCap = entry("c", 1, false, false, loaderPbc(), "loader_main",
                Set.of(), Set.of(), 0, 0, Set.of("energy"));
        assertEquals("MISSING_CAPABILITY", onlyCandidate(needsCap, hardware).reason());
        // Content integrity mismatch.
        BootEntry badHash = new BootEntry(BootEntryId.of("h"), "os", SemanticVersion.of(1, 0, 0), "vol",
                "loader_main", "kernel_main", 1, false, 0, Set.of(), Set.of(), 0, 0, Set.of(),
                false, BootRecoveryFallback.NONE, "f".repeat(64), 1);
        assertEquals("CONTENT_INTEGRITY", onlyCandidate(badHash, hardware).reason());
        // Invalid entry point.
        BootEntry badEntryPoint = entry("e", 1, false, false, loaderPbc(), "no_such_function",
                Set.of(), Set.of(), 0, 0, Set.of());
        assertEquals("INVALID_ENTRY_POINT", onlyCandidate(badEntryPoint, hardware).reason());
        // Missing OS image.
        BootEntry missing = entry("m", 1, false, false);
        assertEquals("MISSING_OS_IMAGE", BootEntryValidator.validate(catalog(missing), hardware,
                entry -> Optional.empty()).get(0).reason());
    }

    private static BootEntryValidator.Candidate onlyCandidate(BootEntry entry, BootHardwareView hardware) {
        return BootEntryValidator.validate(catalog(entry), hardware, contentSource(contents(entry))).get(0);
    }

    // ========== G. Concurrency and lifecycle ==========

    @Test
    void perComputerIsolation() {
        BootEntry defA = entry("alpha", 10, true, false);
        BootEntry defB = entry("beta", 20, true, false);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        coordinator.startBoot(request(BINDING, catalog(defA), hardware(), contentSource(contents(defA)), noSelection()));
        coordinator.startBoot(request(OTHER_BINDING, catalog(defB), hardware(), contentSource(contents(defB)),
                noSelection()));
        assertTrue(coordinator.hasActiveSession(COMPUTER));
        assertTrue(coordinator.hasActiveSession(OTHER_COMPUTER));

        assertTrue(coordinator.terminateBoot(COMPUTER));
        assertFalse(coordinator.hasActiveSession(COMPUTER));
        assertTrue(coordinator.hasActiveSession(OTHER_COMPUTER));
        BootCoordinator.BootSessionState other = runToCompletion(coordinator, OTHER_BINDING);
        assertEquals(BootEntryId.of("beta"), other.selection().selectedEntry().orElseThrow());
    }

    @Test
    void duplicateStartupPrevention() {
        BootEntry def = entry("alpha", 10, true, false);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        BootCoordinator.BootStartRequest request = request(BINDING, catalog(def), hardware(),
                contentSource(contents(def)), noSelection());
        assertEquals(BootCoordinator.BootStartupStatus.REGISTERED, coordinator.startBoot(request).status());
        assertEquals(BootCoordinator.BootStartupStatus.DUPLICATE_SESSION, coordinator.startBoot(request).status());
    }

    @Test
    void ownershipEnforced() {
        BootEntry def = entry("alpha", 10, true, false);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        BootCoordinator.BootStartRequest request = new BootCoordinator.BootStartRequest(BINDING, catalog(def),
                hardware(), contentSource(contents(def)), noSelection(), UUID.randomUUID());
        assertEquals(BootCoordinator.BootStartupStatus.NOT_OWNER, coordinator.startBoot(request).status());
        assertFalse(coordinator.hasActiveSession(COMPUTER));
    }

    @Test
    void tickTerminateRaceIsCoherent() throws Exception {
        for (int attempt = 0; attempt < 15; attempt++) {
            BootEntry def = entry("alpha", 10, true, false);
            BootCatalog catalog = catalog(def);
            BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
            coordinator.startBoot(request(BINDING, catalog, hardware(), contentSource(contents(def)), noSelection()));

            CountDownLatch go = new CountDownLatch(1);
            AtomicReference<Throwable> error = new AtomicReference<>();
            Thread ticker = new Thread(() -> {
                try {
                    go.await();
                    coordinator.tickBoot();
                } catch (Throwable t) {
                    error.set(t);
                }
            });
            Thread terminator = new Thread(() -> {
                try {
                    go.await();
                    coordinator.terminateBoot(COMPUTER);
                } catch (Throwable t) {
                    error.set(t);
                }
            });
            ticker.start();
            terminator.start();
            go.countDown();
            ticker.join();
            terminator.join();
            if (error.get() != null) {
                throw new AssertionError("Race raised", error.get());
            }
            for (int i = 0; i < 10 && coordinator.hasActiveSession(COMPUTER); i++) {
                coordinator.tickBoot();
            }
            assertFalse(coordinator.hasActiveSession(COMPUTER));
            BootCoordinator.BootSessionState state = coordinator.getBootState(COMPUTER).orElseThrow();
            if (state.selection().status() == BootSelectionResult.Status.SELECTED) {
                // Tick won: a valid handoff exists and revalidates.
                assertTrue(state.handoff().isPresent());
                assertTrue(state.handoff().orElseThrow().revalidate(catalog, hardware()).isEmpty());
                assertEquals(BootState.OS_LOADER, state.stage());
            } else {
                // Termination won: no fabricated selection or handoff.
                assertNotEquals(BootSelectionResult.Status.SELECTED, state.selection().status());
                assertTrue(state.handoff().isEmpty());
                assertEquals(BootState.FAULT, state.stage());
            }
            // A later termination cannot invert the outcome.
            assertFalse(coordinator.terminateBoot(COMPUTER));
            assertEquals(state.selection().status(),
                    coordinator.getBootState(COMPUTER).orElseThrow().selection().status());
        }
    }

    @Test
    void shutdownWhileExecutingPreservesRules() {
        BootEntry def = entry("alpha", 10, true, false);
        BootCatalog catalog = catalog(def);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        coordinator.startBoot(request(BINDING, catalog, hardware(), contentSource(contents(def)), noSelection()));
        coordinator.shutdown();
        assertFalse(coordinator.hasActiveSession(COMPUTER));
        BootCoordinator.BootSessionState state = coordinator.getBootState(COMPUTER).orElseThrow();
        assertNotEquals(BootSelectionResult.Status.SELECTED, state.selection().status());
        assertTrue(state.handoff().isEmpty());
    }

    @Test
    void terminalResultPreservedAfterCompletion() {
        BootEntry def = entry("alpha", 10, true, false);
        BootCatalog catalog = catalog(def);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        coordinator.startBoot(request(BINDING, catalog, hardware(), contentSource(contents(def)), noSelection()));
        BootCoordinator.BootSessionState completed = runToCompletion(coordinator, BINDING);
        assertEquals(BootSelectionResult.Status.SELECTED, completed.selection().status());

        assertFalse(coordinator.terminateBoot(COMPUTER));
        coordinator.shutdown();
        BootCoordinator.BootSessionState after = coordinator.getBootState(COMPUTER).orElseThrow();
        assertEquals(BootSelectionResult.Status.SELECTED, after.selection().status());
        assertEquals(completed.handoff(), after.handoff());
    }

    @Test
    void staleSessionCannotOverwriteNewerSession() {
        BootEntry defA = entry("alpha", 10, true, false);
        BootEntry defB = entry("beta", 20, true, false);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        coordinator.startBoot(request(BINDING, catalog(defA), hardware(), contentSource(contents(defA)),
                noSelection()));
        BootCoordinator.BootSessionState stateA = runToCompletion(coordinator, BINDING);
        assertEquals(BootEntryId.of("alpha"), stateA.selection().selectedEntry().orElseThrow());

        // New session B for the same computer supersedes A's final state.
        coordinator.startBoot(request(BINDING, catalog(defB), hardware(), contentSource(contents(defB)),
                noSelection()));
        BootCoordinator.BootSessionState duringB = coordinator.getBootState(COMPUTER).orElseThrow();
        assertEquals(BootSelectionResult.Status.IN_PROGRESS, duringB.selection().status());

        BootCoordinator.BootSessionState stateB = runToCompletion(coordinator, BINDING);
        assertEquals(BootEntryId.of("beta"), stateB.selection().selectedEntry().orElseThrow());
        assertEquals("test-os-beta", stateB.handoff().orElseThrow().osId());
    }

    // ========== Firmware-to-bootloader lifecycle integration ==========

    @Test
    void firmwareToBootloaderLifecycleIntegration() {
        // OS-2 firmware runner remains the firmware execution authority; the OS-3
        // bootloader then runs through its own canonical runtime on the same computer.
        dev.powerup.hardware.HardwareModelRegistry registry =
                dev.powerup.hardware.HardwareModelRegistry.withBuiltins();
        dev.powerup.hardware.desktop.DesktopFixtureModels.registerBuiltins(registry);
        dev.powerup.hardware.HardwareModel motherboardModel = registry.findLatestActive(
                dev.powerup.hardware.desktop.DesktopFixtureModels.MOTHERBOARD_ID).orElseThrow();
        dev.powerup.hardware.HardwareComponentInstance motherboard =
                dev.powerup.hardware.HardwareComponentInstance.create(motherboardModel,
                        dev.powerup.hardware.desktop.DesktopFixtureModels.MOTHERBOARD_ID, OWNER,
                        new dev.powerup.hardware.HardwareManufacturingMetadata(
                                motherboardModel.manufacturer(), "boot-it", Optional.of(OWNER)));
        dev.powerup.hardware.desktop.DesktopComputer computer =
                dev.powerup.hardware.desktop.DesktopComputer.create(COMPUTER,
                                dev.powerup.hardware.desktop.DesktopPlatforms.ATX_KEY,
                                dev.powerup.hardware.desktop.DesktopPlatforms.atx(), Optional.of(OWNER))
                        .withComponents(List.of(new dev.powerup.hardware.desktop.DesktopComponentAssignment(
                                dev.powerup.hardware.desktop.DesktopSlotKey.singleton(
                                        dev.powerup.hardware.desktop.DesktopSlotType.MOTHERBOARD), 0,
                                dev.powerup.hardware.desktop.DesktopInstalledComponent.of(motherboard,
                                        dev.powerup.hardware.HardwareComponentRole.MOTHERBOARD))))
                        .withState(dev.powerup.hardware.desktop.DesktopAssemblyState.ASSEMBLED,
                                dev.powerup.hardware.desktop.DesktopReadinessState.READY);

        dev.powerup.hardware.firmware.FirmwareLimits limits =
                dev.powerup.hardware.firmware.FirmwareLimits.defaults();
        dev.powerup.hardware.firmware.FirmwareStorageManager storageManager =
                new dev.powerup.hardware.firmware.FirmwareStorageManager(
                        binding -> new dev.powerup.standalone.InMemoryStorageBackend(limits.storageProfile()),
                        limits);
        dev.powerup.hardware.firmware.FirmwareStorage storage = storageManager.open(computer, OWNER);
        dev.powerup.hardware.firmware.PiosProvisioner.provisionIfNeeded(storage, computer, OWNER);

        // OS-2: firmware (PIOS) executes through the canonical runtime to a terminal state.
        dev.powerup.hardware.firmware.FirmwareExecutionCoordinator firmware =
                new dev.powerup.hardware.firmware.FirmwareExecutionCoordinator(storageManager);
        assertEquals(dev.powerup.hardware.firmware.FirmwareStartupStatus.REGISTERED,
                firmware.startFirmware(computer, OWNER).status());
        int firmwareTicks = 0;
        while (firmware.hasActiveSession(COMPUTER) && firmwareTicks < 20) {
            firmware.tickFirmware();
            firmwareTicks++;
        }
        assertFalse(firmware.hasActiveSession(COMPUTER));
        assertTrue(firmware.getSessionState(COMPUTER).isPresent());

        // OS-3: the guest bootloader then selects an entry through its own canonical runtime.
        BootEntry def = entry("alpha", 10, true, false);
        BootCatalog catalog = catalog(def);
        BootCoordinator coordinator = new BootCoordinator(bootloader(), BootSelectionPolicy.defaults());
        coordinator.startBoot(request(BINDING, catalog, hardware(), contentSource(contents(def)), noSelection()));
        BootCoordinator.BootSessionState state = runToCompletion(coordinator, BINDING);
        assertEquals(BootSelectionResult.Status.SELECTED, state.selection().status());
        assertEquals(BootEntryId.of("alpha"), state.selection().selectedEntry().orElseThrow());
        assertTrue(state.handoff().isPresent());
    }

    // ========== Profile security ==========

    @Test
    void profileRejectsUnauthorizedCapabilityAndExcess() {
        assertThrowsIllegalArgument(() -> new BootloaderExecutionProfile(COMPUTER, Set.of(
                dev.powerup.runtime.device.Capability.SYSTEM, dev.powerup.runtime.device.Capability.NETWORK),
                BootloaderExecutionProfile.MAX_MEMORY_BYTES, 100_000, 1, 1_000_000, "fp"));
        assertThrowsIllegalArgument(() -> new BootloaderExecutionProfile(COMPUTER, Set.of(
                dev.powerup.runtime.device.Capability.SYSTEM), BootloaderExecutionProfile.MAX_MEMORY_BYTES + 1,
                100_000, 1, 1_000_000, "fp"));
        assertThrowsIllegalArgument(() -> new BootloaderExecutionProfile(COMPUTER, Set.of(
                dev.powerup.runtime.device.Capability.SYSTEM), 1024, 100_001, 1, 1_000_000, "fp"));
        assertThrowsIllegalArgument(() -> new BootloaderExecutionProfile(COMPUTER, Set.of(
                dev.powerup.runtime.device.Capability.SYSTEM), 1024, 100_000, 2, 1_000_000, "fp"));
        assertThrowsIllegalArgument(() -> new BootloaderExecutionProfile(COMPUTER, Set.of(
                dev.powerup.runtime.device.Capability.SYSTEM), 1024, 100_000, 1, 1_000_001, "fp"));
    }

    private static void assertThrowsIllegalArgument(Runnable runnable) {
        try {
            runnable.run();
            fail("Expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // expected
        }
    }

    private static boolean isTerminal(TaskStatus status) {
        return status == TaskStatus.COMPLETED || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED;
    }
}
