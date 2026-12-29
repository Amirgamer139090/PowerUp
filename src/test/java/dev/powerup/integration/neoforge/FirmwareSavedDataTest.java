package dev.powerup.integration.neoforge;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.hardware.firmware.FirmwareCompatibilityRequirements;
import dev.powerup.hardware.firmware.FirmwareFamily;
import dev.powerup.hardware.firmware.FirmwareImage;
import dev.powerup.hardware.firmware.FirmwareImageCodec;
import dev.powerup.hardware.firmware.FirmwareImageId;
import dev.powerup.hardware.firmware.FirmwareImageInstallation;
import dev.powerup.hardware.firmware.FirmwareImageRole;
import dev.powerup.hardware.firmware.FirmwareLimits;
import dev.powerup.hardware.firmware.FirmwareStorageBinding;
import dev.powerup.hardware.firmware.FirmwareStorageCodec;
import dev.powerup.hardware.firmware.FirmwareStorageManager;
import dev.powerup.hardware.firmware.FirmwareStorageState;
import dev.powerup.runtime.pkg.SemanticVersion;
import dev.powerup.runtime.storage.StorageIdentifier;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FirmwareSavedDataTest {
    private static final StorageIdentifier ACTIVE = StorageIdentifier.of("data", "firmware/active.bin");
    private static final StorageIdentifier CONTENT = StorageIdentifier.of("data", "firmware/images/image-1.bin");

    @Test
    void savedDataRoundTripPreservesFirmwareBackend() {
        FirmwareLimits limits = FirmwareLimits.defaults();
        UUID owner = UUID.nameUUIDFromBytes("saved-owner".getBytes(StandardCharsets.UTF_8));
        FirmwareStorageBinding binding = new FirmwareStorageBinding(
                UUID.nameUUIDFromBytes("saved-computer".getBytes(StandardCharsets.UTF_8)),
                UUID.nameUUIDFromBytes("saved-board".getBytes(StandardCharsets.UTF_8)));
        FirmwareImage image = FirmwareImage.create(FirmwareImageId.of("image-1"), FirmwareFamily.PIOS,
                SemanticVersion.of(1, 0, 0), 1, FirmwareImageRole.PRIMARY,
                FirmwareCompatibilityRequirements.none(), new byte[]{1, 2, 3, 4});
        FirmwareImageInstallation installation = new FirmwareImageInstallation(image.metadata().id(),
                image.metadata().role(), 1, owner, Optional.empty());
        FirmwareStorageState state = new FirmwareStorageState(binding, List.of(installation),
                Optional.of(image.metadata().id()), Optional.empty(), Optional.empty());
        ComputerStorageBackend backend = new ComputerStorageBackend(limits.storageProfile());
        backend.write(ACTIVE, FirmwareStorageCodec.encode(state, limits));
        backend.write(CONTENT, FirmwareImageCodec.encode(image, limits));
        FirmwareStorageManager manager = manager(limits);
        manager.restore(binding, backend, owner);
        FirmwareSavedData savedData = FirmwareSavedData.fromEncoded(List.of());
        savedData.updateFrom(manager);
        assertTrue(savedData.isValid());
        FirmwareStorageManager restored = manager(limits);
        assertTrue(savedData.applyTo(restored, limits));
        assertEquals(1, restored.size());
        var storage = restored.find(binding.motherboardId()).orElseThrow();
        assertEquals(image.metadata().id(), storage.inspect(owner).activePrimary().orElseThrow());
        assertArrayEquals(image.content(), storage.readImage(image.metadata().id(), owner));
    }

    @Test
    void corruptSavedDataIsInvalidAndNotLoaded() {
        FirmwareLimits limits = FirmwareLimits.defaults();
        String computer = UUID.nameUUIDFromBytes("bad-computer".getBytes(StandardCharsets.UTF_8)).toString();
        String motherboard = UUID.nameUUIDFromBytes("bad-board".getBytes(StandardCharsets.UTF_8)).toString();
        String owner = UUID.nameUUIDFromBytes("bad-owner".getBytes(StandardCharsets.UTF_8)).toString();
        FirmwareSavedData savedData = FirmwareSavedData.fromEncoded(
                List.of("firmware:" + computer + ":" + motherboard + ":" + owner + ":not-base64"));
        assertFalse(savedData.applyTo(manager(limits), limits));
        assertFalse(savedData.isValid());
    }

    private static FirmwareStorageManager manager(FirmwareLimits limits) {
        return new FirmwareStorageManager(binding -> new ComputerStorageBackend(limits.storageProfile()), limits);
    }
}
