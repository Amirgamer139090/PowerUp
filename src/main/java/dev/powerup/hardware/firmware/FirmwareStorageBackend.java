package dev.powerup.hardware.firmware;

import dev.powerup.runtime.storage.StorageBackend;

public interface FirmwareStorageBackend extends StorageBackend {
    byte[] serialize();
}
