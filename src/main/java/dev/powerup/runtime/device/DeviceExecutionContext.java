package dev.powerup.runtime.device;

import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.SchedulerCycleResult;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.vm.VmCheckpointProfile;
import dev.powerup.runtime.vm.VmCheckpointResult;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class DeviceExecutionContext {
    private final Scheduler scheduler;
    private final long taskId;
    private final ProgramId programId;
    private final DeviceId deviceId;
    private final DeviceRegistry devices;
    private final DeviceBindingRegistry bindings;
    private final DeviceQuota quota;
    private final DeviceFileSession fileSession;
    private final ValueRuntime values;
    private CapabilityProfile capabilities;
    private long operationCount;
    private long work;
    private long payloadBytes;
    private long messages;
    private long storageBytes;
    private int invocationDepth;
    private boolean pendingOperation;
    private boolean waitPending;

    public DeviceExecutionContext(Scheduler scheduler, long taskId, ProgramId programId, DeviceId deviceId,
                                  CapabilityProfile capabilities, DeviceRegistry devices,
                                  DeviceBindingRegistry bindings, DeviceQuota quota) {
        this(scheduler, taskId, programId, deviceId, capabilities, devices, bindings, quota, new ValueRuntime());
    }

    public DeviceExecutionContext(Scheduler scheduler, long taskId, ProgramId programId, DeviceId deviceId,
                                  CapabilityProfile capabilities, DeviceRegistry devices,
                                  DeviceBindingRegistry bindings, DeviceQuota quota, ValueRuntime values) {
        this(scheduler, taskId, programId, deviceId, capabilities, devices, bindings, quota, values, true);
    }

    private DeviceExecutionContext(Scheduler scheduler, long taskId, ProgramId programId, DeviceId deviceId,
                                   CapabilityProfile capabilities, DeviceRegistry devices,
                                   DeviceBindingRegistry bindings, DeviceQuota quota, ValueRuntime values,
                                   boolean requireActive) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.programId = Objects.requireNonNull(programId, "programId");
        this.deviceId = Objects.requireNonNull(deviceId, "deviceId");
        this.capabilities = Objects.requireNonNull(capabilities, "capabilities");
        this.devices = Objects.requireNonNull(devices, "devices");
        this.bindings = Objects.requireNonNull(bindings, "bindings");
        this.quota = Objects.requireNonNull(quota, "quota");
        this.fileSession = new DeviceFileSession(quota);
        this.values = Objects.requireNonNull(values, "values");
        if (taskId <= 0) {
            throw new IllegalArgumentException("Scheduler task ID must be positive");
        }
        this.taskId = taskId;
        if (requireActive) {
            TaskSnapshot task = scheduler.task(taskId);
            if (isTerminal(task.status()) || task.cancellationRequested()) {
                throw new IllegalArgumentException("Device context requires an active scheduler task");
            }
        }
    }

    static DeviceExecutionContext restored(Scheduler scheduler, long taskId, ProgramId programId, DeviceId deviceId,
                                           CapabilityProfile capabilities, DeviceRegistry devices,
                                           DeviceBindingRegistry bindings, DeviceQuota quota) {
        return new DeviceExecutionContext(scheduler, taskId, programId, deviceId, capabilities, devices, bindings, quota,
                new ValueRuntime(), false);
    }

    public boolean isWaitPending() {
        return waitPending;
    }

    public void clearWaitPending() {
        waitPending = false;
    }

    public DeviceOperationResult invoke(String module, String function, List<Value> arguments) {
        return invoke(deviceId, module, function, arguments);
    }

    public DeviceOperationResult invoke(DeviceId requestedDevice, String module, String function, List<Value> arguments) {
        if (invocationDepth != 0) {
            return failure(DeviceOperationResult.Status.INTERNAL_ERROR, "DEVICE_REENTRANT_CALL",
                    "Device operations cannot be reentered", false);
        }
        if (requestedDevice == null || module == null || function == null || arguments == null) {
            return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "DEVICE_INVALID_ARGUMENT",
                    "Device operation arguments are missing", true);
        }
        if (!deviceId.equals(requestedDevice)) {
            return failure(DeviceOperationResult.Status.PERMISSION_DENIED, "DEVICE_NOT_ASSIGNED",
                    "Device is not assigned to this task", false);
        }
        final TaskSnapshot task;
        try {
            task = scheduler.task(taskId);
        } catch (IllegalArgumentException error) {
            return failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, "DEVICE_TASK_UNAVAILABLE",
                    "Scheduler task is unavailable", false);
        }
        if (isTerminal(task.status()) || task.cancellationRequested()) {
            return failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, "DEVICE_TASK_TERMINATED",
                    "Scheduler task is no longer active", false);
        }
        Optional<DeviceOperationDefinition> definition = bindings.definition(module, function);
        if (definition.isEmpty()) {
            return DeviceOperationResult.unsupported();
        }
        DeviceOperationDefinition operation = definition.orElseThrow();
        boolean targetedMachine = isTargetedMachineOperation(module, function);
        boolean targetedRobot = isTargetedRobotOperation(module, function);
        if ((targetedMachine || targetedRobot) && arguments.size() != operation.parameters().size()) {
            return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "DEVICE_ARGUMENT_COUNT",
                    "Device operation argument count is invalid", true);
        }
        DeviceId effectiveDeviceId = deviceId;
        List<Value> dispatchArguments = arguments;
        if (targetedMachine || targetedRobot) {
            if (!(arguments.get(0) instanceof dev.powerup.runtime.StringValue target)) {
                return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "DEVICE_TARGET",
                        "Target device must be a string", true);
            }
            try {
                effectiveDeviceId = DeviceId.of(target.value());
            } catch (IllegalArgumentException error) {
                return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "DEVICE_TARGET",
                        "Invalid target device", true);
            }
            dispatchArguments = arguments.subList(1, arguments.size());
        }
        Optional<DeviceMetadata> metadata = devices.metadata(effectiveDeviceId);
        if (metadata.isEmpty()) {
            return failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, "DEVICE_UNKNOWN",
                    "Device is not registered", false);
        }
        if (targetedMachine || targetedRobot) {
            Optional<DeviceMetadata> sourceMetadata = devices.metadata(deviceId);
            if (sourceMetadata.isEmpty() || sourceMetadata.orElseThrow().state() != DeviceState.AVAILABLE) {
                return failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, "DEVICE_UNAVAILABLE",
                        "Calling device is unavailable", false);
            }
            Capability required = targetedMachine ? Capability.MACHINE : Capability.ROBOT;
            if (!sourceMetadata.orElseThrow().supportedCapabilities().contains(required)
                    || !capabilities.grants(deviceId, required)) {
                return failure(DeviceOperationResult.Status.PERMISSION_DENIED, "DEVICE_PERMISSION_DENIED",
                        "Targeting capability is not granted for the calling device", false);
            }
            if (!effectiveDeviceId.equals(deviceId) && !devices.isAssigned(deviceId, effectiveDeviceId)) {
                return failure(DeviceOperationResult.Status.PERMISSION_DENIED, "DEVICE_NOT_ASSIGNED",
                        "Target device is not assigned to this device", false);
            }
        }
        if (!metadata.orElseThrow().apiVersion().matches(operation.apiVersion())
                || !bindings.moduleVersion(module).orElseThrow().matches(operation.apiVersion())) {
            return failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, "DEVICE_API_VERSION_MISMATCH",
                    "Device API version is incompatible", false);
        }
        if (!metadata.orElseThrow().supportedCapabilities().contains(operation.capability())
                || !capabilities.grants(effectiveDeviceId, operation.capability())) {
            return failure(DeviceOperationResult.Status.PERMISSION_DENIED, "DEVICE_PERMISSION_DENIED",
                    "Capability is not granted for this operation", false);
        }
        if (metadata.orElseThrow().state() != DeviceState.AVAILABLE) {
            return failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, "DEVICE_UNAVAILABLE",
                    "Device is unavailable", false);
        }
        var adapter = devices.adapter(effectiveDeviceId);
        if (adapter.isEmpty()) {
            return failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, "DEVICE_ADAPTER_MISSING",
                    "Device adapter is unavailable", false);
        }
        if (targetedMachine) {
            if (!(adapter.orElseThrow() instanceof MachineDeviceAdapter machineAdapter)) {
                return DeviceOperationResult.unsupported();
            }
            if (!machineAdapter.supportsTargetedMachineOperations()) {
                return DeviceOperationResult.unsupported();
            }
        }
        if (targetedRobot && !(adapter.orElseThrow() instanceof RobotDeviceAdapter)) {
            return DeviceOperationResult.unsupported();
        }
        if (arguments.size() != operation.parameters().size()) {
            return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "DEVICE_ARGUMENT_COUNT",
                    "Device operation argument count is invalid", true);
        }
        for (int index = 0; index < arguments.size(); index++) {
            Value argument = arguments.get(index);
            if (argument == null || !DeviceValues.matches(operation.parameters().get(index), argument)) {
                return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "DEVICE_ARGUMENT_TYPE",
                        "Device operation argument type is invalid", true);
            }
        }
        if (operation.module().equals("powerup.network") && operation.function().equals("send")
                && !(adapter.orElseThrow() instanceof NetworkDeviceAdapter networkAdapter
                && networkAdapter.networkAddressBased())
                && !(arguments.get(1) instanceof dev.powerup.runtime.StringValue)) {
            return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "DEVICE_ARGUMENT_TYPE",
                    "Legacy network payloads must be strings", true);
        }
        long operationPayload = 0;
        for (Value argument : arguments) {
            long size = DeviceValues.payloadSize(argument, quota.maxPayloadBytes());
            if (size < 0 || operationPayload > quota.maxPayloadBytes() - size) {
                return failure(DeviceOperationResult.Status.RESOURCE_EXHAUSTED, "DEVICE_PAYLOAD_LIMIT",
                        "Device operation payload exceeds its quota", false);
            }
            operationPayload += size;
        }
        if (operation.module().equals("powerup.energy") && operation.function().equals("transfer")) {
            final DeviceId target;
            try {
                target = DeviceId.of(((dev.powerup.runtime.StringValue) arguments.get(0)).value());
            } catch (IllegalArgumentException error) {
                return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "DEVICE_ENERGY_TARGET",
                        "Invalid energy destination", true);
            }
            Optional<DeviceMetadata> targetMetadata = devices.metadata(target);
            Optional<DeviceAdapter> targetAdapter = devices.adapter(target);
            if (targetMetadata.isEmpty() || targetMetadata.orElseThrow().state() != DeviceState.AVAILABLE
                    || targetAdapter.isEmpty()) {
                return failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, "DEVICE_ENERGY_DESTINATION",
                        "Energy destination is unavailable", false);
            }
            if (!targetMetadata.orElseThrow().apiVersion().matches(operation.apiVersion())) {
                return failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, "DEVICE_API_VERSION_MISMATCH",
                        "Energy destination API version is incompatible", false);
            }
            if (!targetMetadata.orElseThrow().supportedCapabilities().contains(Capability.ENERGY)
                    || !capabilities.grants(target, Capability.ENERGY)) {
                return failure(DeviceOperationResult.Status.PERMISSION_DENIED, "DEVICE_ENERGY_DESTINATION_DENIED",
                        "Energy destination permission is not granted", false);
            }
            if (!(targetAdapter.orElseThrow() instanceof EnergyDeviceAdapter)) {
                return DeviceOperationResult.unsupported();
            }
        }
        if (operation.module().equals("powerup.network") && operation.function().equals("send")
                && !(adapter.orElseThrow() instanceof NetworkDeviceAdapter networkAdapter
                && networkAdapter.networkAddressBased())) {
            final DeviceId target;
            try {
                target = DeviceId.of(((dev.powerup.runtime.StringValue) arguments.get(0)).value());
            } catch (IllegalArgumentException error) {
                return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "DEVICE_NETWORK_TARGET",
                        "Invalid network endpoint", true);
            }
            Optional<DeviceMetadata> targetMetadata = devices.metadata(target);
            Optional<DeviceAdapter> targetAdapter = devices.adapter(target);
            if (targetMetadata.isEmpty() || targetMetadata.orElseThrow().state() != DeviceState.AVAILABLE
                    || targetAdapter.isEmpty()) {
                return failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, "DEVICE_NETWORK_ENDPOINT",
                        "Network endpoint is unavailable", false);
            }
            if (!targetMetadata.orElseThrow().apiVersion().matches(operation.apiVersion())) {
                return failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, "DEVICE_API_VERSION_MISMATCH",
                        "Network endpoint API version is incompatible", false);
            }
            if (!targetMetadata.orElseThrow().supportedCapabilities().contains(Capability.NETWORK)
                    || !capabilities.grants(target, Capability.NETWORK)) {
                return failure(DeviceOperationResult.Status.PERMISSION_DENIED, "DEVICE_NETWORK_ENDPOINT_DENIED",
                        "Network endpoint permission is not granted", false);
            }
            if (!(targetAdapter.orElseThrow() instanceof NetworkDeviceAdapter)) {
                return DeviceOperationResult.unsupported();
            }
        }
        if (operation.module().equals("powerup.time") && operation.function().equals("wait")) {
            if (!(adapter.orElseThrow() instanceof TimeDeviceAdapter)) {
                return DeviceOperationResult.unsupported();
            }
            return wait(operation, arguments, operationPayload);
        }
        if (!charge(operation, operationPayload, arguments)) {
            return failure(DeviceOperationResult.Status.RESOURCE_EXHAUSTED, "DEVICE_QUOTA_EXCEEDED",
                    "Device operation quota is exhausted", false);
        }
        invocationDepth++;
        pendingOperation = true;
        try {
            DeviceCall call = new DeviceCall(effectiveDeviceId, programId, module, function, dispatchArguments,
                    scheduler.statistics().logicalTime(), values);
            DeviceOperationResult result = DeviceOperationDispatcher.dispatch(call, adapter.orElseThrow(), fileSession);
            return complete(operation, result);
        } finally {
            pendingOperation = false;
            invocationDepth--;
        }
    }

    private DeviceOperationResult wait(DeviceOperationDefinition operation, List<Value> arguments, long operationPayload) {
        long duration = ((dev.powerup.runtime.IntValue) arguments.get(0)).value();
        if (duration < 0) {
            return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "DEVICE_NEGATIVE_WAIT",
                    "Wait duration must be non-negative", true);
        }
        if (!charge(operation, operationPayload, arguments)) {
            return failure(DeviceOperationResult.Status.RESOURCE_EXHAUSTED, "DEVICE_QUOTA_EXCEEDED",
                    "Device operation quota is exhausted", false);
        }
        try {
            TaskSnapshot waiting = scheduler.waitFor(taskId, duration);
            DeviceOperationResult completed = complete(operation,
                    DeviceOperationResult.success(values.integer(waiting.deadline().orElseThrow())));
            if (completed.isSuccess()) {
                waitPending = true;
            }
            return completed;
        } catch (IllegalArgumentException error) {
            return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "DEVICE_WAIT_INVALID",
                    "Wait duration or deadline is invalid", true);
        } catch (IllegalStateException error) {
            return failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, "DEVICE_WAIT_REJECTED",
                    "Scheduler rejected the wait", false);
        }
    }

    private DeviceOperationResult complete(DeviceOperationDefinition operation, DeviceOperationResult result) {
        if (result == null) {
            return failure(DeviceOperationResult.Status.ADAPTER_FAILURE, "DEVICE_ADAPTER_FAILURE",
                    "Device adapter returned no result", false);
        }
        if (result.isSuccess()) {
            if (!DeviceValues.matches(operation.returnType(), result.valueOrThrow())) {
                return failure(DeviceOperationResult.Status.ADAPTER_FAILURE, "DEVICE_RETURN_TYPE",
                        "Device adapter returned an invalid result type", false);
            }
            long resultPayload = DeviceValues.payloadSize(result.valueOrThrow(), quota.maxPayloadBytes());
            if (resultPayload < 0) {
                return failure(DeviceOperationResult.Status.RESOURCE_EXHAUSTED, "DEVICE_RESULT_LIMIT",
                        "Device result exceeds its payload quota", false);
            }
            if (!chargeResult(operation, resultPayload)) {
                return failure(DeviceOperationResult.Status.RESOURCE_EXHAUSTED, "DEVICE_QUOTA_EXCEEDED",
                        "Device operation quota is exhausted", false);
            }
        }
        return normalizeSecurityResult(result);
    }

    private boolean chargeResult(DeviceOperationDefinition operation, long resultPayload) {
        try {
            long newPayload = Math.addExact(payloadBytes, resultPayload);
            long newStorage = Math.addExact(storageBytes, isStorageTransfer(operation) ? resultPayload : 0);
            long newWork = operation.module().equals("powerup.file") && operation.function().equals("read")
                    ? Math.addExact(work, resultPayload) : work;
            if (newPayload > quota.maxPayloadBytes() || newStorage > quota.maxStorageBytes()
                    || newWork > quota.maxWork()) {
                return false;
            }
            payloadBytes = newPayload;
            storageBytes = newStorage;
            work = newWork;
            return true;
        } catch (ArithmeticException error) {
            return false;
        }
    }

    private boolean charge(DeviceOperationDefinition operation, long operationPayload, List<Value> arguments) {
        final long newOperationCount;
        final long newWork;
        final long newPayload;
        final long newMessages;
        final long newStorage;
        try {
            newOperationCount = Math.addExact(operationCount, 1);
            newWork = Math.addExact(Math.addExact(work, operation.cost()), fileOperationWork(operation, arguments));
            newPayload = Math.addExact(payloadBytes, operationPayload);
            newMessages = Math.addExact(messages, isMessage(operation) ? 1 : 0);
            newStorage = Math.addExact(storageBytes, isStorageTransfer(operation) ? operationPayload : 0);
        } catch (ArithmeticException error) {
            return false;
        }
        if (newOperationCount > quota.maxOperations() || newWork > quota.maxWork()
                || newPayload > quota.maxPayloadBytes() || newMessages > quota.maxMessages()
                || newStorage > quota.maxStorageBytes()) {
            return false;
        }
        operationCount = newOperationCount;
        work = newWork;
        payloadBytes = newPayload;
        messages = newMessages;
        storageBytes = newStorage;
        return true;
    }

    private static boolean isMessage(DeviceOperationDefinition operation) {
        return operation.module().equals("powerup.network")
                && (operation.function().equals("send") || operation.function().equals("receive"));
    }

    private static long fileOperationWork(DeviceOperationDefinition operation, List<Value> arguments) {
        if (!operation.module().equals("powerup.file")) {
            return 0;
        }
        return switch (operation.function()) {
            case "read" -> {
                long requested = ((dev.powerup.runtime.IntValue) arguments.get(1)).value();
                yield requested < 0 ? 1 : Math.min(requested, 1_000_000);
            }
            case "write" -> ((dev.powerup.runtime.StringValue) arguments.get(1)).length();
            default -> 0;
        };
    }

    private static boolean isStorageTransfer(DeviceOperationDefinition operation) {
        return (operation.module().equals("powerup.storage") || operation.module().equals("powerup.file"))
                && (operation.function().equals("read") || operation.function().equals("write"))
                || operation.module().equals("powerup.package");
    }

    private static DeviceOperationResult normalizeSecurityResult(DeviceOperationResult result) {
        if (!result.isSuccess() && result.status() != DeviceOperationResult.Status.INVALID_ARGUMENT) {
            DeviceError error = result.error().orElseThrow();
            return DeviceOperationResult.failure(result.status(), error.code(), error.message(), false);
        }
        return result;
    }

    private static boolean isTerminal(TaskStatus status) {
        return status == TaskStatus.COMPLETED || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED;
    }

    private static boolean isTargetedMachineOperation(String module, String function) {
        if (!"powerup.machine".equals(module)) {
            return false;
        }
        return switch (function) {
            case "identity", "inputs", "outputs", "energy", "stateFor", "startFor", "stopFor", "progressFor",
                    "configureFor" -> true;
            default -> false;
        };
    }

    private static boolean isTargetedRobotOperation(String module, String function) {
        if (!"powerup.robot".equals(module)) {
            return false;
        }
        return switch (function) {
            case "statusFor", "hardwareFor", "energyFor", "orientationFor", "setOrientationFor", "turnLeftFor",
                    "turnRightFor", "moveFor", "startFor", "stopFor", "pauseFor", "resumeFor", "lastOperationFor" -> true;
            default -> false;
        };
    }

    private static DeviceOperationResult failure(DeviceOperationResult.Status status, String code, String message,
                                                  boolean catchable) {
        return DeviceOperationResult.failure(status, code, message, catchable);
    }

    public void revokeCapability(Capability capability) {
        Capability revoked = Objects.requireNonNull(capability, "capability");
        capabilities = capabilities.without(revoked);
        if (revoked == Capability.STORAGE) {
            fileSession.close();
        }
    }

    public void close() {
        fileSession.close();
    }

    public boolean isCheckpointAllowed() {
        return fileSession.isCheckpointAllowed();
    }

    public int openFileHandleCount() {
        return fileSession.handleCount();
    }

    public boolean revokeDeviceCapability(DeviceId id, Capability capability) {
        if (!deviceId.equals(id)) {
            return false;
        }
        boolean revoked = devices.revokeCapability(id, capability);
        if (revoked && capability == Capability.STORAGE) {
            fileSession.close();
        }
        return revoked;
    }

    public CapabilityProfile capabilityProfile() {
        return capabilities;
    }

    public DeviceUsage usage() {
        return new DeviceUsage(operationCount, work, payloadBytes, messages, storageBytes);
    }

    public DeviceQuota quota() {
        return quota;
    }

    public DeviceId deviceId() {
        return deviceId;
    }

    public DeviceMetadata deviceMetadata() {
        return devices.metadata(deviceId).orElseThrow();
    }

    public long logicalTime() {
        return scheduler.statistics().logicalTime();
    }

    public ProgramId programId() {
        return programId;
    }

    public long schedulerTaskId() {
        return taskId;
    }

    public TaskSnapshot task() {
        return scheduler.task(taskId);
    }

    public SchedulerCycleResult advanceCycle() {
        return scheduler.advanceCycle();
    }

    public boolean isActive() {
        TaskSnapshot task = scheduler.task(taskId);
        return !isTerminal(task.status()) && !task.cancellationRequested();
    }

    void restoreUsage(DeviceUsage usage) {
        Objects.requireNonNull(usage, "usage");
        if (usage.operationCount() > quota.maxOperations() || usage.work() > quota.maxWork()
                || usage.payloadBytes() > quota.maxPayloadBytes() || usage.messages() > quota.maxMessages()
                || usage.storageBytes() > quota.maxStorageBytes()) {
            throw new IllegalArgumentException("Checkpoint usage exceeds the device quota");
        }
        operationCount = usage.operationCount();
        work = usage.work();
        payloadBytes = usage.payloadBytes();
        messages = usage.messages();
        storageBytes = usage.storageBytes();
    }

    public VmCheckpointResult checkpoint(VmCheckpointProfile profile) {
        if (!fileSession.isCheckpointAllowed()) {
            return VmCheckpointResult.failure(List.of(new dev.powerup.runtime.vm.VmDiagnostic(
                    "CHECKPOINT_FILE_HANDLES_OPEN", "Close all guest file handles before checkpointing", -1, -1)));
        }
        if (invocationDepth != 0 || pendingOperation) {
            return VmCheckpointResult.failure(List.of(new dev.powerup.runtime.vm.VmDiagnostic(
                    "CHECKPOINT_PENDING_OPERATION", "Device operation is in progress", -1, -1)));
        }
        return scheduler.checkpoint(taskId, profile);
    }
}
