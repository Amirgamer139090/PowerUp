package dev.powerup.runtime.storage;

import java.util.List;

public interface StorageBackend {
    byte[] read(StorageIdentifier id);

    void write(StorageIdentifier id, byte[] payload);

    void atomicReplace(StorageIdentifier id, byte[] payload, long expectedGeneration);

    boolean delete(StorageIdentifier id);

    boolean exists(StorageIdentifier id);

    StorageMetadata metadata(StorageIdentifier id);

    StorageQuota quota();

    List<StorageMetadata> list(String namespace, String prefix, StorageIdentifier after, int limit);

    void recover();
}
