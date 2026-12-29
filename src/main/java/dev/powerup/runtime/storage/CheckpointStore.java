package dev.powerup.runtime.storage;

import dev.powerup.runtime.device.CapabilityProfile;
import dev.powerup.runtime.device.DeviceCheckpointManager;
import dev.powerup.runtime.device.DeviceQuota;
import dev.powerup.runtime.device.DeviceRestoreResult;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.SchedulerRestoreResult;
import dev.powerup.runtime.vm.VmCheckpointProfile;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.util.List;
import java.util.Objects;

/** Stores opaque checkpoint records without exposing host paths to guest code. */
public final class CheckpointStore {
    private final StorageBackend storage;
    private final StorageProfile profile;

    public CheckpointStore(StorageBackend storage, StorageProfile profile) {
        this.storage = Objects.requireNonNull(storage, "storage");
        this.profile = Objects.requireNonNull(profile, "profile");
    }

    public StorageMetadata write(StorageIdentifier id, byte[] checkpoint) {
        requireId(id);
        requireSize(checkpoint, id);
        storage.write(id, checkpoint);
        return storage.metadata(id);
    }

    public StorageMetadata replace(StorageIdentifier id, byte[] checkpoint, long expectedGeneration) {
        requireId(id);
        requireSize(checkpoint, id);
        storage.atomicReplace(id, checkpoint, expectedGeneration);
        return storage.metadata(id);
    }

    public byte[] read(StorageIdentifier id) {
        requireId(id);
        byte[] checkpoint = storage.read(id);
        requireSize(checkpoint, id);
        return checkpoint;
    }

    public boolean delete(StorageIdentifier id) {
        requireId(id);
        return storage.delete(id);
    }

    public boolean exists(StorageIdentifier id) {
        requireId(id);
        return storage.exists(id);
    }

    public StorageMetadata metadata(StorageIdentifier id) {
        requireId(id);
        return storage.metadata(id);
    }

    public List<StorageMetadata> list(String prefix, StorageIdentifier after, int limit) {
        return storage.list("checkpoint", prefix, after, limit);
    }

    public SchedulerRestoreResult restore(StorageIdentifier id, Scheduler scheduler, PbcModule module,
                                          VmExecutionProfile vmProfile, VmCheckpointProfile checkpointProfile) {
        return scheduler.restoreCheckpoint(read(id), module, vmProfile, checkpointProfile);
    }

    public DeviceRestoreResult restoreDevice(StorageIdentifier id, DeviceCheckpointManager manager, Scheduler scheduler,
                                             PbcModule module, VmExecutionProfile vmProfile,
                                             VmCheckpointProfile checkpointProfile, ProgramId expectedProgramId,
                                             CapabilityProfile currentCapabilities, DeviceQuota quota) {
        return manager.restore(read(id), scheduler, module, vmProfile, checkpointProfile, expectedProgramId,
                currentCapabilities, quota);
    }

    private void requireSize(byte[] checkpoint, StorageIdentifier id) {
        Objects.requireNonNull(checkpoint, "checkpoint");
        if (checkpoint.length > profile.maxCheckpointBytes() || checkpoint.length > profile.maxRecordBytes()
                || checkpoint.length > profile.maxWriteBytes()) {
            throw new StorageException("LIMIT_EXCEEDED", "Checkpoint exceeds the storage checkpoint budget", id);
        }
    }

    private static void requireId(StorageIdentifier id) {
        Objects.requireNonNull(id, "id");
        if (!id.isCheckpoint() || id.path().contains("/")) {
            throw new StorageException("INVALID_ID", "Checkpoint identifiers must use checkpoint/<id>", id);
        }
    }
}
