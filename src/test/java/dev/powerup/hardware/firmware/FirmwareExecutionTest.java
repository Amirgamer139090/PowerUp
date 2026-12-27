package dev.powerup.hardware.firmware;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.HardwareManufacturingMetadata;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopComponentAssignment;
import dev.powerup.hardware.desktop.DesktopFixtureModels;
import dev.powerup.hardware.desktop.DesktopInstalledComponent;
import dev.powerup.hardware.desktop.DesktopPlatforms;
import dev.powerup.hardware.desktop.DesktopSlotKey;
import dev.powerup.hardware.desktop.DesktopSlotType;
import dev.powerup.standalone.InMemoryStorageBackend;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.pkg.SemanticVersion;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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

    // ========== HELPER METHODS ==========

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
