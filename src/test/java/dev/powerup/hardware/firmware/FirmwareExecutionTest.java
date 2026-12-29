package dev.powerup.hardware.firmware;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.HardwareManufacturingMetadata;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.HardwareModels;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopComponentAssignment;
import dev.powerup.hardware.desktop.DesktopFixtureModels;
import dev.powerup.hardware.desktop.DesktopInstalledComponent;
import dev.powerup.hardware.desktop.DesktopPlatformDefinition;
import dev.powerup.hardware.desktop.DesktopPlatforms;
import dev.powerup.hardware.desktop.DesktopSlotKey;
import dev.powerup.hardware.desktop.DesktopSlotType;
import dev.powerup.hardware.platform.DevicePlatforms;
import dev.powerup.standalone.InMemoryStorageBackend;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.computer.SourceCompiler;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.pkg.SemanticVersion;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmExecutionStatus;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * OS-2: Restricted Firmware Execution & PIOS tests (Remediation 2).
 *
 * <p>Tests the security profile, non-blocking lifecycle, platform-neutral
 * hardware context, and provisioning using real production APIs.
 */
class FirmwareExecutionTest {
    private final UUID owner = UUID.nameUUIDFromBytes("firmware-owner".getBytes(StandardCharsets.UTF_8));
    private FirmwareLimits limits;
    private HardwareModelRegistry registry;
    private DesktopComputer computer;
    private FirmwareStorageManager manager;

    @BeforeEach
    void setUp() {
        limits = FirmwareLimits.defaults();
        registry = HardwareModelRegistry.withBuiltins();
        DesktopFixtureModels.registerBuiltins(registry);
        computer = computer(UUID.nameUUIDFromBytes("computer-a".getBytes(StandardCharsets.UTF_8)),
                board(DesktopFixtureModels.MOTHERBOARD_ID,
                        UUID.nameUUIDFromBytes("board-a".getBytes(StandardCharsets.UTF_8))));
        manager = new FirmwareStorageManager(
                binding -> new InMemoryStorageBackend(limits.storageProfile()), limits);
    }

    // ========== A. PROFILE SECURITY TESTS ==========

    @Test
    void profileRejectsUnauthorizedCapability() {
        Set<Capability> mutable = new HashSet<>();
        mutable.add(Capability.SYSTEM);
        mutable.add(Capability.NETWORK); // Unauthorized

        assertThrows(IllegalArgumentException.class, () ->
                new FirmwareExecutionProfile(
                        UUID.randomUUID(), mutable,
                        FirmwareExecutionProfile.MAX_MEMORY_BYTES,
                        FirmwareExecutionProfile.MAX_INSTRUCTIONS_PER_TICK,
                        FirmwareExecutionProfile.MAX_TASKS,
                        FirmwareExecutionProfile.MAX_INSTRUCTIONS,
                        "fp"));
    }

    @Test
    void profileRejectsNullCapability() {
        Set<Capability> withNull = new HashSet<>();
        withNull.add(Capability.SYSTEM);
        withNull.add(null);

        assertThrows(NullPointerException.class, () ->
                new FirmwareExecutionProfile(
                        UUID.randomUUID(), withNull,
                        FirmwareExecutionProfile.MAX_MEMORY_BYTES,
                        FirmwareExecutionProfile.MAX_INSTRUCTIONS_PER_TICK,
                        FirmwareExecutionProfile.MAX_TASKS,
                        FirmwareExecutionProfile.MAX_INSTRUCTIONS,
                        "fp"));
    }

    @Test
    void profileAcceptsAuthorizedCapabilities() {
        Set<Capability> allowed = Set.of(Capability.SYSTEM, Capability.TIME);
        FirmwareExecutionProfile profile = new FirmwareExecutionProfile(
                UUID.randomUUID(), allowed,
                FirmwareExecutionProfile.MAX_MEMORY_BYTES,
                FirmwareExecutionProfile.MAX_INSTRUCTIONS_PER_TICK,
                FirmwareExecutionProfile.MAX_TASKS,
                FirmwareExecutionProfile.MAX_INSTRUCTIONS,
                "fp");

        assertEquals(2, profile.supportedCapabilities().size());
        assertTrue(profile.supportedCapabilities().contains(Capability.SYSTEM));
        assertTrue(profile.supportedCapabilities().contains(Capability.TIME));
    }

    @Test
    void profileInputCollectionImmutability() {
        Set<Capability> mutable = new HashSet<>();
        mutable.add(Capability.SYSTEM);
        mutable.add(Capability.TIME);

        FirmwareExecutionProfile profile = new FirmwareExecutionProfile(
                UUID.randomUUID(), mutable,
                FirmwareExecutionProfile.MAX_MEMORY_BYTES,
                FirmwareExecutionProfile.MAX_INSTRUCTIONS_PER_TICK,
                FirmwareExecutionProfile.MAX_TASKS,
                FirmwareExecutionProfile.MAX_INSTRUCTIONS,
                "fp");

        // Modify the original set — profile should be unaffected
        mutable.add(Capability.NETWORK);
        assertFalse(profile.supportedCapabilities().contains(Capability.NETWORK));
        assertEquals(2, profile.supportedCapabilities().size());
    }

    @Test
    void profileAccessorReturnsImmutableSet() {
        FirmwareExecutionProfile profile = FirmwareExecutionProfile.createForComputer(
                UUID.randomUUID(), "test-fingerprint");

        var caps = profile.supportedCapabilities();
        assertThrows(UnsupportedOperationException.class, () ->
                caps.add(Capability.NETWORK));
    }

    @Test
    void profileRejectsExcessiveMemory() {
        assertThrows(IllegalArgumentException.class, () ->
                new FirmwareExecutionProfile(
                        UUID.randomUUID(), Set.of(Capability.SYSTEM),
                        8_388_608L, // > 4 MiB
                        FirmwareExecutionProfile.MAX_INSTRUCTIONS_PER_TICK,
                        FirmwareExecutionProfile.MAX_TASKS,
                        FirmwareExecutionProfile.MAX_INSTRUCTIONS,
                        "fp"));
    }

    @Test
    void profileRejectsZeroMemory() {
        assertThrows(IllegalArgumentException.class, () ->
                new FirmwareExecutionProfile(
                        UUID.randomUUID(), Set.of(Capability.SYSTEM),
                        0,
                        FirmwareExecutionProfile.MAX_INSTRUCTIONS_PER_TICK,
                        FirmwareExecutionProfile.MAX_TASKS,
                        FirmwareExecutionProfile.MAX_INSTRUCTIONS,
                        "fp"));
    }

    @Test
    void profileRejectsExcessiveInstructionsPerTick() {
        assertThrows(IllegalArgumentException.class, () ->
                new FirmwareExecutionProfile(
                        UUID.randomUUID(), Set.of(Capability.SYSTEM),
                        FirmwareExecutionProfile.MAX_MEMORY_BYTES,
                        200_000L, // > 100,000
                        FirmwareExecutionProfile.MAX_TASKS,
                        FirmwareExecutionProfile.MAX_INSTRUCTIONS,
                        "fp"));
    }

    @Test
    void profileRejectsInvalidTaskCount() {
        assertThrows(IllegalArgumentException.class, () ->
                new FirmwareExecutionProfile(
                        UUID.randomUUID(), Set.of(Capability.SYSTEM),
                        FirmwareExecutionProfile.MAX_MEMORY_BYTES,
                        FirmwareExecutionProfile.MAX_INSTRUCTIONS_PER_TICK,
                        2, // must be exactly 1
                        FirmwareExecutionProfile.MAX_INSTRUCTIONS,
                        "fp"));
    }

    @Test
    void profileRejectsExcessiveTotalInstructions() {
        assertThrows(IllegalArgumentException.class, () ->
                new FirmwareExecutionProfile(
                        UUID.randomUUID(), Set.of(Capability.SYSTEM),
                        FirmwareExecutionProfile.MAX_MEMORY_BYTES,
                        FirmwareExecutionProfile.MAX_INSTRUCTIONS_PER_TICK,
                        FirmwareExecutionProfile.MAX_TASKS,
                        2_000_000L, // > 1,000,000
                        "fp"));
    }

    @Test
    void profileEnforcesZeroStorageAndMessageQuota() {
        FirmwareExecutionProfile profile = FirmwareExecutionProfile.createForComputer(
                UUID.randomUUID(), "test-fingerprint");

        assertEquals(0, profile.toDeviceQuota().maxStorageBytes());
        assertEquals(0, profile.toDeviceQuota().maxMessages());
    }

    // ========== B. HARDWARE CONTEXT TESTS ==========

    @Test
    void hardwareContextFromDesktopExtractsRealValues() {
        FirmwareHardwareContext ctx = FirmwareHardwareContext.fromDesktop(computer);

        assertTrue(ctx.supported());
        assertEquals("DESKTOP", ctx.platformFamily());
        assertNotNull(ctx.architecture());
        assertTrue(ctx.memoryBytes() >= 0);
        assertTrue(ctx.cpuCores() >= 0);
    }

    @Test
    void hardwareContextUnsupportedIsExplicit() {
        FirmwareHardwareContext ctx = FirmwareHardwareContext.unsupported();

        assertFalse(ctx.supported());
        assertEquals("UNKNOWN", ctx.platformFamily());
        assertEquals("UNKNOWN", ctx.architecture());
        assertEquals(0, ctx.memoryBytes());
        assertEquals(0, ctx.cpuCores());
        assertFalse(ctx.hasStorage());
        assertFalse(ctx.hasPower());
    }

    // ========== C. PROVISIONING TESTS ==========

    @Test
    void piosSourceCompilesThroughCanonicalPipeline() {
        PbcModule module = PiosProvisioner.compilePios();
        assertNotNull(module);
        assertTrue(PbcVerifier.verify(module).isValid());
    }

    @Test
    void piosImageHasCorrectMetadata() {
        FirmwareImage image = PiosProvisioner.createDefaultImage();

        assertEquals(PiosProvisioner.PIOS_IMAGE_ID, image.metadata().id().value());
        assertEquals(FirmwareFamily.PIOS, image.metadata().family());
        assertEquals(FirmwareImageRole.PRIMARY, image.metadata().role());
        assertEquals(PiosProvisioner.PIOS_VERSION, image.metadata().version());
        assertEquals(FirmwareLimits.FORMAT_VERSION, image.metadata().formatVersion());
        assertTrue(image.content().length > 0);
    }

    @Test
    void provisionDefaultPiosFirstTime() {
        FirmwareStorage storage = manager.open(computer, owner);
        boolean provisioned = PiosProvisioner.provisionIfNeeded(storage, computer, owner);
        assertTrue(provisioned);

        FirmwareStorageInspection inspection = storage.inspect(owner);
        assertTrue(inspection.activePrimary().isPresent());
        assertEquals(PiosProvisioner.PIOS_IMAGE_ID, inspection.activePrimary().get().value());
    }

    @Test
    void provisionDefaultPiosIdempotent() {
        FirmwareStorage storage = manager.open(computer, owner);
        boolean first = PiosProvisioner.provisionIfNeeded(storage, computer, owner);
        assertTrue(first);

        boolean second = PiosProvisioner.provisionIfNeeded(storage, computer, owner);
        assertFalse(second);
    }

    @Test
    void provisionDoesNotOverwriteExistingPrimary() {
        FirmwareStorage storage = manager.open(computer, owner);

        FirmwareImage custom = FirmwareImage.create(
                FirmwareImageId.of("custom-primary"),
                FirmwareFamily.CUSTOM,
                SemanticVersion.of(2, 0, 0),
                FirmwareLimits.FORMAT_VERSION,
                FirmwareImageRole.PRIMARY,
                FirmwareCompatibilityRequirements.none(),
                new byte[]{1, 2, 3}
        );
        storage.installPrimary(custom, computer, owner);

        boolean provisioned = PiosProvisioner.provisionIfNeeded(storage, computer, owner);
        assertFalse(provisioned);

        FirmwareStorageInspection inspection = storage.inspect(owner);
        assertEquals("custom-primary", inspection.activePrimary().get().value());
    }

    @Test
    void recoveryImagePreservation() {
        FirmwareStorage storage = manager.open(computer, owner);

        FirmwareImage recovery = FirmwareImage.create(
                FirmwareImageId.of("recovery-1"),
                FirmwareFamily.RECOVERY,
                SemanticVersion.of(1, 0, 0),
                FirmwareLimits.FORMAT_VERSION,
                FirmwareImageRole.RECOVERY,
                FirmwareCompatibilityRequirements.none(),
                new byte[]{1, 2, 3}
        );
        storage.installRecovery(recovery, computer, owner);

        PiosProvisioner.provisionIfNeeded(storage, computer, owner);

        FirmwareRecoveryStatus recoveryStatus = storage.recoveryStatus(owner);
        assertTrue(recoveryStatus.available());
        assertEquals("recovery-1", recoveryStatus.installation().get().imageId().value());
    }

    // ========== D. LIFECYCLE TESTS ==========

    @Test
    void startFirmwareNoFirmwareInstalled() {
        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        FirmwareStartupResult result = coordinator.startFirmware(computer, owner);

        assertEquals(FirmwareStartupStatus.NO_FIRMWARE, result.status());
        assertEquals("NO_ACTIVE_FIRMWARE", result.failureCode());
        assertFalse(coordinator.hasActiveSession(computer.id()));
    }

    @Test
    void startFirmwareRegistersSessionWithoutExecuting() {
        FirmwareStorage storage = manager.open(computer, owner);
        PiosProvisioner.provisionIfNeeded(storage, computer, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        FirmwareStartupResult result = coordinator.startFirmware(computer, owner);

        // Should be REGISTERED, not READY — startFirmware does not execute to completion
        assertEquals(FirmwareStartupStatus.REGISTERED, result.status());
        assertTrue(coordinator.hasActiveSession(computer.id()));
    }

    @Test
    void duplicateSessionPrevention() {
        FirmwareStorage storage = manager.open(computer, owner);
        PiosProvisioner.provisionIfNeeded(storage, computer, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);

        FirmwareStartupResult result1 = coordinator.startFirmware(computer, owner);
        assertEquals(FirmwareStartupStatus.REGISTERED, result1.status());

        // Second start should be rejected
        FirmwareStartupResult result2 = coordinator.startFirmware(computer, owner);
        assertEquals(FirmwareStartupStatus.FAILED, result2.status());
        assertEquals("DUPLICATE_SESSION", result2.failureCode());
    }

    @Test
    void tickAdvancesSession() {
        FirmwareStorage storage = manager.open(computer, owner);
        PiosProvisioner.provisionIfNeeded(storage, computer, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        coordinator.startFirmware(computer, owner);

        assertTrue(coordinator.hasActiveSession(computer.id()));

        // Tick should advance the session
        coordinator.tickFirmware();

        var state = coordinator.getSessionState(computer.id());
        assertTrue(state.isPresent());
    }

    @Test
    void terminateFirmwareAfterStartup() {
        FirmwareStorage storage = manager.open(computer, owner);
        PiosProvisioner.provisionIfNeeded(storage, computer, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        coordinator.startFirmware(computer, owner);

        assertTrue(coordinator.hasActiveSession(computer.id()));

        // Terminate after startFirmware returned
        boolean terminated = coordinator.terminateFirmware(computer.id());
        assertTrue(terminated);
        assertFalse(coordinator.hasActiveSession(computer.id()));
    }

    @Test
    void terminateFirmwareNoActiveSession() {
        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        boolean terminated = coordinator.terminateFirmware(UUID.randomUUID());
        assertFalse(terminated);
    }

    @Test
    void repeatedTerminationIsSafe() {
        FirmwareStorage storage = manager.open(computer, owner);
        PiosProvisioner.provisionIfNeeded(storage, computer, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        coordinator.startFirmware(computer, owner);

        boolean first = coordinator.terminateFirmware(computer.id());
        assertTrue(first);

        boolean second = coordinator.terminateFirmware(computer.id());
        assertFalse(second); // Already terminated
    }

    @Test
    void shutdownCleansUpSessions() {
        FirmwareStorage storage = manager.open(computer, owner);
        PiosProvisioner.provisionIfNeeded(storage, computer, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        coordinator.startFirmware(computer, owner);

        assertTrue(coordinator.hasActiveSession(computer.id()));

        coordinator.shutdown();
        assertFalse(coordinator.hasActiveSession(computer.id()));
    }

    @Test
    void getSessionStateReturnsState() {
        FirmwareStorage storage = manager.open(computer, owner);
        PiosProvisioner.provisionIfNeeded(storage, computer, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        coordinator.startFirmware(computer, owner);

        var state = coordinator.getSessionState(computer.id());
        assertTrue(state.isPresent());
        assertEquals(FirmwareStartupStatus.REGISTERED, state.get().status());
    }

    @Test
    void getSessionStateReturnsEmptyForUnknownComputer() {
        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        var state = coordinator.getSessionState(UUID.randomUUID());
        assertTrue(state.isEmpty());
    }

    // ========== E. END-TO-END PIOS LIFECYCLE ==========

    @Test
    void piosReadyEndToEnd() {
        DesktopComputer full = fullComputer(UUID.nameUUIDFromBytes("computer-full".getBytes(StandardCharsets.UTF_8)));
        FirmwareStorage storage = manager.open(full, owner);
        PiosProvisioner.provisionIfNeeded(storage, full, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        FirmwareStartupResult result = coordinator.startFirmware(full, owner);
        assertEquals(FirmwareStartupStatus.REGISTERED, result.status());
        assertTrue(coordinator.hasActiveSession(full.id()));

        coordinator.tickFirmware();

        assertFalse(coordinator.hasActiveSession(full.id()));
        var state = coordinator.getSessionState(full.id());
        assertTrue(state.isPresent());
        assertEquals(FirmwareStartupStatus.READY, state.get().status());
    }

    @Test
    void piosIncompatibleHardwareEndToEnd() {
        DesktopComputer laptop = platformComputer(
                UUID.nameUUIDFromBytes("computer-laptop-unknown-fw".getBytes(StandardCharsets.UTF_8)),
                DevicePlatforms.LAPTOP_FIRMWARE_KEY, DevicePlatforms.laptopFirmwareUnknown());
        FirmwareStorage storage = manager.open(laptop, owner);
        PiosProvisioner.provisionIfNeeded(storage, laptop, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        FirmwareStartupResult result = coordinator.startFirmware(laptop, owner);
        assertEquals(FirmwareStartupStatus.REGISTERED, result.status());

        coordinator.tickFirmware();

        assertFalse(coordinator.hasActiveSession(laptop.id()));
        var state = coordinator.getSessionState(laptop.id());
        assertTrue(state.isPresent());
        assertEquals(FirmwareStartupStatus.INCOMPATIBLE, state.get().status());
    }

    @Test
    void piosInsufficientHardwareIsNotReady() {
        FirmwareStorage storage = manager.open(computer, owner);
        PiosProvisioner.provisionIfNeeded(storage, computer, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        coordinator.startFirmware(computer, owner);
        coordinator.tickFirmware();

        assertFalse(coordinator.hasActiveSession(computer.id()));
        var state = coordinator.getSessionState(computer.id());
        assertTrue(state.isPresent());
        // Motherboard-only machine lacks memory/CPU/storage/power: PIOS reports
        // insufficient information (guest code 2), which maps to FAILED, never READY.
        assertEquals(FirmwareStartupStatus.FAILED, state.get().status());
    }

    @Test
    void multiTickCompletionReachesReady() {
        DesktopComputer target = computer(UUID.nameUUIDFromBytes("computer-loop".getBytes(StandardCharsets.UTF_8)),
                board(DesktopFixtureModels.MOTHERBOARD_ID,
                        UUID.nameUUIDFromBytes("board-loop".getBytes(StandardCharsets.UTF_8))));
        FirmwareStorage storage = manager.open(target, owner);
        storage.installPrimary(loopImage("loop-primary", 20_000), target, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        assertEquals(FirmwareStartupStatus.REGISTERED, coordinator.startFirmware(target, owner).status());

        int ticks = 0;
        while (coordinator.hasActiveSession(target.id()) && ticks < 40) {
            coordinator.tickFirmware();
            ticks++;
        }

        assertFalse(coordinator.hasActiveSession(target.id()));
        assertTrue(ticks > 1, "Firmware with a bounded loop must advance over multiple ticks, took " + ticks);
        var state = coordinator.getSessionState(target.id());
        assertTrue(state.isPresent());
        assertEquals(FirmwareStartupStatus.READY, state.get().status());
    }

    @Test
    void resourceExhaustionReachesTimeout() {
        DesktopComputer target = computer(UUID.nameUUIDFromBytes("computer-exhaust".getBytes(StandardCharsets.UTF_8)),
                board(DesktopFixtureModels.MOTHERBOARD_ID,
                        UUID.nameUUIDFromBytes("board-exhaust".getBytes(StandardCharsets.UTF_8))));
        FirmwareStorage storage = manager.open(target, owner);
        storage.installPrimary(loopImage("exhaust-primary", 2_000_000), target, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        assertEquals(FirmwareStartupStatus.REGISTERED, coordinator.startFirmware(target, owner).status());

        int ticks = 0;
        while (coordinator.hasActiveSession(target.id()) && ticks < 60) {
            coordinator.tickFirmware();
            ticks++;
        }

        assertFalse(coordinator.hasActiveSession(target.id()));
        var state = coordinator.getSessionState(target.id());
        assertTrue(state.isPresent());
        assertEquals(FirmwareStartupStatus.TIMEOUT, state.get().status());
    }

    @Test
    void malformedPbcNeverReachScheduler() {
        FirmwareStorage storage = manager.open(computer, owner);
        FirmwareImage garbage = FirmwareImage.create(
                FirmwareImageId.of("garbage-primary"),
                FirmwareFamily.CUSTOM,
                SemanticVersion.of(1, 0, 0),
                FirmwareLimits.FORMAT_VERSION,
                FirmwareImageRole.PRIMARY,
                FirmwareCompatibilityRequirements.none(),
                new byte[]{1, 2, 3, 4, 5, 6, 7, 8});
        storage.installPrimary(garbage, computer, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        FirmwareStartupResult result = coordinator.startFirmware(computer, owner);

        assertEquals(FirmwareStartupStatus.FAILED, result.status());
        assertEquals("INVALID_PBC", result.failureCode());
        assertFalse(coordinator.hasActiveSession(computer.id()));
    }

    // ========== C. CONCURRENCY ==========

    @Test
    void concurrentStartSameComputerCreatesOneSession() throws Exception {
        FirmwareStorage storage = manager.open(computer, owner);
        PiosProvisioner.provisionIfNeeded(storage, computer, owner);
        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);

        int threads = 2;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<FirmwareStartupResult> results = Collections.synchronizedList(new ArrayList<>());
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Thread thread = new Thread(() -> {
                ready.countDown();
                try {
                    go.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                results.add(coordinator.startFirmware(computer, owner));
            });
            thread.start();
            workers.add(thread);
        }
        ready.await();
        go.countDown();
        for (Thread thread : workers) {
            thread.join();
        }

        assertEquals(2, results.size());
        assertEquals(1, results.stream()
                .filter(r -> r.status() == FirmwareStartupStatus.REGISTERED).count());
        assertEquals(1, results.stream()
                .filter(r -> "DUPLICATE_SESSION".equals(r.failureCode())).count());
        assertTrue(coordinator.hasActiveSession(computer.id()));
    }

    @Test
    void differentComputersHaveIndependentSessions() {
        DesktopComputer other = computer(UUID.nameUUIDFromBytes("computer-b".getBytes(StandardCharsets.UTF_8)),
                board(DesktopFixtureModels.MOTHERBOARD_ID,
                        UUID.nameUUIDFromBytes("board-b".getBytes(StandardCharsets.UTF_8))));
        PiosProvisioner.provisionIfNeeded(manager.open(computer, owner), computer, owner);
        PiosProvisioner.provisionIfNeeded(manager.open(other, owner), other, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        assertEquals(FirmwareStartupStatus.REGISTERED, coordinator.startFirmware(computer, owner).status());
        assertEquals(FirmwareStartupStatus.REGISTERED, coordinator.startFirmware(other, owner).status());
        assertTrue(coordinator.hasActiveSession(computer.id()));
        assertTrue(coordinator.hasActiveSession(other.id()));

        assertTrue(coordinator.terminateFirmware(computer.id()));
        assertFalse(coordinator.hasActiveSession(computer.id()));
        assertTrue(coordinator.hasActiveSession(other.id()));
    }

    @Test
    void terminationRacingTickIsSafe() throws Exception {
        FirmwareStorage storage = manager.open(computer, owner);
        PiosProvisioner.provisionIfNeeded(storage, computer, owner);
        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        coordinator.startFirmware(computer, owner);

        CountDownLatch go = new CountDownLatch(1);
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread ticker = new Thread(() -> {
            try {
                go.await();
                for (int i = 0; i < 100; i++) {
                    coordinator.tickFirmware();
                }
            } catch (Throwable t) {
                error.set(t);
            }
        });
        Thread terminator = new Thread(() -> {
            try {
                go.await();
                coordinator.terminateFirmware(computer.id());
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
            throw new AssertionError("Concurrent tick/termination raised", error.get());
        }
        assertFalse(coordinator.hasActiveSession(computer.id()));
    }

    @Test
    void newSessionSupersedesStaleFinalState() {
        FirmwareStorage storage = manager.open(computer, owner);
        PiosProvisioner.provisionIfNeeded(storage, computer, owner);
        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);

        coordinator.startFirmware(computer, owner);
        coordinator.tickFirmware();
        assertFalse(coordinator.hasActiveSession(computer.id()));
        assertTrue(coordinator.getSessionState(computer.id()).isPresent());

        FirmwareStartupResult second = coordinator.startFirmware(computer, owner);
        assertEquals(FirmwareStartupStatus.REGISTERED, second.status());
        var state = coordinator.getSessionState(computer.id());
        assertTrue(state.isPresent());
        assertEquals(FirmwareStartupStatus.REGISTERED, state.get().status());
    }

    // ========== F. TERMINAL-STATE PRESERVATION (CONCURRENCY REMEDIATION) ==========

    @Test
    void terminationAfterCompletionPreservesReadyResult() {
        DesktopComputer full = fullComputer(UUID.nameUUIDFromBytes("computer-term-ready".getBytes(StandardCharsets.UTF_8)));
        FirmwareStorage storage = manager.open(full, owner);
        PiosProvisioner.provisionIfNeeded(storage, full, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        assertEquals(FirmwareStartupStatus.REGISTERED, coordinator.startFirmware(full, owner).status());
        coordinator.tickFirmware();
        assertFalse(coordinator.hasActiveSession(full.id()));

        var before = coordinator.getSessionState(full.id());
        assertTrue(before.isPresent());
        assertEquals(FirmwareStartupStatus.READY, before.get().status());
        assertTrue(before.get().result().isPresent());
        assertEquals(0, ((IntValue) before.get().result().get().value().orElseThrow()).value());

        // Termination after completion must not overwrite the completed READY state.
        assertFalse(coordinator.terminateFirmware(full.id()));
        var after = coordinator.getSessionState(full.id());
        assertTrue(after.isPresent());
        assertEquals(FirmwareStartupStatus.READY, after.get().status());
        assertEquals(before.get().result(), after.get().result());
        assertEquals(before.get().instructionsExecuted(), after.get().instructionsExecuted());
    }

    @Test
    void terminationAfterFailurePreservesFailedResult() {
        // Motherboard-only machine: PIOS reports insufficient information (guest
        // code 2), which the host maps to FAILED with the actual guest result.
        FirmwareStorage storage = manager.open(computer, owner);
        PiosProvisioner.provisionIfNeeded(storage, computer, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        assertEquals(FirmwareStartupStatus.REGISTERED, coordinator.startFirmware(computer, owner).status());
        coordinator.tickFirmware();
        assertFalse(coordinator.hasActiveSession(computer.id()));

        var before = coordinator.getSessionState(computer.id());
        assertTrue(before.isPresent());
        assertEquals(FirmwareStartupStatus.FAILED, before.get().status());
        assertTrue(before.get().result().isPresent());
        assertEquals(2, ((IntValue) before.get().result().get().value().orElseThrow()).value());

        assertFalse(coordinator.terminateFirmware(computer.id()));
        var after = coordinator.getSessionState(computer.id());
        assertTrue(after.isPresent());
        assertEquals(FirmwareStartupStatus.FAILED, after.get().status());
        assertEquals(before.get().result(), after.get().result());
    }

    @Test
    void terminationAfterTimeoutPreservesFailureResult() {
        DesktopComputer target = computer(UUID.nameUUIDFromBytes("computer-term-timeout".getBytes(StandardCharsets.UTF_8)),
                board(DesktopFixtureModels.MOTHERBOARD_ID,
                        UUID.nameUUIDFromBytes("board-term-timeout".getBytes(StandardCharsets.UTF_8))));
        FirmwareStorage storage = manager.open(target, owner);
        storage.installPrimary(loopImage("term-exhaust-primary", 2_000_000), target, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        assertEquals(FirmwareStartupStatus.REGISTERED, coordinator.startFirmware(target, owner).status());
        int ticks = 0;
        while (coordinator.hasActiveSession(target.id()) && ticks < 60) {
            coordinator.tickFirmware();
            ticks++;
        }
        assertFalse(coordinator.hasActiveSession(target.id()));

        var before = coordinator.getSessionState(target.id());
        assertTrue(before.isPresent());
        assertEquals(FirmwareStartupStatus.TIMEOUT, before.get().status());
        assertTrue(before.get().result().isPresent());
        // The scheduler task failed with the actual instruction-limit diagnostic.
        assertEquals(VmExecutionStatus.INSTRUCTION_LIMIT_EXCEEDED, before.get().result().get().status());

        assertFalse(coordinator.terminateFirmware(target.id()));
        var after = coordinator.getSessionState(target.id());
        assertTrue(after.isPresent());
        assertEquals(FirmwareStartupStatus.TIMEOUT, after.get().status());
        assertEquals(before.get().result(), after.get().result());
    }

    @Test
    void terminationWhileExecutingThenTickKeepsTerminatedState() {
        DesktopComputer target = computer(UUID.nameUUIDFromBytes("computer-term-exec".getBytes(StandardCharsets.UTF_8)),
                board(DesktopFixtureModels.MOTHERBOARD_ID,
                        UUID.nameUUIDFromBytes("board-term-exec".getBytes(StandardCharsets.UTF_8))));
        FirmwareStorage storage = manager.open(target, owner);
        storage.installPrimary(loopImage("term-loop-primary", 50_000), target, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        assertEquals(FirmwareStartupStatus.REGISTERED, coordinator.startFirmware(target, owner).status());
        assertTrue(coordinator.hasActiveSession(target.id()));

        // Terminate a non-terminal task: cancellation is finalized into a real
        // CANCELLED scheduler result, never a fabricated completion.
        assertTrue(coordinator.terminateFirmware(target.id()));
        assertFalse(coordinator.hasActiveSession(target.id()));
        var state = coordinator.getSessionState(target.id());
        assertTrue(state.isPresent());
        assertEquals(FirmwareStartupStatus.TERMINATED, state.get().status());
        assertTrue(state.get().result().isPresent());
        assertEquals(VmExecutionStatus.CANCELLED, state.get().result().get().status());

        // Subsequent ticks must not revive the session or overwrite the result.
        for (int i = 0; i < 5; i++) {
            coordinator.tickFirmware();
        }
        assertFalse(coordinator.hasActiveSession(target.id()));
        var after = coordinator.getSessionState(target.id());
        assertTrue(after.isPresent());
        assertEquals(FirmwareStartupStatus.TERMINATED, after.get().status());
        assertEquals(state.get().result(), after.get().result());
    }

    @Test
    void terminationRacingTickNeverInvertsTerminalResult() throws Exception {
        DesktopComputer full = fullComputer(UUID.nameUUIDFromBytes("computer-race".getBytes(StandardCharsets.UTF_8)));
        FirmwareStorage storage = manager.open(full, owner);
        PiosProvisioner.provisionIfNeeded(storage, full, owner);
        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);

        for (int attempt = 0; attempt < 25; attempt++) {
            assertEquals(FirmwareStartupStatus.REGISTERED, coordinator.startFirmware(full, owner).status());

            CountDownLatch go = new CountDownLatch(1);
            AtomicReference<Throwable> error = new AtomicReference<>();
            Thread ticker = new Thread(() -> {
                try {
                    go.await();
                    coordinator.tickFirmware();
                } catch (Throwable t) {
                    error.set(t);
                }
            });
            Thread terminator = new Thread(() -> {
                try {
                    go.await();
                    coordinator.terminateFirmware(full.id());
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

            // Resolve any cancellation-pending session through normal ticks.
            for (int i = 0; i < 10 && coordinator.hasActiveSession(full.id()); i++) {
                coordinator.tickFirmware();
            }
            assertFalse(coordinator.hasActiveSession(full.id()));

            var state = coordinator.getSessionState(full.id());
            assertTrue(state.isPresent());
            var s = state.get();
            if (s.status() == FirmwareStartupStatus.READY) {
                // Tick won: the task completed with the guest's actual success result.
                assertTrue(s.result().isPresent());
                assertEquals(VmExecutionStatus.COMPLETED, s.result().get().status());
                assertEquals(0, ((IntValue) s.result().get().value().orElseThrow()).value());
            } else if (s.status() == FirmwareStartupStatus.TERMINATED) {
                // Termination won while non-terminal: a real CANCELLED result.
                assertTrue(s.result().isPresent());
                assertEquals(VmExecutionStatus.CANCELLED, s.result().get().status());
            } else {
                fail("Incoherent final state after race: " + s.status());
            }

            // A later termination is idempotent and cannot invert the outcome.
            assertFalse(coordinator.terminateFirmware(full.id()));
            assertEquals(s.status(), coordinator.getSessionState(full.id()).get().status());
        }
    }

    @Test
    void shutdownAfterCompletionPreservesReadyResult() {
        DesktopComputer full = fullComputer(UUID.nameUUIDFromBytes("computer-shutdown-ready".getBytes(StandardCharsets.UTF_8)));
        FirmwareStorage storage = manager.open(full, owner);
        PiosProvisioner.provisionIfNeeded(storage, full, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        assertEquals(FirmwareStartupStatus.REGISTERED, coordinator.startFirmware(full, owner).status());
        coordinator.tickFirmware();
        assertFalse(coordinator.hasActiveSession(full.id()));

        var before = coordinator.getSessionState(full.id());
        assertTrue(before.isPresent());
        assertEquals(FirmwareStartupStatus.READY, before.get().status());

        coordinator.shutdown();
        var after = coordinator.getSessionState(full.id());
        assertTrue(after.isPresent());
        assertEquals(FirmwareStartupStatus.READY, after.get().status());
        assertEquals(before.get().result(), after.get().result());
    }

    @Test
    void shutdownWhileExecutingCancelsWithoutFabricatedResult() {
        DesktopComputer target = computer(UUID.nameUUIDFromBytes("computer-shutdown-exec".getBytes(StandardCharsets.UTF_8)),
                board(DesktopFixtureModels.MOTHERBOARD_ID,
                        UUID.nameUUIDFromBytes("board-shutdown-exec".getBytes(StandardCharsets.UTF_8))));
        FirmwareStorage storage = manager.open(target, owner);
        storage.installPrimary(loopImage("shutdown-loop-primary", 50_000), target, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        assertEquals(FirmwareStartupStatus.REGISTERED, coordinator.startFirmware(target, owner).status());
        coordinator.tickFirmware();
        assertTrue(coordinator.hasActiveSession(target.id()));

        coordinator.shutdown();
        assertFalse(coordinator.hasActiveSession(target.id()));
        var state = coordinator.getSessionState(target.id());
        assertTrue(state.isPresent());
        // Cancellation is reported from a real CANCELLED scheduler result — never
        // a fabricated COMPLETED/READY outcome.
        assertEquals(FirmwareStartupStatus.TERMINATED, state.get().status());
        assertNotEquals(FirmwareStartupStatus.READY, state.get().status());
        assertTrue(state.get().result().isPresent());
        assertEquals(VmExecutionStatus.CANCELLED, state.get().result().get().status());
    }

    @Test
    void repeatedTerminationIsIdempotentAndPreservesFinalState() {
        DesktopComputer target = computer(UUID.nameUUIDFromBytes("computer-term-repeat".getBytes(StandardCharsets.UTF_8)),
                board(DesktopFixtureModels.MOTHERBOARD_ID,
                        UUID.nameUUIDFromBytes("board-term-repeat".getBytes(StandardCharsets.UTF_8))));
        FirmwareStorage storage = manager.open(target, owner);
        storage.installPrimary(loopImage("term-repeat-primary", 50_000), target, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        assertEquals(FirmwareStartupStatus.REGISTERED, coordinator.startFirmware(target, owner).status());

        assertTrue(coordinator.terminateFirmware(target.id()));
        var first = coordinator.getSessionState(target.id());
        assertTrue(first.isPresent());
        assertEquals(FirmwareStartupStatus.TERMINATED, first.get().status());

        assertFalse(coordinator.terminateFirmware(target.id()));
        assertFalse(coordinator.terminateFirmware(target.id()));
        var after = coordinator.getSessionState(target.id());
        assertTrue(after.isPresent());
        assertEquals(FirmwareStartupStatus.TERMINATED, after.get().status());
        assertEquals(first.get().result(), after.get().result());
        assertEquals(first.get().instructionsExecuted(), after.get().instructionsExecuted());
    }

    @Test
    void staleSessionCannotOverwriteNewerSessionsFinalState() {
        // Session A: bounded loop returning success -> READY.
        FirmwareStorage storage = manager.open(computer, owner);
        storage.installPrimary(loopImage("stale-a-primary", 20_000, 0), computer, owner);
        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        assertEquals(FirmwareStartupStatus.REGISTERED, coordinator.startFirmware(computer, owner).status());
        int ticks = 0;
        while (coordinator.hasActiveSession(computer.id()) && ticks < 40) {
            coordinator.tickFirmware();
            ticks++;
        }
        var stateA = coordinator.getSessionState(computer.id());
        assertTrue(stateA.isPresent());
        assertEquals(FirmwareStartupStatus.READY, stateA.get().status());

        // Session B: different firmware with a different outcome (guest error -> FAILED).
        // Installing a new primary auto-selects it as the active image.
        storage.installPrimary(loopImage("stale-b-primary", 1_000, 3), computer, owner);
        assertEquals(FirmwareStartupStatus.REGISTERED, coordinator.startFirmware(computer, owner).status());

        // B's registration supersedes A's stale final state.
        var duringB = coordinator.getSessionState(computer.id());
        assertTrue(duringB.isPresent());
        assertEquals(FirmwareStartupStatus.REGISTERED, duringB.get().status());

        coordinator.tickFirmware();
        assertFalse(coordinator.hasActiveSession(computer.id()));
        var stateB = coordinator.getSessionState(computer.id());
        assertTrue(stateB.isPresent());
        // B's own final state is published — never A's stale READY result.
        assertEquals(FirmwareStartupStatus.FAILED, stateB.get().status());
        assertTrue(stateB.get().result().isPresent());
        assertEquals(3, ((IntValue) stateB.get().result().get().value().orElseThrow()).value());

        assertFalse(coordinator.terminateFirmware(computer.id()));
        assertEquals(FirmwareStartupStatus.FAILED,
                coordinator.getSessionState(computer.id()).get().status());
    }

    // ========== D. PLATFORM-NEUTRAL HARDWARE CONTEXT ==========

    @Test
    void hardwareContextCoversAllPlatformFamilies() {
        assertFamily("DESKTOP", DesktopPlatforms.ATX_KEY, DesktopPlatforms.atx());
        assertFamily("LAPTOP", DevicePlatforms.LAPTOP_KEY, DevicePlatforms.laptop());
        assertFamily("SERVER", DevicePlatforms.SERVER_KEY, DevicePlatforms.server());
        assertFamily("MICROCONTROLLER", DevicePlatforms.MCU_KEY, DevicePlatforms.microcontroller());
        assertFamily("EMBEDDED", DevicePlatforms.EMBEDDED_KEY, DevicePlatforms.embedded());
    }

    private void assertFamily(String expected, dev.powerup.hardware.desktop.DesktopPlatformKey key,
                              DesktopPlatformDefinition definition) {
        DesktopComputer machine = DesktopComputer.create(
                UUID.nameUUIDFromBytes(("family-" + expected).getBytes(StandardCharsets.UTF_8)),
                key, definition, Optional.of(owner));
        FirmwareHardwareContext ctx = FirmwareHardwareContext.fromDesktop(machine);
        assertTrue(ctx.supported(), expected + " platform must be supported");
        assertEquals(expected, ctx.platformFamily());
    }

    // ========== HELPER METHODS ==========

    private DesktopComputer fullComputer(UUID id) {
        return DesktopComputer.create(id, DesktopPlatforms.ATX_KEY, DesktopPlatforms.atx(), Optional.of(owner))
                .withComponents(List.of(
                        assignment(DesktopSlotType.MOTHERBOARD, 0,
                                board(DesktopFixtureModels.MOTHERBOARD_ID,
                                        UUID.nameUUIDFromBytes("board-full".getBytes(StandardCharsets.UTF_8))),
                                HardwareComponentRole.MOTHERBOARD),
                        assignment(DesktopSlotType.CPU, 0,
                                instance(HardwareModels.cpu().modelId(),
                                        UUID.nameUUIDFromBytes("cpu-full".getBytes(StandardCharsets.UTF_8))),
                                HardwareComponentRole.CPU),
                        assignment(DesktopSlotType.MEMORY, 0,
                                instance(HardwareModels.ram().modelId(),
                                        UUID.nameUUIDFromBytes("ram-full".getBytes(StandardCharsets.UTF_8))),
                                HardwareComponentRole.MEMORY),
                        assignment(DesktopSlotType.PSU, 0,
                                instance(DesktopFixtureModels.PSU_ID,
                                        UUID.nameUUIDFromBytes("psu-full".getBytes(StandardCharsets.UTF_8))),
                                HardwareComponentRole.PSU),
                        assignment(DesktopSlotType.STORAGE, 0,
                                instance(DesktopFixtureModels.NVME_ID,
                                        UUID.nameUUIDFromBytes("nvme-full".getBytes(StandardCharsets.UTF_8))),
                                HardwareComponentRole.STORAGE)))
                .withState(dev.powerup.hardware.desktop.DesktopAssemblyState.ASSEMBLED,
                        dev.powerup.hardware.desktop.DesktopReadinessState.READY);
    }

    private DesktopComputer platformComputer(UUID id, dev.powerup.hardware.desktop.DesktopPlatformKey key,
                                             DesktopPlatformDefinition definition) {
        return DesktopComputer.create(id, key, definition, Optional.of(owner))
                .withComponents(List.of(assignment(DesktopSlotType.MOTHERBOARD, 0,
                        board(DesktopFixtureModels.MOTHERBOARD_ID,
                                UUID.nameUUIDFromBytes("board-platform".getBytes(StandardCharsets.UTF_8))),
                        HardwareComponentRole.MOTHERBOARD)))
                .withState(dev.powerup.hardware.desktop.DesktopAssemblyState.ASSEMBLED,
                        dev.powerup.hardware.desktop.DesktopReadinessState.READY);
    }

    private DesktopComponentAssignment assignment(DesktopSlotType type, int position,
                                                  HardwareComponentInstance instance, HardwareComponentRole role) {
        return new DesktopComponentAssignment(DesktopSlotKey.singleton(type), position,
                DesktopInstalledComponent.of(instance, role));
    }

    private HardwareComponentInstance instance(String modelId, UUID id) {
        HardwareModel model = registry.findLatestActive(modelId).orElseThrow();
        return HardwareComponentInstance.create(model, modelId, owner,
                new HardwareManufacturingMetadata(model.manufacturer(), "firmware-test", Optional.of(owner)));
    }

    private FirmwareImage loopImage(String id, int iterations) {
        return loopImage(id, iterations, 0);
    }

    private FirmwareImage loopImage(String id, int iterations, int returnCode) {
        String source = """
                def firmware_main(platform_family, architecture, firmware_version,
                                  memory_bytes, cpu_cores, has_storage, has_power):
                    n = %d
                    while n > 0:
                        n = n - 1
                    return %d
                """.formatted(iterations, returnCode);
        SourceCompilationResult compiled = SourceCompiler.compile(source, id, VmExecutionProfile.defaults());
        assertTrue(compiled.success(), "Loop firmware compilation failed: " + compiled.diagnostics());
        return FirmwareImage.create(
                FirmwareImageId.of(id),
                FirmwareFamily.CUSTOM,
                SemanticVersion.of(1, 0, 0),
                FirmwareLimits.FORMAT_VERSION,
                FirmwareImageRole.PRIMARY,
                FirmwareCompatibilityRequirements.none(),
                compiled.pbc());
    }

    private DesktopComputer computer(UUID id, HardwareComponentInstance motherboard) {
        return DesktopComputer.create(id, DesktopPlatforms.ATX_KEY, DesktopPlatforms.atx(), Optional.of(owner))
                .withComponents(List.of(new DesktopComponentAssignment(
                        DesktopSlotKey.singleton(DesktopSlotType.MOTHERBOARD), 0,
                        DesktopInstalledComponent.of(motherboard, HardwareComponentRole.MOTHERBOARD))))
                .withState(dev.powerup.hardware.desktop.DesktopAssemblyState.ASSEMBLED,
                        dev.powerup.hardware.desktop.DesktopReadinessState.READY);
    }

    private HardwareComponentInstance board(String modelId, UUID id) {
        HardwareModel model = registry.findLatestActive(modelId).orElseThrow();
        return HardwareComponentInstance.create(model, modelId, owner,
                new HardwareManufacturingMetadata(model.manufacturer(), "firmware-test", Optional.of(owner)));
    }
}
