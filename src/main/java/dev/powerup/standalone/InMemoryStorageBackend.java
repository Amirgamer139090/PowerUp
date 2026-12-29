package dev.powerup.standalone;

import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.storage.StorageMetadata;
import dev.powerup.runtime.storage.StorageProfile;
import dev.powerup.runtime.storage.StorageQuota;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.zip.CRC32;

public final class InMemoryStorageBackend implements StorageBackend, AutoCloseable {
    private static final long RECORD_OVERHEAD = 32;
    private final StorageProfile profile;
    private final TreeMap<String, Entry> records = new TreeMap<>();
    private boolean closed;

    private record Entry(StorageIdentifier id, byte[] payload, long generation) {
    }

    public InMemoryStorageBackend() {
        this(StorageProfile.defaults());
    }

    public InMemoryStorageBackend(StorageProfile profile) {
        this.profile = Objects.requireNonNull(profile, "profile");
    }

    @Override
    public synchronized byte[] read(StorageIdentifier id) {
        Entry entry = require(id);
        if (entry.payload().length > profile.maxReadBytes()) {
            throw new StorageException("LIMIT_EXCEEDED", "Record exceeds the read budget", id);
        }
        return entry.payload().clone();
    }

    @Override
    public synchronized void write(StorageIdentifier id, byte[] payload) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(payload, "payload");
        ensureOpen();
        if (records.containsKey(id.value())) {
            throw new StorageException("ALREADY_EXISTS", "Storage record already exists", id);
        }
        checkPayload(id, payload);
        long projected = usedBytes() + payload.length + RECORD_OVERHEAD;
        checkCapacity(id, projected, records.size() + 1);
        records.put(id.value(), new Entry(id, payload.clone(), 1));
    }

    @Override
    public synchronized void atomicReplace(StorageIdentifier id, byte[] payload, long expectedGeneration) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(payload, "payload");
        ensureOpen();
        Entry current = require(id);
        if (expectedGeneration < 0 || current.generation() != expectedGeneration) {
            throw new StorageException("CONFLICT", "Storage generation does not match", id);
        }
        checkPayload(id, payload);
        long projected = usedBytes() - current.payload().length - RECORD_OVERHEAD
                + payload.length + RECORD_OVERHEAD;
        checkCapacity(id, projected, records.size());
        records.put(id.value(), new Entry(id, payload.clone(), current.generation() + 1));
    }

    @Override
    public synchronized boolean delete(StorageIdentifier id) {
        ensureOpen();
        return records.remove(Objects.requireNonNull(id, "id").value()) != null;
    }

    @Override
    public synchronized boolean exists(StorageIdentifier id) {
        ensureOpen();
        return records.containsKey(Objects.requireNonNull(id, "id").value());
    }

    @Override
    public synchronized StorageMetadata metadata(StorageIdentifier id) {
        Entry entry = require(id);
        CRC32 crc = new CRC32();
        crc.update(entry.payload(), 0, entry.payload().length);
        return new StorageMetadata(entry.id(), entry.payload().length,
                Math.addExact(entry.payload().length, RECORD_OVERHEAD), crc.getValue(), entry.generation());
    }

    @Override
    public synchronized StorageQuota quota() {
        ensureOpen();
        return new StorageQuota(usedBytes(), profile.quotaBytes(), records.size(), profile.maxRecords());
    }

    @Override
    public synchronized List<StorageMetadata> list(String namespace, String prefix, StorageIdentifier after, int limit) {
        ensureOpen();
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(prefix, "prefix");
        if (!namespace.equals("program") && !namespace.equals("data") && !namespace.equals("checkpoint")) {
            throw new StorageException("INVALID_ID", "Invalid storage namespace");
        }
        if (limit <= 0 || limit > profile.maxListRecords()) {
            throw new StorageException("LIMIT_EXCEEDED", "Invalid storage listing limit");
        }
        if (after != null && !after.namespace().equals(namespace)) {
            throw new StorageException("INVALID_ID", "Pagination identifier has another namespace");
        }
        List<StorageMetadata> result = new ArrayList<>();
        for (Entry entry : records.values()) {
            StorageIdentifier id = entry.id();
            if (!id.namespace().equals(namespace) || after != null && id.value().compareTo(after.value()) <= 0) {
                continue;
            }
            if (!prefix.isEmpty() && !id.path().equals(prefix) && !id.path().startsWith(prefix + "/")) {
                continue;
            }
            result.add(metadata(id));
            if (result.size() == limit) {
                break;
            }
        }
        return List.copyOf(result);
    }

    @Override
    public synchronized void recover() {
        ensureOpen();
    }

    @Override
    public synchronized void close() {
        records.clear();
        closed = true;
    }

    public synchronized boolean isClosed() {
        return closed;
    }

    private Entry require(StorageIdentifier id) {
        ensureOpen();
        Entry entry = records.get(Objects.requireNonNull(id, "id").value());
        if (entry == null) {
            throw new StorageException("NOT_FOUND", "Storage record does not exist", id);
        }
        return entry;
    }

    private void checkPayload(StorageIdentifier id, byte[] payload) {
        if (payload.length > profile.maxRecordBytes() || payload.length > profile.maxWriteBytes()) {
            throw new StorageException("LIMIT_EXCEEDED", "Record exceeds the write budget", id);
        }
    }

    private long usedBytes() {
        long used = 0;
        for (Entry entry : records.values()) {
            used = Math.addExact(used, entry.payload().length + RECORD_OVERHEAD);
        }
        return used;
    }

    private void checkCapacity(StorageIdentifier id, long projectedBytes, int projectedRecords) {
        if (projectedBytes > profile.quotaBytes()) {
            throw new StorageException("QUOTA_EXCEEDED", "Storage quota exceeded", id);
        }
        if (projectedRecords > profile.maxRecords()) {
            throw new StorageException("LIMIT_EXCEEDED", "Too many storage records", id);
        }
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("Storage backend is closed");
        }
    }
}
