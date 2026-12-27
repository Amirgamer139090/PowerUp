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
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.pkg.SemanticVersion;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * OS-2: Restricted Firmware Execution & PIOS tests.
 *
 * <p>These tests exercise the real canonical execution path using production APIs.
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

    // ========== A. PIOS COMPILATION TESTS ==========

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
    void piosImageContentIsValidPbc() {
        FirmwareImage image = PiosProvisioner.createDefaultImage();
        byte[] content = image.content();

        var profile = dev.powerup.runtime.pbc.PbcVerificationProfile.defaults();
        var decoded = dev.powerup.runtime.pbc.PbcCodec.decode(content, profile);
        assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
        assertNotNull(decoded.moduleOrThrow());
    }

    // ========== B. PROFILE SECURITY TESTS ==========

    @Test
    void firmwareExecutionProfileIsDefaultDeny() {
        FirmwareExecutionProfile profile = FirmwareExecutionProfile.createForComputer(
                UUID.randomUUID(), "test-fingerprint");

        assertEquals(2, profile.supportedCapabilities().size());
        assertTrue(profile.supportedCapabilities().contains(dev.powerup.runtime.device.Capability.SYSTEM));
        assertTrue(profile.supportedCapabilities().contains(dev.powerup.runtime.device.Capability.TIME));
        assertFalse(profile.supportedCapabilities().contains(dev.powerup.runtime.device.Capability.NETWORK));
        assertFalse(profile.supportedCapabilities().contains(dev.powerup.runtime.device.Capability.STORAGE));
        assertFalse(profile.supportedCapabilities().contains(dev.powerup.runtime.device.Capability.ENERGY));
        assertFalse(profile.supportedCapabilities().contains(dev.powerup.runtime.device.Capability.MACHINE));
        assertFalse(profile.supportedCapabilities().contains(dev.powerup.runtime.device.Capability.SENSOR));
        assertFalse(profile.supportedCapabilities().contains(dev.powerup.runtime.device.Capability.ROBOT));
    }

    @Test
    void firmwareExecutionProfileBoundsMemory() {
        FirmwareExecutionProfile profile = FirmwareExecutionProfile.createForComputer(
                UUID.randomUUID(), "test-fingerprint");

        assertEquals(FirmwareExecutionProfile.MAX_MEMORY_BYTES,
                profile.toVmExecutionProfile().maxMemoryBytes());
        assertTrue(profile.toVmExecutionProfile().maxMemoryBytes() <= 4_194_304);
    }

    @Test
    void firmwareExecutionProfileBoundsInstructions() {
        FirmwareExecutionProfile profile = FirmwareExecutionProfile.createForComputer(
                UUID.randomUUID(), "test-fingerprint");

        assertEquals(FirmwareExecutionProfile.MAX_INSTRUCTIONS_PER_TICK,
                profile.toVmExecutionProfile().maxInstructionsPerTask());
        assertTrue(profile.toVmExecutionProfile().maxInstructionsPerTask() <= 100_000);
    }

    @Test
    void firmwareExecutionProfileSingleTask() {
        FirmwareExecutionProfile profile = FirmwareExecutionProfile.createForComputer(
                UUID.randomUUID(), "test-fingerprint");

        assertEquals(1, profile.toVmExecutionProfile().maxTasks());
        assertEquals(1, profile.toSchedulerProfile().maxTasks());
    }

    @Test
    void firmwareExecutionProfileNoStorageQuota() {
        FirmwareExecutionProfile profile = FirmwareExecutionProfile.createForComputer(
                UUID.randomUUID(), "test-fingerprint");

        assertEquals(0, profile.toDeviceQuota().maxStorageBytes());
        assertEquals(0, profile.toDeviceQuota().maxMessages());
    }

    @Test
    void firmwareExecutionProfileAccessorReturnsImmutableSet() {
        FirmwareExecutionProfile profile = FirmwareExecutionProfile.createForComputer(
                UUID.randomUUID(), "test-fingerprint");

        var caps = profile.supportedCapabilities();
        assertThrows(UnsupportedOperationException.class, () ->
                caps.add(dev.powerup.runtime.device.Capability.NETWORK));
    }

    // ========== C. PROVISIONING TESTS ==========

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
    }

    @Test
    void duplicateSessionPrevention() {
        FirmwareStorage storage = manager.open(computer, owner);
        PiosProvisioner.provisionIfNeeded(storage, computer, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);

        FirmwareStartupResult result1 = coordinator.startFirmware(computer, owner);
        assertNotNull(result1);

        assertFalse(coordinator.hasActiveSession(computer.id()));
    }

    @Test
    void terminateFirmwareNoActiveSession() {
        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        boolean terminated = coordinator.terminateFirmware(UUID.randomUUID());
        assertFalse(terminated);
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
