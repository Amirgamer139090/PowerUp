package dev.powerup.hardware.runtime;

import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.storage.StorageMetadata;
import dev.powerup.runtime.storage.StorageProfile;
import dev.powerup.runtime.storage.StorageQuota;
import java.util.List;
import java.util.Objects;

public final class BoundedStorageBackend implements StorageBackend {
    private static final long RECORD_OVERHEAD = 32L;
    private final StorageBackend delegate;
    private final StorageProfile profile;

    public BoundedStorageBackend(StorageBackend delegate, StorageProfile profile) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.profile = Objects.requireNonNull(profile, "profile");
    }

    @Override
    public byte[] read(StorageIdentifier id) {
        return delegate.read(id);
    }

    @Override
    public void write(StorageIdentifier id, byte[] payload) {
        Objects.requireNonNull(payload, "payload");
        checkPayload(id, payload);
        long projected = Math.addExact(delegate.quota().usedBytes(), Math.addExact(payload.length, RECORD_OVERHEAD));
        checkCapacity(id, projected, delegate.quota().recordCount() + 1);
        delegate.write(id, payload);
    }

    @Override
    public void atomicReplace(StorageIdentifier id, byte[] payload, long expectedGeneration) {
        Objects.requireNonNull(payload, "payload");
        checkPayload(id, payload);
        StorageMetadata current = delegate.metadata(id);
        if (current.generation() != expectedGeneration) {
            throw new StorageException("CONFLICT", "Storage generation does not match", id);
        }
        long projected = Math.addExact(delegate.quota().usedBytes() - current.recordSize(),
                Math.addExact(payload.length, RECORD_OVERHEAD));
        checkCapacity(id, projected, delegate.quota().recordCount());
        delegate.atomicReplace(id, payload, expectedGeneration);
    }

    @Override
    public boolean delete(StorageIdentifier id) {
        return delegate.delete(id);
    }

    @Override
    public boolean exists(StorageIdentifier id) {
        return delegate.exists(id);
    }

    @Override
    public StorageMetadata metadata(StorageIdentifier id) {
        return delegate.metadata(id);
    }

    @Override
    public StorageQuota quota() {
        StorageQuota quota = delegate.quota();
        long capacity = Math.min(quota.quotaBytes(), profile.quotaBytes());
        if (quota.usedBytes() > capacity) {
            throw new StorageException("QUOTA_EXCEEDED", "Stored data exceeds the hardware storage capacity");
        }
        return new StorageQuota(quota.usedBytes(), capacity, quota.recordCount(),
                Math.min(quota.maxRecords(), profile.maxRecords()));
    }

    @Override
    public List<StorageMetadata> list(String namespace, String prefix, StorageIdentifier after, int limit) {
        return delegate.list(namespace, prefix, after, Math.min(limit, profile.maxListRecords()));
    }

    @Override
    public void recover() {
        delegate.recover();
        quota();
    }

    private void checkPayload(StorageIdentifier id, byte[] payload) {
        if (payload.length > profile.maxRecordBytes() || payload.length > profile.maxWriteBytes()) {
            throw new StorageException("LIMIT_EXCEEDED", "Record exceeds the hardware storage limits", id);
        }
    }

    private void checkCapacity(StorageIdentifier id, long projectedBytes, int projectedRecords) {
        if (projectedBytes > profile.quotaBytes()) {
            throw new StorageException("QUOTA_EXCEEDED", "Hardware storage capacity exceeded", id);
        }
        if (projectedRecords > profile.maxRecords()) {
            throw new StorageException("LIMIT_EXCEEDED", "Hardware storage record limit exceeded", id);
        }
    }
}
