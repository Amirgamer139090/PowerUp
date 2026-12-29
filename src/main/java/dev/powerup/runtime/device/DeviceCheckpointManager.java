package dev.powerup.runtime.device;

import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.SchedulerCheckpoint;
import dev.powerup.runtime.scheduler.SchedulerRestoreResult;
import dev.powerup.runtime.vm.VmCheckpointProfile;
import dev.powerup.runtime.vm.VmCheckpointResult;
import dev.powerup.runtime.vm.VmDiagnostic;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class DeviceCheckpointManager {
    private final DeviceRegistry devices;
    private final DeviceBindingRegistry bindings;

    public DeviceCheckpointManager(DeviceRegistry devices, DeviceBindingRegistry bindings) {
        this.devices = Objects.requireNonNull(devices, "devices");
        this.bindings = Objects.requireNonNull(bindings, "bindings");
    }

    public DeviceCheckpointResult checkpoint(DeviceExecutionContext context, VmCheckpointProfile profile) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(profile, "profile");
        VmCheckpointResult scheduler = context.checkpoint(profile);
        if (!scheduler.isSuccess()) {
            return DeviceCheckpointResult.failure(convert(scheduler.diagnostics()));
        }
        try {
            DeviceCheckpoint checkpoint = new DeviceCheckpoint(context.schedulerTaskId(), context.programId(),
                    context.deviceId(), context.deviceMetadata().apiVersion(),
                    context.capabilityProfile().effectiveCapabilities(context.deviceId()), context.logicalTime(),
                    context.usage(), scheduler.bytesOrThrow(), false);
            return DeviceCheckpointResult.success(DeviceCheckpointCodec.encode(checkpoint, profile.maxBytes()));
        } catch (DeviceCheckpointException error) {
            return DeviceCheckpointResult.failure(List.of(new DeviceError(error.code(), error.getMessage(), false)));
        } catch (RuntimeException error) {
            return DeviceCheckpointResult.failure(List.of(new DeviceError("CHECKPOINT_INVALID",
                    "Cannot create device checkpoint", false)));
        }
    }

    public DeviceRestoreResult restore(byte[] record, Scheduler scheduler, PbcModule module, VmExecutionProfile vmProfile,
                                       VmCheckpointProfile checkpointProfile, ProgramId expectedProgramId,
                                       CapabilityProfile currentCapabilities, DeviceQuota quota) {
        return restore(record, scheduler, module, vmProfile, checkpointProfile, expectedProgramId,
                currentCapabilities, quota, null);
    }

    public DeviceRestoreResult restore(byte[] record, Scheduler scheduler, PbcModule module, VmExecutionProfile vmProfile,
                                       VmCheckpointProfile checkpointProfile, ProgramId expectedProgramId,
                                       CapabilityProfile currentCapabilities, DeviceQuota quota,
                                       java.util.function.Function<Long, dev.powerup.runtime.vm.VmDeviceBridge> bridgeFactory) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(scheduler, "scheduler");
        Objects.requireNonNull(module, "module");
        Objects.requireNonNull(vmProfile, "vmProfile");
        Objects.requireNonNull(checkpointProfile, "checkpointProfile");
        Objects.requireNonNull(expectedProgramId, "expectedProgramId");
        Objects.requireNonNull(currentCapabilities, "currentCapabilities");
        Objects.requireNonNull(quota, "quota");
        final DeviceCheckpoint checkpoint;
        try {
            checkpoint = DeviceCheckpointCodec.decode(record, checkpointProfile.maxBytes());
        } catch (DeviceCheckpointException error) {
            return DeviceRestoreResult.failure(List.of(new DeviceError(error.code(), error.getMessage(), false)));
        }
        if (checkpoint.pendingOperation()) {
            return DeviceRestoreResult.failure(List.of(error("CHECKPOINT_PENDING_OPERATION",
                    "A pending device operation cannot be restored")));
        }
        if (!expectedProgramId.equals(checkpoint.programId())) {
            return DeviceRestoreResult.failure(List.of(error("CHECKPOINT_OWNERSHIP_MISMATCH",
                    "Checkpoint program ownership does not match")));
        }
        final SchedulerCheckpoint schedulerCheckpoint;
        try {
            long maximum = Math.addExact(checkpointProfile.maxBytes(), SchedulerCheckpoint.overhead());
            schedulerCheckpoint = SchedulerCheckpoint.fromBytes(checkpoint.schedulerCheckpoint(), maximum);
        } catch (RuntimeException error) {
            return DeviceRestoreResult.failure(List.of(error("CHECKPOINT_INVALID",
                    "Invalid nested scheduler checkpoint")));
        }
        if (schedulerCheckpoint.taskId() != checkpoint.taskId()
                || schedulerCheckpoint.schedulerTime() != checkpoint.schedulerTime()) {
            return DeviceRestoreResult.failure(List.of(error("CHECKPOINT_COMPATIBILITY",
                    "Device and scheduler checkpoint identities do not match")));
        }
        var metadata = devices.metadata(checkpoint.deviceId());
        if (metadata.isEmpty() || metadata.orElseThrow().state() != DeviceState.AVAILABLE
                || devices.adapter(checkpoint.deviceId()).isEmpty()) {
            return DeviceRestoreResult.failure(List.of(error("DEVICE_UNAVAILABLE",
                    "Checkpoint device is unavailable")));
        }
        if (!metadata.orElseThrow().apiVersion().matches(checkpoint.apiVersion())) {
            return DeviceRestoreResult.failure(List.of(error("CHECKPOINT_COMPATIBILITY",
                    "Checkpoint device API version is incompatible")));
        }
        Set<Capability> currentEffective = currentCapabilities.effectiveCapabilities(checkpoint.deviceId());
        if (!currentEffective.equals(checkpoint.capabilities())
                || !metadata.orElseThrow().supportedCapabilities().containsAll(checkpoint.capabilities())) {
            return DeviceRestoreResult.failure(List.of(error("CHECKPOINT_PERMISSION_CHANGED",
                    "Checkpoint permissions differ from current grants")));
        }
        DeviceUsage usage = checkpoint.usage();
        if (usage.operationCount() > quota.maxOperations() || usage.work() > quota.maxWork()
                || usage.payloadBytes() > quota.maxPayloadBytes() || usage.messages() > quota.maxMessages()
                || usage.storageBytes() > quota.maxStorageBytes()) {
            return DeviceRestoreResult.failure(List.of(error("DEVICE_QUOTA_EXCEEDED",
                    "Checkpoint usage exceeds the current device quota")));
        }
        final DeviceExecutionContext context;
        try {
            context = DeviceExecutionContext.restored(scheduler, checkpoint.taskId(), checkpoint.programId(),
                    checkpoint.deviceId(), currentCapabilities, devices, bindings, quota);
            context.restoreUsage(usage);
        } catch (RuntimeException error) {
            return DeviceRestoreResult.failure(List.of(error("CHECKPOINT_RESTORE_FAILED",
                    "Device execution context could not be restored")));
        }
        final DeviceVmBridge deviceBridge = new DeviceVmBridge(context);
        java.util.function.Function<Long, dev.powerup.runtime.vm.VmDeviceBridge> effectiveFactory = bridgeFactory != null
                ? bridgeFactory : taskId -> deviceBridge;
        SchedulerRestoreResult restored = scheduler.restoreCheckpoint(checkpoint.schedulerCheckpoint(), module, vmProfile,
                checkpointProfile, effectiveFactory);
        if (!restored.isSuccess()) {
            return DeviceRestoreResult.failure(convert(restored.diagnostics()));
        }
        return DeviceRestoreResult.success(context);
    }

    private static List<DeviceError> convert(List<VmDiagnostic> diagnostics) {
        List<DeviceError> result = new ArrayList<>(diagnostics.size());
        for (VmDiagnostic diagnostic : diagnostics) {
            result.add(new DeviceError(diagnostic.code(), diagnostic.message(), false));
        }
        return result;
    }

    private static DeviceError error(String code, String message) {
        return new DeviceError(code, message, false);
    }
}
