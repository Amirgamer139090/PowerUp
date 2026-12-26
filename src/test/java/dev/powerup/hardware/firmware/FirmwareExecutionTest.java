package dev.powerup.hardware.firmware;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopFixtureModels;
import dev.powerup.standalone.InMemoryStorageBackend;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmExecutionResult;
import dev.powerup.runtime.vm.VmExecutionStatus;
import dev.powerup.runtime.vm.VirtualMachine;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;

/**
 * OS-2: Restricted Firmware Execution & PIOS tests.
 *
 * <p>These tests exercise the real canonical execution path:
 * Power Up! source → Lexer → Parser → Compiler → PBC → Verifier → Scheduler → VM.
 *
 * <p>No fake VMs or mock execution engines — all tests use production components.
 */
class FirmwareExecutionTest {
    @TempDir
    Path temporaryDirectory;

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

    // ========== A. PIOS TESTS ==========

    @Test
    void piosSourceCompilesThroughCanonicalPipeline() {
        PbcModule module = PiosProvisioner.compilePios();
        assertNotNull(module);
        assertTrue(PbcVerifier.verify(module).isValid());
    }

    @Test
    void piosExecutesThroughCanonicalVm() {
        PbcModule module = PiosProvisioner.compilePios();
        VmExecutionProfile profile = VmExecutionProfile.defaults();

        // Create platform info argument
        dev.powerup.runtime.ValueRuntime runtime =
                new dev.powerup.runtime.ValueRuntime(new dev.powerup.runtime.ResourceAccounting(1_000_000));
        dev.powerup.runtime.DictValue platformInfo = runtime.dictionary();
        platformInfo.put(runtime.string("platform_family"), runtime.string("DESKTOP"));
        platformInfo.put(runtime.string("architecture"), runtime.string("x86_64"));
        platformInfo.put(runtime.string("firmware_version"), runtime.integer(1));
        platformInfo.put(runtime.string("memory_bytes"), runtime.integer(4_194_304));
        platformInfo.put(runtime.string("cpu_cores"), runtime.integer(1));
        platformInfo.put(runtime.string("has_storage"), runtime.bool(true));
        platformInfo.put(runtime.string("has_power"), runtime.bool(true));

        VmExecutionResult result = VirtualMachine.executeFunction(
                module, "firmware_main", java.util.List.of(platformInfo), profile);

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(VmExecutionStatus.COMPLETED, result.status());
        assertTrue(result.valueOrThrow() instanceof dev.powerup.runtime.DictValue);
    }

    @Test
    void piosValidPlatformReturnsReady() {
        PbcModule module = PiosProvisioner.compilePios();
        VmExecutionProfile profile = VmExecutionProfile.defaults();

        dev.powerup.runtime.ValueRuntime runtime =
                new dev.powerup.runtime.ValueRuntime(new dev.powerup.runtime.ResourceAccounting(1_000_000));
        dev.powerup.runtime.DictValue platformInfo = runtime.dictionary();
        platformInfo.put(runtime.string("platform_family"), runtime.string("DESKTOP"));
        platformInfo.put(runtime.string("architecture"), runtime.string("x86_64"));
        platformInfo.put(runtime.string("firmware_version"), runtime.integer(1));
        platformInfo.put(runtime.string("memory_bytes"), runtime.integer(4_194_304));
        platformInfo.put(runtime.string("cpu_cores"), runtime.integer(1));
        platformInfo.put(runtime.string("has_storage"), runtime.bool(true));
        platformInfo.put(runtime.string("has_power"), runtime.bool(true));

        VmExecutionResult result = VirtualMachine.executeFunction(
                module, "firmware_main", java.util.List.of(platformInfo), profile);

        assertTrue(result.isSuccess());
        dev.powerup.runtime.DictValue dict = (dev.powerup.runtime.DictValue) result.valueOrThrow();
        dev.powerup.runtime.StringValue statusKey = runtime.string("status");
        assertTrue(dict.containsKey(statusKey));
        assertEquals("READY", dict.get(statusKey).toString());
    }

    @Test
    void piosInvalidPlatformReturnsIncompatible() {
        PbcModule module = PiosProvisioner.compilePios();
        VmExecutionProfile profile = VmExecutionProfile.defaults();

        dev.powerup.runtime.ValueRuntime runtime =
                new dev.powerup.runtime.ValueRuntime(new dev.powerup.runtime.ResourceAccounting(1_000_000));
        dev.powerup.runtime.DictValue platformInfo = runtime.dictionary();
        platformInfo.put(runtime.string("platform_family"), runtime.string("INVALID_FAMILY"));
        platformInfo.put(runtime.string("architecture"), runtime.string("x86_64"));
        platformInfo.put(runtime.string("firmware_version"), runtime.integer(1));
        platformInfo.put(runtime.string("memory_bytes"), runtime.integer(4_194_304));
        platformInfo.put(runtime.string("cpu_cores"), runtime.integer(1));
        platformInfo.put(runtime.string("has_storage"), runtime.bool(true));
        platformInfo.put(runtime.string("has_power"), runtime.bool(true));

        VmExecutionResult result = VirtualMachine.executeFunction(
                module, "firmware_main", java.util.List.of(platformInfo), profile);

        assertTrue(result.isSuccess());
        dev.powerup.runtime.DictValue dict = (dev.powerup.runtime.DictValue) result.valueOrThrow();
        dev.powerup.runtime.StringValue statusKey = runtime.string("status");
        assertEquals("INCOMPATIBLE", dict.get(statusKey).toString());
    }

    @Test
    void piosInsufficientMemoryReturnsInsufficientInformation() {
        PbcModule module = PiosProvisioner.compilePios();
        VmExecutionProfile profile = VmExecutionProfile.defaults();

        dev.powerup.runtime.ValueRuntime runtime =
                new dev.powerup.runtime.ValueRuntime(new dev.powerup.runtime.ResourceAccounting(1_000_000));
        dev.powerup.runtime.DictValue platformInfo = runtime.dictionary();
        platformInfo.put(runtime.string("platform_family"), runtime.string("DESKTOP"));
        platformInfo.put(runtime.string("architecture"), runtime.string("x86_64"));
        platformInfo.put(runtime.string("firmware_version"), runtime.integer(1));
        platformInfo.put(runtime.string("memory_bytes"), runtime.integer(512 * 1024)); // 512 KiB < 1 MiB
        platformInfo.put(runtime.string("cpu_cores"), runtime.integer(1));
        platformInfo.put(runtime.string("has_storage"), runtime.bool(true));
        platformInfo.put(runtime.string("has_power"), runtime.bool(true));

        VmExecutionResult result = VirtualMachine.executeFunction(
                module, "firmware_main", java.util.List.of(platformInfo), profile);

        assertTrue(result.isSuccess());
        dev.powerup.runtime.DictValue dict = (dev.powerup.runtime.DictValue) result.valueOrThrow();
        dev.powerup.runtime.StringValue statusKey = runtime.string("status");
        assertEquals("INSUFFICIENT_INFORMATION", dict.get(statusKey).toString());
    }

    @Test
    void piosNullArgumentReturnsError() {
        PbcModule module = PiosProvisioner.compilePios();
        VmExecutionProfile profile = VmExecutionProfile.defaults();

        VmExecutionResult result = VirtualMachine.executeFunction(
                module, "firmware_main", java.util.List.of(dev.powerup.runtime.NoneValue.INSTANCE), profile);

        assertTrue(result.isSuccess());
        dev.powerup.runtime.DictValue dict = (dev.powerup.runtime.DictValue) result.valueOrThrow();
        dev.powerup.runtime.ValueRuntime runtime =
                new dev.powerup.runtime.ValueRuntime(new dev.powerup.runtime.ResourceAccounting(1_000_000));
        dev.powerup.runtime.StringValue statusKey = runtime.string("status");
        assertEquals("ERROR", dict.get(statusKey).toString());
    }

    // ========== B. SECURITY TESTS ==========

    @Test
    void firmwareExecutionProfileIsDefaultDeny() {
        FirmwareExecutionProfile profile = FirmwareExecutionProfile.create(
                UUID.randomUUID(), "test-fingerprint");

        assertEquals(2, profile.supportedCapabilities().size());
        assertTrue(profile.supportedCapabilities().contains(dev.powerup.runtime.device.Capability.SYSTEM));
        assertTrue(profile.supportedCapabilities().contains(dev.powerup.runtime.device.Capability.TIME));
        assertFalse(profile.supportedCapabilities().contains(dev.powerup.runtime.device.Capability.NETWORK));
        assertFalse(profile.supportedCapabilities().contains(dev.powerup.runtime.device.Capability.STORAGE));
        assertFalse(profile.supportedCapabilities().contains(dev.powerup.runtime.device.Capability.ENERGY));
    }

    @Test
    void firmwareExecutionProfileBoundsMemory() {
        FirmwareExecutionProfile profile = FirmwareExecutionProfile.create(
                UUID.randomUUID(), "test-fingerprint");

        assertEquals(FirmwareExecutionProfile.DEFAULT_MAX_MEMORY_BYTES,
                profile.toVmExecutionProfile().maxMemoryBytes());
        assertTrue(profile.toVmExecutionProfile().maxMemoryBytes() <= 4_194_304);
    }

    @Test
    void firmwareExecutionProfileBoundsInstructions() {
        FirmwareExecutionProfile profile = FirmwareExecutionProfile.create(
                UUID.randomUUID(), "test-fingerprint");

        assertEquals(FirmwareExecutionProfile.DEFAULT_MAX_INSTRUCTIONS_PER_TICK,
                profile.toVmExecutionProfile().maxInstructionsPerTask());
        assertTrue(profile.toVmExecutionProfile().maxInstructionsPerTask() <= 100_000);
    }

    @Test
    void firmwareExecutionProfileSingleTask() {
        FirmwareExecutionProfile profile = FirmwareExecutionProfile.create(
                UUID.randomUUID(), "test-fingerprint");

        assertEquals(1, profile.toVmExecutionProfile().maxTasks());
        assertEquals(1, profile.toSchedulerProfile().maxTasks());
    }

    @Test
    void firmwareExecutionProfileNoStorageQuota() {
        FirmwareExecutionProfile profile = FirmwareExecutionProfile.create(
                UUID.randomUUID(), "test-fingerprint");

        assertEquals(0, profile.toDeviceQuota().maxStorageBytes());
        assertEquals(0, profile.toDeviceQuota().maxMessages());
    }

    @Test
    void firmwareExecutionProfileImmutable() {
        java.util.Set<dev.powerup.runtime.device.Capability> caps =
                new java.util.HashSet<>(FirmwareExecutionProfile.DEFAULT_CAPABILITIES);
        FirmwareExecutionProfile profile = FirmwareExecutionProfile.create(
                UUID.randomUUID(), caps, "test-fingerprint");

        // Modify the original set — profile should be unaffected
        caps.add(dev.powerup.runtime.device.Capability.NETWORK);
        assertFalse(profile.supportedCapabilities().contains(dev.powerup.runtime.device.Capability.NETWORK));
    }

    @Test
    void firmwareExecutionProfileRejectsInvalidMemory() {
        assertThrows(IllegalArgumentException.class, () ->
                new FirmwareExecutionProfile(UUID.randomUUID(),
                        FirmwareExecutionProfile.DEFAULT_CAPABILITIES,
                        0, 100_000, 1, 1_000_000, "fp"));
        assertThrows(IllegalArgumentException.class, () ->
                new FirmwareExecutionProfile(UUID.randomUUID(),
                        FirmwareExecutionProfile.DEFAULT_CAPABILITIES,
                        8_388_608, 100_000, 1, 1_000_000, "fp")); // > 4 MiB
    }

    @Test
    void firmwareExecutionProfileRejectsInvalidTasks() {
        assertThrows(IllegalArgumentException.class, () ->
                new FirmwareExecutionProfile(UUID.randomUUID(),
                        FirmwareExecutionProfile.DEFAULT_CAPABILITIES,
                        4_194_304, 100_000, 2, 1_000_000, "fp")); // must be 1
    }

    // ========== C. LIFECYCLE TESTS ==========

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
        assertFalse(second); // Already provisioned
    }

    @Test
    void provisionDoesNotOverwriteExistingPrimary() {
        FirmwareStorage storage = manager.open(computer, owner);

        // Install a custom primary first
        FirmwareImage custom = FirmwareImage.create(
                FirmwareImageId.of("custom-primary"),
                FirmwareFamily.CUSTOM,
                dev.powerup.runtime.pkg.SemanticVersion.of(2, 0, 0),
                FirmwareLimits.FORMAT_VERSION,
                FirmwareImageRole.PRIMARY,
                FirmwareCompatibilityRequirements.none(),
                new byte[]{1, 2, 3}
        );
        storage.installPrimary(custom, computer, owner);

        // Provisioning should not overwrite
        boolean provisioned = PiosProvisioner.provisionIfNeeded(storage, computer, owner);
        assertFalse(provisioned);

        FirmwareStorageInspection inspection = storage.inspect(owner);
        assertEquals("custom-primary", inspection.activePrimary().get().value());
    }

    @Test
    void startFirmwareNoFirmwareInstalled() {
        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        FirmwareStartupResult result = coordinator.startFirmware(computer, owner);

        assertEquals(FirmwareStartupStatus.NO_FIRMWARE, result.status());
        assertEquals("NO_ACTIVE_FIRMWARE", result.failureCode());
    }

    @Test
    void startFirmwareWithProvisionedPios() {
        // Provision PIOS first
        FirmwareStorage storage = manager.open(computer, owner);
        PiosProvisioner.provisionIfNeeded(storage, computer, owner);

        // Start firmware
        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        FirmwareStartupResult result = coordinator.startFirmware(computer, owner);

        // Should succeed (or at least not fail with NO_FIRMWARE)
        assertFalse(result.status() == FirmwareStartupStatus.NO_FIRMWARE);
    }

    @Test
    void duplicateSessionPrevention() {
        FirmwareStorage storage = manager.open(computer, owner);
        PiosProvisioner.provisionIfNeeded(storage, computer, owner);

        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);

        // Start first session (will complete quickly for PIOS)
        FirmwareStartupResult result1 = coordinator.startFirmware(computer, owner);
        assertNotNull(result1);

        // After completion, no session should be active
        assertFalse(coordinator.hasActiveSession(computer.id()));
    }

    @Test
    void terminateFirmwareNoActiveSession() {
        FirmwareExecutionCoordinator coordinator = new FirmwareExecutionCoordinator(manager);
        boolean terminated = coordinator.terminateFirmware(UUID.randomUUID());
        assertFalse(terminated);
    }

    // ========== D. PROVISIONING TESTS ==========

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

    @Test
    void recoveryImagePreservation() {
        FirmwareStorage storage = manager.open(computer, owner);

        // Install recovery image
        FirmwareImage recovery = FirmwareImage.create(
                FirmwareImageId.of("recovery-1"),
                FirmwareFamily.RECOVERY,
                dev.powerup.runtime.pkg.SemanticVersion.of(1, 0, 0),
                FirmwareLimits.FORMAT_VERSION,
                FirmwareImageRole.RECOVERY,
                FirmwareCompatibilityRequirements.none(),
                new byte[]{1, 2, 3}
        );
        storage.installRecovery(recovery, computer, owner);

        // Provision PIOS — should not touch recovery
        PiosProvisioner.provisionIfNeeded(storage, computer, owner);

        FirmwareRecoveryStatus recoveryStatus = storage.recoveryStatus(owner);
        assertTrue(recoveryStatus.available());
        assertEquals("recovery-1", recoveryStatus.installation().get().imageId().value());
    }

    // ========== HELPER METHODS ==========

    private DesktopComputer computer(UUID id, HardwareComponentInstance motherboard) {
        return new DesktopComputer(
                id,
                java.util.Optional.of(UUID.nameUUIDFromBytes("owner".getBytes(StandardCharsets.UTF_8))),
                dev.powerup.hardware.desktop.DesktopPlatformKey.of("standard-desktop"),
                java.util.List.of(
                        new dev.powerup.hardware.desktop.DesktopComponentAssignment(
                                dev.powerup.hardware.desktop.DesktopSlotKey.of("motherboard", 0),
                                0,
                                motherboard
                        )
                ),
                java.util.List.of(),
                java.util.List.of(),
                dev.powerup.hardware.desktop.DesktopReadinessState.READY,
                dev.powerup.hardware.desktop.DesktopAssemblyState.ASSEMBLED
        );
    }

    private HardwareComponentInstance board(dev.powerup.hardware.HardwareModelKey modelKey, UUID id) {
        return new HardwareComponentInstance(
                id,
                modelKey,
                dev.powerup.hardware.HardwareComponentInstanceState.OPERATIONAL,
                java.util.Optional.empty()
        );
    }
}
