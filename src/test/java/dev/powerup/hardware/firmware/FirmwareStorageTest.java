package dev.powerup.hardware.firmware;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentInstanceState;
import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.HardwareManufacturingMetadata;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelKey;
import dev.powerup.hardware.HardwareModelReferenceStatus;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.desktop.DesktopComponentAssignment;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopFixtureModels;
import dev.powerup.hardware.desktop.DesktopInstalledComponent;
import dev.powerup.hardware.desktop.DesktopPlatformCatalog;
import dev.powerup.hardware.desktop.DesktopPlatformKey;
import dev.powerup.hardware.desktop.DesktopPlatformReferenceStatus;
import dev.powerup.hardware.desktop.DesktopPlatforms;
import dev.powerup.hardware.desktop.DesktopSlotKey;
import dev.powerup.hardware.desktop.DesktopSlotType;
import dev.powerup.hardware.platform.PlatformFamily;
import dev.powerup.runtime.pkg.SemanticVersion;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.storage.StorageProfile;
import dev.powerup.standalone.InMemoryStorageBackend;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.function.Executable;

class FirmwareStorageTest {
    private static final StorageIdentifier ACTIVE = StorageIdentifier.of("data", "firmware/active.bin");

    @TempDir
    Path temporaryDirectory;

    private final UUID owner = UUID.nameUUIDFromBytes("firmware-owner".getBytes(StandardCharsets.UTF_8));
    private FirmwareLimits limits;
    private HardwareModelRegistry registry;
    private DesktopComputer computer;

    @BeforeEach
    void setUp() {
        limits = FirmwareLimits.defaults();
        registry = HardwareModelRegistry.withBuiltins();
        DesktopFixtureModels.registerBuiltins(registry);
        computer = computer(UUID.nameUUIDFromBytes("computer-a".getBytes(StandardCharsets.UTF_8)),
                board(DesktopFixtureModels.MOTHERBOARD_ID, UUID.nameUUIDFromBytes("board-a".getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    void motherboardBindingReplacementAndIsolation() {
        FirmwareStorageManager manager = new FirmwareStorageManager(
                binding -> new InMemoryStorageBackend(limits.storageProfile()), limits);
        FirmwareStorage first = manager.open(computer, owner);
        FirmwareImage primary = image("primary-a", FirmwareImageRole.PRIMARY, new byte[]{1, 2, 3});
        first.installPrimary(primary, computer, owner);
        HardwareComponentInstance replacement = board(DesktopFixtureModels.MOTHERBOARD_ID,
                UUID.nameUUIDFromBytes("board-b".getBytes(StandardCharsets.UTF_8)));
        DesktopComputer replaced = computer(replacedId(), replacement);
        FirmwareStorage second = manager.open(replaced, owner);
        assertFalse(second.binding().equals(first.binding()));
        assertTrue(second.listImages(owner).isEmpty());
        assertEquals(1, manager.find(first.binding().motherboardId()).orElseThrow().listImages(owner).size());
        assertEquals(2, manager.size());
        DesktopComputer conflicting = computer(UUID.nameUUIDFromBytes("computer-conflict".getBytes(StandardCharsets.UTF_8)),
                replacement);
        assertThrows(FirmwareException.class, () -> manager.open(conflicting, owner));
    }

    @Test
    void missingMotherboardAndOwnershipAreRejected() {
        DesktopComputer missing = computer.withComponents(List.of());
        assertFirmware("MOTHERBOARD_NOT_FOUND", () -> FirmwareMotherboards.binding(missing, owner));
        FirmwareStorage storage = storage(computer, new InMemoryStorageBackend(limits.storageProfile()));
        UUID other = UUID.nameUUIDFromBytes("other-owner".getBytes(StandardCharsets.UTF_8));
        assertFirmware("OWNERSHIP_DENIED", () -> storage.inspect(other));
        DesktopComputer otherComputer = computer(UUID.nameUUIDFromBytes("computer-b".getBytes(StandardCharsets.UTF_8)),
                board(DesktopFixtureModels.MOTHERBOARD_ID, UUID.nameUUIDFromBytes("board-c".getBytes(StandardCharsets.UTF_8))));
        assertFirmware("COMPUTER_BINDING_MISMATCH", () -> storage.installPrimary(
                image("primary-b", FirmwareImageRole.PRIMARY, new byte[]{1}), otherComputer, owner));
    }

    @Test
    void primaryCustomRecoveryLifecycleAndProtection() {
        FirmwareStorage storage = storage(computer, new InMemoryStorageBackend(limits.storageProfile()));
        FirmwareImage first = image("primary-1", FirmwareImageRole.PRIMARY, new byte[]{1});
        FirmwareImage second = image("primary-2", FirmwareImageRole.PRIMARY, new byte[]{2});
        storage.installPrimary(first, computer, owner);
        storage.installPrimary(second, computer, owner);
        assertEquals(second.metadata().id(), storage.inspect(owner).activePrimary().orElseThrow());
        assertEquals(2, storage.listImages(owner).size());
        storage.selectPrimary(first.metadata().id(), computer, owner);
        assertEquals(first.metadata().id(), storage.inspect(owner).activePrimary().orElseThrow());
        FirmwareImage custom = image("custom-1", FirmwareImageRole.CUSTOM, new byte[]{3});
        storage.installCustom(custom, computer, owner);
        assertFalse(storage.inspect(owner).activePrimary().orElseThrow().equals(custom.metadata().id()));
        storage.removeCustom(custom.metadata().id(), computer, owner);
        assertEquals(2, storage.listImages(owner).size());
        FirmwareImage recovery = image("recovery-1", FirmwareImageRole.RECOVERY, new byte[]{4, 5});
        storage.installRecovery(recovery, computer, owner);
        assertTrue(storage.recoveryStatus(owner).available());
        assertFirmware("RECOVERY_PROTECTED", () -> storage.installRecovery(
                image("recovery-2", FirmwareImageRole.RECOVERY, new byte[]{6}), computer, owner));
        storage.selectPrimary(first.metadata().id(), computer, owner);
        assertArrayEquals(new byte[]{4, 5}, storage.readImage(recovery.metadata().id(), owner));
        assertFirmware("DUPLICATE_IMAGE_ID", () -> storage.installPrimary(first, computer, owner));
    }

    @Test
    void imageCodecRoundTripIntegrityAndTrailingData() {
        FirmwareImage image = image("codec-image", FirmwareImageRole.CUSTOM, new byte[]{1, 2, 3, 4});
        byte[] encoded = FirmwareImageCodec.encode(image, limits);
        FirmwareImage decoded = FirmwareImageCodec.decode(encoded, limits);
        assertEquals(image.metadata(), decoded.metadata());
        assertArrayEquals(image.content(), decoded.content());
        byte[] corrupted = encoded.clone();
        corrupted[corrupted.length - 5] ^= 1;
        assertFirmware("MALFORMED_FIRMWARE_IMAGE", () -> FirmwareImageCodec.decode(corrupted, limits));
        byte[] payload = Arrays.copyOf(encoded, encoded.length - 4);
        byte[] withTrailing = Arrays.copyOf(payload, payload.length + 1);
        withTrailing[payload.length] = 99;
        byte[] trailingRecord = FirmwareCodecIO.withFooter(withTrailing);
        assertFirmware("TRAILING_DATA", () -> FirmwareImageCodec.decode(trailingRecord, limits));
    }

    @Test
    void unknownImageAndStateVersionsAreRejected() {
        FirmwareImage image = image("versioned", FirmwareImageRole.PRIMARY, new byte[]{1});
        byte[] encoded = FirmwareImageCodec.encode(image, limits);
        int formatOffset = 12 + image.metadata().id().value().getBytes(StandardCharsets.UTF_8).length;
        byte[] unknown = withFooterAndInt(encoded, formatOffset, 2);
        assertFirmware("UNSUPPORTED_FORMAT_VERSION", () -> FirmwareImageCodec.decode(unknown, limits));
        InMemoryStorageBackend backend = new InMemoryStorageBackend(limits.storageProfile());
        FirmwareStorage storage = storage(computer, backend);
        byte[] active = backend.read(ACTIVE);
        byte[] unknownState = withFooterAndShort(active, 4, 2);
        backend.atomicReplace(ACTIVE, unknownState, backend.metadata(ACTIVE).generation());
        assertFirmware("UNSUPPORTED_STATE_VERSION", () -> storage(computer, backend));
    }

    @Test
    void defensiveCopiesAndIndependentComputerState() {
        byte[] content = new byte[]{1, 2, 3};
        FirmwareImage image = image("copy-image", FirmwareImageRole.CUSTOM, content);
        content[0] = 9;
        assertArrayEquals(new byte[]{1, 2, 3}, image.content());
        byte[] returned = image.content();
        returned[1] = 9;
        assertArrayEquals(new byte[]{1, 2, 3}, image.content());
        FirmwareStorage first = storage(computer, new InMemoryStorageBackend(limits.storageProfile()));
        DesktopComputer secondComputer = computer(UUID.nameUUIDFromBytes("computer-c".getBytes(StandardCharsets.UTF_8)),
                board(DesktopFixtureModels.MOTHERBOARD_ID, UUID.nameUUIDFromBytes("board-d".getBytes(StandardCharsets.UTF_8))));
        FirmwareStorage second = storage(secondComputer, new InMemoryStorageBackend(limits.storageProfile()));
        first.installCustom(image, computer, owner);
        assertTrue(second.listImages(owner).isEmpty());
    }

    @Test
    void compatibilityUsesActualPlatformMetadata() {
        FirmwareCompatibilityRequirements requirements = new FirmwareCompatibilityRequirements(
                Optional.of(new HardwareModelKey(DesktopFixtureModels.MOTHERBOARD_ID, 1)), Optional.of(DesktopPlatforms.ATX_KEY),
                Optional.of(PlatformFamily.DESKTOP),
                java.util.Set.of(new dev.powerup.hardware.HardwareFirmwareCapability("PLATFORM_FIRMWARE", 1)),
                java.util.OptionalInt.of(1));
        FirmwareImage compatible = image("compatible", FirmwareImageRole.PRIMARY, new byte[]{1}, requirements);
        FirmwareStorage storage = storage(computer, new InMemoryStorageBackend(limits.storageProfile()));
        assertEquals(FirmwareCompatibilityStatus.COMPATIBLE,
                storage.validateImage(compatible, computer, owner).status());
        FirmwareCompatibilityRequirements wrongBoard = new FirmwareCompatibilityRequirements(
                Optional.of(new HardwareModelKey("UNKNOWN-BOARD", 1)), Optional.empty(), Optional.empty(),
                java.util.Set.of(), java.util.OptionalInt.empty());
        FirmwareImage incompatible = image("incompatible", FirmwareImageRole.PRIMARY, new byte[]{1}, wrongBoard);
        assertEquals(FirmwareCompatibilityStatus.INCOMPATIBLE,
                storage.validateImage(incompatible, computer, owner).status());
        HardwareComponentInstance unknown = unknownBoard();
        DesktopComputer unknownComputer = computer(computer.id(), unknown);
        assertEquals(FirmwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                storage.validateImage(compatible, unknownComputer, owner).status());
        DesktopComputer unknownPlatform = computer.withPlatform(null, DesktopPlatformReferenceStatus.UNKNOWN_PLATFORM);
        assertEquals(FirmwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                storage.validateImage(compatible, unknownPlatform, owner).status());
    }

    @Test
    void capacityAndRoleLimitsAreValidatedBeforeWrites() {
        FirmwareLimits small = new FirmwareLimits(4_096, 1_024, 512, 512, 1_024, 1);
        FirmwareStorage storage = new FirmwareStorage(FirmwareMotherboards.binding(computer, owner),
                new InMemoryStorageBackend(small.storageProfile()), small, owner);
        FirmwareImage primary = image("small-primary", FirmwareImageRole.PRIMARY, new byte[1_024]);
        storage.installPrimary(primary, computer, owner);
        assertFirmware("IMAGE_TOO_LARGE", () -> storage.installCustom(
                image("too-large", FirmwareImageRole.CUSTOM, new byte[513]), computer, owner));
        assertFirmware("CUSTOM_IMAGE_LIMIT", () -> {
            storage.installCustom(image("custom-1", FirmwareImageRole.CUSTOM, new byte[1]), computer, owner);
            storage.installCustom(image("custom-2", FirmwareImageRole.CUSTOM, new byte[1]), computer, owner);
        });
    }

    @Test
    void failedFinalWritePreservesPreviousActiveImage() throws IOException {
        AtomicInteger publishes = new AtomicInteger();
        boolean[] armed = {false};
        dev.powerup.runtime.storage.FileStorageBackend backend = new dev.powerup.runtime.storage.FileStorageBackend(
                temporaryDirectory, limits.storageProfile(), identifier -> {
            if (armed[0] && identifier.equals(ACTIVE) && publishes.incrementAndGet() == 2) {
                throw new StorageException("INTERRUPTED_WRITE", "simulated final write failure", identifier);
            }
        });
        FirmwareStorage storage = storage(computer, backend);
        armed[0] = true;
        FirmwareImage primary = image("atomic-primary", FirmwareImageRole.PRIMARY, new byte[]{1, 2, 3});
        assertFirmware("UPDATE_INTERRUPTED", () -> storage.installPrimary(primary, computer, owner));
        assertTrue(storage.inspect(owner).activePrimary().isEmpty());
        assertTrue(storage.listImages(owner).isEmpty());
    }

    @Test
    void interruptedUpdateIsAbortedDeterministicallyAfterReload() {
        InMemoryStorageBackend backend = new InMemoryStorageBackend(limits.storageProfile());
        FirmwareStorage storage = storage(computer, backend);
        FirmwareImage candidate = image("interrupted", FirmwareImageRole.PRIMARY, new byte[]{8, 9});
        FirmwareImageInstallation installation = new FirmwareImageInstallation(candidate.metadata().id(),
                candidate.metadata().role(), 1, owner, Optional.empty());
        FirmwareStorageState pending = new FirmwareStorageState(FirmwareMotherboards.binding(computer, owner), List.of(),
                Optional.empty(), Optional.empty(),
                Optional.of(new FirmwarePendingUpdate(installation, true)));
        backend.atomicReplace(ACTIVE, FirmwareStorageCodec.encode(pending, limits), backend.metadata(ACTIVE).generation());
        StorageIdentifier candidatePath = StorageIdentifier.of("data", "firmware/candidates/interrupted.bin");
        backend.write(candidatePath, FirmwareImageCodec.encode(candidate, limits));
        FirmwareStorage reloaded = storage(computer, backend);
        assertTrue(reloaded.inspect(owner).activePrimary().isEmpty());
        assertTrue(reloaded.listImages(owner).isEmpty());
        assertFalse(backend.exists(candidatePath));
        assertTrue(reloaded.inspect(owner).diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().equals("INTERRUPTED_UPDATE_ABORTED")));
        reloaded.reconcile(owner);
        assertTrue(reloaded.inspect(owner).activePrimary().isEmpty());
    }

    @Test
    void saveReloadRoundTripAndCorruptRecordIsolation() {
        dev.powerup.runtime.storage.FileStorageBackend backend = new dev.powerup.runtime.storage.FileStorageBackend(
                temporaryDirectory, limits.storageProfile());
        FirmwareStorage storage = storage(computer, backend);
        FirmwareImage primary = image("reload-primary", FirmwareImageRole.PRIMARY, new byte[]{1, 2});
        FirmwareImage recovery = image("reload-recovery", FirmwareImageRole.RECOVERY, new byte[]{3, 4});
        storage.installPrimary(primary, computer, owner);
        storage.installRecovery(recovery, computer, owner);
        dev.powerup.runtime.storage.FileStorageBackend reloadedBackend = new dev.powerup.runtime.storage.FileStorageBackend(
                temporaryDirectory, limits.storageProfile());
        FirmwareStorage reloaded = storage(computer, reloadedBackend);
        assertEquals(primary.metadata().id(), reloaded.inspect(owner).activePrimary().orElseThrow());
        assertTrue(reloaded.recoveryStatus(owner).available());
        assertArrayEquals(primary.content(), reloaded.readImage(primary.metadata().id(), owner));
        InMemoryStorageBackend corruptBackend = new InMemoryStorageBackend(limits.storageProfile());
        FirmwareStorage corruptStorage = storage(computer, corruptBackend);
        FirmwareImage corrupt = image("corrupt-primary", FirmwareImageRole.PRIMARY, new byte[]{5, 6});
        corruptStorage.installPrimary(corrupt, computer, owner);
        StorageIdentifier content = StorageIdentifier.of("data", "firmware/images/corrupt-primary.bin");
        corruptBackend.atomicReplace(content, new byte[]{1, 2, 3}, corruptBackend.metadata(content).generation());
        FirmwareStorage isolated = storage(computer, corruptBackend);
        assertTrue(isolated.inspect(owner).activePrimary().isEmpty());
        assertEquals(FirmwareIntegrityStatus.CORRUPT, isolated.listImages(owner).getFirst().integrityStatus());
    }

    @Test
    void corruptActiveStateIsNotReplacedWithEmptyData() {
        InMemoryStorageBackend backend = new InMemoryStorageBackend(limits.storageProfile());
        storage(computer, backend);
        backend.atomicReplace(ACTIVE, new byte[]{1, 2, 3, 4}, backend.metadata(ACTIVE).generation());
        assertFirmware("STATE_LENGTH_INVALID", () -> storage(computer, backend));
        assertTrue(backend.exists(ACTIVE));
    }

    @Test
    void exactCapacityBoundaryAndOverflow() {
        FirmwareLimits calibration = new FirmwareLimits(1_000_000, 512, 256, 256, 512, 1);
        FirmwareImage primary = image("boundary-primary", FirmwareImageRole.PRIMARY, new byte[512]);
        FirmwareImageInstallation installation = new FirmwareImageInstallation(primary.metadata().id(),
                primary.metadata().role(), 1, owner, Optional.empty());
        FirmwareStorageState pending = new FirmwareStorageState(FirmwareMotherboards.binding(computer, owner), List.of(),
                Optional.empty(), Optional.empty(), Optional.of(new FirmwarePendingUpdate(installation, true)));
        long pendingBytes = FirmwareStorageCodec.encode(pending, calibration).length;
        long imageBytes = FirmwareImageCodec.encode(primary, calibration).length;
        long exactCapacity = pendingBytes + 2 * imageBytes + 3L * FirmwareLimits.STORAGE_RECORD_OVERHEAD;
        FirmwareLimits exactLimits = new FirmwareLimits(exactCapacity, 512, 256, 256, 512, 1);
        InMemoryStorageBackend backend = new InMemoryStorageBackend(exactLimits.storageProfile());
        FirmwareStorage storage = new FirmwareStorage(FirmwareMotherboards.binding(computer, owner), backend,
                exactLimits, owner);
        storage.installPrimary(primary, computer, owner);
        assertFirmware("CAPACITY_EXCEEDED", () -> storage.installCustom(
                image("capacity-overflow", FirmwareImageRole.CUSTOM, new byte[256]), computer, owner));
    }

    @Test
    void persistedCapacityOverflowIsRejectedOnLoad() {
        FirmwareLimits small = new FirmwareLimits(1_000, 512, 512, 512, 512, 1);
        InMemoryStorageBackend backend = new InMemoryStorageBackend(small.storageProfile());
        FirmwareStorageBinding binding = FirmwareMotherboards.binding(computer, owner);
        FirmwareStorageState empty = new FirmwareStorageState(binding, List.of(), Optional.empty(),
                Optional.empty(), Optional.empty());
        backend.write(ACTIVE, FirmwareStorageCodec.encode(empty, small));
        backend.write(StorageIdentifier.of("data", "firmware/images/orphan.bin"), new byte[900]);
        assertFirmware("CAPACITY_EXCEEDED", () -> new FirmwareStorage(binding, backend, small, owner));
    }

    @Test
    void strictUtf8MetadataIsRejected() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes);
        assertThrows(IOException.class, () -> FirmwareCodecIO.writeString(output, "\ud800", 16));
        byte[] invalid = new byte[]{0, 2, (byte) 0xC0, (byte) 0x80};
        DataInputStream input = new DataInputStream(new ByteArrayInputStream(invalid));
        assertThrows(IOException.class, () -> FirmwareCodecIO.readString(input, 16));
        FirmwareImageInstallation installation = new FirmwareImageInstallation(FirmwareImageId.of("utf8-image"),
                FirmwareImageRole.CUSTOM, 1, owner, Optional.of("\ud800"));
        FirmwareStorageState state = new FirmwareStorageState(FirmwareMotherboards.binding(computer, owner),
                List.of(installation), Optional.empty(), Optional.empty(), Optional.empty());
        assertThrows(FirmwareException.class, () -> FirmwareStorageCodec.encode(state, limits));
    }

    private FirmwareStorage storage(DesktopComputer value, dev.powerup.runtime.storage.StorageBackend backend) {
        return new FirmwareStorage(FirmwareMotherboards.binding(value, owner), backend, limits, owner);
    }

    private DesktopComputer computer(UUID id, HardwareComponentInstance motherboard) {
        return DesktopComputer.create(id, DesktopPlatforms.ATX_KEY, DesktopPlatforms.atx(), Optional.of(owner))
                .withComponents(List.of(new DesktopComponentAssignment(
                        DesktopSlotKey.singleton(DesktopSlotType.MOTHERBOARD), 0,
                        DesktopInstalledComponent.of(motherboard, HardwareComponentRole.MOTHERBOARD))));
    }

    private UUID replacedId() {
        return UUID.nameUUIDFromBytes("computer-replaced".getBytes(StandardCharsets.UTF_8));
    }

    private HardwareComponentInstance board(String modelId, UUID id) {
        HardwareModel model = registry.findLatestActive(modelId).orElseThrow();
        return HardwareComponentInstance.create(model, modelId, owner,
                new HardwareManufacturingMetadata(model.manufacturer(), "firmware-test", Optional.of(owner)));
    }

    private HardwareComponentInstance unknownBoard() {
        return new HardwareComponentInstance(UUID.nameUUIDFromBytes("unknown-board".getBytes(StandardCharsets.UTF_8)),
                new HardwareModelKey("UNKNOWN-BOARD", 1), Optional.empty(), HardwareModelReferenceStatus.UNKNOWN_MODEL,
                Optional.empty(), Optional.of(owner),
                new HardwareManufacturingMetadata("unknown", "firmware-test", Optional.of(owner)),
                new HardwareComponentInstanceState(1));
    }

    private FirmwareImage image(String id, FirmwareImageRole role, byte[] content) {
        return image(id, role, content, FirmwareCompatibilityRequirements.none());
    }

    private FirmwareImage image(String id, FirmwareImageRole role, byte[] content,
                                FirmwareCompatibilityRequirements requirements) {
        FirmwareFamily family = role == FirmwareImageRole.PRIMARY ? FirmwareFamily.PIOS
                : role == FirmwareImageRole.RECOVERY ? FirmwareFamily.RECOVERY : FirmwareFamily.CUSTOM;
        return FirmwareImage.create(FirmwareImageId.of(id), family, SemanticVersion.of(1, 0, 0), 1, role,
                requirements, content);
    }

    private static byte[] withFooterAndInt(byte[] record, int offset, int value) {
        byte[] payload = Arrays.copyOf(record, record.length - 4);
        payload[offset] = (byte) (value >>> 24);
        payload[offset + 1] = (byte) (value >>> 16);
        payload[offset + 2] = (byte) (value >>> 8);
        payload[offset + 3] = (byte) value;
        return FirmwareCodecIO.withFooter(payload);
    }

    private static byte[] withFooterAndShort(byte[] record, int offset, int value) {
        byte[] payload = Arrays.copyOf(record, record.length - 4);
        payload[offset] = (byte) (value >>> 8);
        payload[offset + 1] = (byte) value;
        return FirmwareCodecIO.withFooter(payload);
    }

    private static void assertFirmware(String code, Executable executable) {
        FirmwareException error = assertThrows(FirmwareException.class, executable);
        assertEquals(code, error.code(), error.diagnostics().toString());
    }
}
