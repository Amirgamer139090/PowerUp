package dev.powerup.hardware.runtime;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceAdapter;
import dev.powerup.runtime.device.DeviceCall;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceMetadata;
import dev.powerup.runtime.device.DeviceOperationResult;
import dev.powerup.runtime.device.DeviceState;
import dev.powerup.runtime.device.EnergyDeviceAdapter;
import dev.powerup.runtime.device.NetworkDeviceAdapter;
import dev.powerup.runtime.device.StorageDeviceAdapter;
import dev.powerup.runtime.device.StorageDeviceSupport;
import dev.powerup.runtime.device.SystemDeviceAdapter;
import dev.powerup.runtime.device.TimeDeviceAdapter;
import dev.powerup.runtime.storage.ComputerFileSystem;
import java.util.Objects;
import java.util.Optional;

public final class HardwareDeviceAdapter implements DeviceAdapter, SystemDeviceAdapter, TimeDeviceAdapter,
        EnergyDeviceAdapter, StorageDeviceAdapter, NetworkDeviceAdapter {
    private final DeviceId id;
    private final HardwareExecutionProfile profile;
    private final ComputerFileSystem files;
    private final DeviceMetadata metadata;
    private HardwareRuntime runtime;

    public HardwareDeviceAdapter(DeviceId id, HardwareExecutionProfile profile, ComputerFileSystem files) {
        this.id = Objects.requireNonNull(id, "id");
        this.profile = Objects.requireNonNull(profile, "profile");
        this.files = Objects.requireNonNull(files, "files");
        this.metadata = new DeviceMetadata(id, "powerup.hardware_computer", "Power Up! Hardware Computer",
                profile.supportedCapabilities(), DeviceState.AVAILABLE, profile.toDeviceResourceProfile(), ApiVersion.V1_0);
    }

    public void attach(HardwareRuntime runtime) {
        this.runtime = Objects.requireNonNull(runtime, "runtime");
    }

    @Override
    public DeviceMetadata metadata() {
        return metadata;
    }

    @Override
    public DeviceOperationResult systemInfo(DeviceCall call) {
        HardwareRuntime current = requireRuntime();
        DictValue result = call.values().dictionary();
        put(call, result, "id", call.values().string(id.value()));
        put(call, result, "type", call.values().string(metadata.type()));
        put(call, result, "computerId", call.values().string(profile.computerId().toString()));
        put(call, result, "platform", call.values().string(profile.platformKey().platformId()));
        put(call, result, "family", call.values().string(profile.family().name()));
        put(call, result, "architecture", call.values().string(profile.architecture().orElse("UNKNOWN")));
        put(call, result, "profileValid", call.values().bool(profile.valid()));
        put(call, result, "profileFingerprint", call.values().string(profile.fingerprint()));
        put(call, result, "runtimeState", call.values().string(current.state().name()));
        put(call, result, "diagnostic", call.values().string(current.diagnostic()));
        put(call, result, "activeTasks", call.values().integer(current.activeTaskCount()));
        put(call, result, "cpuCores", call.values().integer(profile.cpu().cores()));
        put(call, result, "cpuThreads", call.values().integer(profile.cpu().threads()));
        put(call, result, "cpuBaseClockMegahertz", call.values().floating(profile.cpu().baseClockMegahertz()));
        put(call, result, "cpuInstructionsPerTick", call.values().integer(profile.cpu().instructionsPerTick()));
        put(call, result, "cpuInstructionBudget", call.values().integer(profile.cpu().instructionBudget()));
        put(call, result, "ramCapacityBytes", call.values().integer(profile.memory().logicalCapacityBytes()));
        put(call, result, "ramUsedBytes", call.values().integer(current.memoryUsageBytes()));
        put(call, result, "ramAvailableBytes", call.values().integer(profile.memory().availableBytes()));
        put(call, result, "storageCapacityBytes", call.values().integer(profile.logicalStorageCapacityBytes()));
        put(call, result, "storageIoNanoseconds", call.values().integer(current.storageIoNanoseconds()));
        put(call, result, "storageBackpressurePercent", call.values().integer(current.storageBackpressurePercent()));
        ListValue storage = call.values().list();
        for (HardwareExecutionProfile.StorageSnapshot device : profile.storage()) {
            DictValue item = call.values().dictionary();
            put(call, item, "id", call.values().string(device.componentId()));
            put(call, item, "model", call.values().string(device.modelId()));
            put(call, item, "capacityBytes", call.values().integer(device.logicalCapacityBytes()));
            put(call, item, "readMegabytesPerSecond", call.values().floating(device.sequentialReadMegabytesPerSecond()));
            put(call, item, "writeMegabytesPerSecond", call.values().floating(device.sequentialWriteMegabytesPerSecond()));
            put(call, item, "boot", call.values().bool(device.bootDevice()));
            storage.add(item);
        }
        put(call, result, "storageDevices", storage);
        DictValue gpu = call.values().dictionary();
        put(call, gpu, "present", call.values().bool(profile.gpu().present()));
        put(call, gpu, "metadataKnown", call.values().bool(profile.gpu().metadataKnown()));
        put(call, gpu, "vramBytes", call.values().integer(profile.gpu().vramBytes().orElse(-1)));
        ListValue gpuCapabilities = call.values().list();
        for (String capability : profile.gpu().capabilities()) {
            gpuCapabilities.add(call.values().string(capability));
        }
        put(call, gpu, "capabilities", gpuCapabilities);
        put(call, result, "gpu", gpu);
        DictValue network = call.values().dictionary();
        put(call, network, "present", call.values().bool(profile.network().present()));
        put(call, network, "metadataKnown", call.values().bool(profile.network().metadataKnown()));
        put(call, network, "bandwidthMegabitsPerSecond",
                call.values().floating(profile.network().bandwidthMegabitsPerSecond().orElse(0)));
        put(call, network, "wirelessRangeMeters", call.values().floating(profile.network().wirelessRangeMeters().orElse(0)));
        put(call, result, "network", network);
        DictValue power = call.values().dictionary();
        put(call, power, "available", call.values().bool(current.powerAvailable()));
        put(call, power, "capacityWatts", call.values().floating(profile.power().capacityWatts()));
        put(call, power, "demandWatts", call.values().floating(profile.power().demandWatts()));
        put(call, power, "batteryChargeWattHours",
                call.values().floating(current.batteryChargeWattHours().orElse(0)));
        put(call, result, "power", power);
        DictValue thermal = call.values().dictionary();
        put(call, thermal, "metadataKnown", call.values().bool(profile.thermal().metadataKnown()));
        put(call, thermal, "workloadWatts", call.values().floating(profile.thermal().workloadWatts()));
        put(call, thermal, "coolingCapacityWatts", call.values().floating(profile.thermal().coolingCapacityWatts()));
        put(call, thermal, "throttlePercent", call.values().integer(current.throttlePercent()));
        put(call, result, "thermal", thermal);
        ListValue capabilities = call.values().list();
        for (Capability capability : metadata.supportedCapabilities()) {
            capabilities.add(call.values().string(capability.id()));
        }
        put(call, result, "capabilities", capabilities);
        return DeviceOperationResult.success(result);
    }

    @Override
    public DeviceOperationResult systemCapabilities(DeviceCall call) {
        ListValue result = call.values().list();
        for (Capability capability : metadata.supportedCapabilities()) {
            result.add(call.values().string(capability.id()));
        }
        return DeviceOperationResult.success(result);
    }

    @Override
    public DeviceOperationResult systemProgram(DeviceCall call) {
        Optional<dev.powerup.runtime.computer.ComputerProgramReference> reference = requireRuntime().programReference();
        return DeviceOperationResult.success(call.values().string(reference.isPresent()
                ? reference.orElseThrow().programId().value() : ""));
    }

    @Override
    public DeviceOperationResult systemDiagnostics(DeviceCall call) {
        HardwareRuntime current = requireRuntime();
        StringBuilder text = new StringBuilder();
        text.append("computer=").append(profile.computerId()).append(",state=").append(current.state())
                .append(",diagnostic=").append(current.diagnostic()).append(",profile=").append(profile.fingerprint());
        int count = 0;
        for (HardwareProfileIssue issue : profile.issues()) {
            if (count++ == 16) {
                text.append(",issues_truncated=true");
                break;
            }
            text.append(",issue=").append(issue.code());
        }
        return DeviceOperationResult.success(call.values().string(text.toString()));
    }

    @Override
    public DeviceOperationResult logicalTime(DeviceCall call) {
        return DeviceOperationResult.success(call.values().integer(call.logicalTime()));
    }

    @Override
    public DeviceOperationResult ticksToMillis(DeviceCall call) {
        long ticks = ((dev.powerup.runtime.IntValue) call.arguments().get(0)).value();
        if (ticks < 0) {
            return DeviceOperationResult.failure(DeviceOperationResult.Status.INVALID_ARGUMENT,
                    "DEVICE_NEGATIVE_TIME", "Ticks must be non-negative", true);
        }
        try {
            return DeviceOperationResult.success(call.values().integer(Math.multiplyExact(ticks, 50)));
        } catch (ArithmeticException error) {
            return DeviceOperationResult.failure(DeviceOperationResult.Status.INVALID_ARGUMENT,
                    "DEVICE_TIME_OVERFLOW", "Tick conversion overflow", true);
        }
    }

    @Override
    public DeviceOperationResult energyState(DeviceCall call) {
        HardwareRuntime current = requireRuntime();
        ListValue result = call.values().list();
        result.add(call.values().floating(profile.power().capacityWatts()));
        result.add(call.values().floating(profile.power().demandWatts()));
        result.add(call.values().floating(current.batteryChargeWattHours().orElse(0)));
        result.add(call.values().bool(current.powerAvailable()));
        return DeviceOperationResult.success(result);
    }

    @Override
    public DeviceOperationResult energyExtract(DeviceCall call) {
        return readOnly();
    }

    @Override
    public DeviceOperationResult energyInsert(DeviceCall call) {
        return readOnly();
    }

    @Override
    public DeviceOperationResult energyTransfer(DeviceCall call) {
        return readOnly();
    }

    @Override
    public boolean networkAddressBased() {
        return false;
    }

    @Override
    public DeviceOperationResult networkConnected(DeviceCall call) {
        return DeviceOperationResult.success(call.values().bool(profile.network().present()
                && profile.network().metadataKnown() && requireRuntime().powerAvailable()));
    }

    @Override
    public DeviceOperationResult networkWirelessAvailable(DeviceCall call) {
        return DeviceOperationResult.success(call.values().bool(profile.network().present()
                && profile.network().wirelessRangeMeters().isPresent() && requireRuntime().powerAvailable()));
    }

    @Override
    public DeviceOperationResult networkSend(DeviceCall call) {
        return unsupportedNetwork();
    }

    @Override
    public DeviceOperationResult networkReceive(DeviceCall call) {
        return unsupportedNetwork();
    }

    @Override
    public DeviceOperationResult networkAddress(DeviceCall call) {
        return unsupportedNetwork();
    }

    @Override
    public DeviceOperationResult networkScan(DeviceCall call) {
        return unsupportedNetwork();
    }

    @Override
    public DeviceOperationResult networkPending(DeviceCall call) {
        return unsupportedNetwork();
    }

    @Override
    public DeviceOperationResult networkWirelessAddress(DeviceCall call) {
        return unsupportedNetwork();
    }

    @Override
    public DeviceOperationResult networkWirelessScan(DeviceCall call) {
        return unsupportedNetwork();
    }

    @Override
    public DeviceOperationResult networkSignal(DeviceCall call) {
        return unsupportedNetwork();
    }

    @Override
    public DeviceOperationResult networkChannel(DeviceCall call) {
        return unsupportedNetwork();
    }

    @Override
    public DeviceOperationResult networkSetChannel(DeviceCall call) {
        return unsupportedNetwork();
    }

    @Override
    public DeviceOperationResult storageRead(DeviceCall call) {
        return StorageDeviceSupport.read(files, call);
    }

    @Override
    public DeviceOperationResult storageWrite(DeviceCall call) {
        return StorageDeviceSupport.write(files, call, profile.logicalStorageCapacityBytes());
    }

    @Override
    public DeviceOperationResult storageDelete(DeviceCall call) {
        return StorageDeviceSupport.remove(files, call);
    }

    @Override
    public DeviceOperationResult storageList(DeviceCall call) {
        return StorageDeviceSupport.list(files, call);
    }

    @Override
    public DeviceOperationResult fileRead(DeviceCall call) {
        return StorageDeviceSupport.read(files, call);
    }

    @Override
    public DeviceOperationResult fileWrite(DeviceCall call) {
        return StorageDeviceSupport.write(files, call, profile.logicalStorageCapacityBytes());
    }

    @Override
    public DeviceOperationResult fileWriteRevised(DeviceCall call) {
        return StorageDeviceSupport.writeRevised(files, call, profile.logicalStorageCapacityBytes());
    }

    @Override
    public DeviceOperationResult fileExists(DeviceCall call) {
        return StorageDeviceSupport.exists(files, call);
    }

    @Override
    public DeviceOperationResult fileList(DeviceCall call) {
        return StorageDeviceSupport.list(files, call);
    }

    @Override
    public DeviceOperationResult fileMkdir(DeviceCall call) {
        return StorageDeviceSupport.mkdir(files, call, profile.logicalStorageCapacityBytes());
    }

    @Override
    public DeviceOperationResult fileRemove(DeviceCall call) {
        return StorageDeviceSupport.remove(files, call);
    }

    @Override
    public DeviceOperationResult fileRemoveDirectory(DeviceCall call) {
        return StorageDeviceSupport.removeDirectory(files, call);
    }

    @Override
    public DeviceOperationResult fileRename(DeviceCall call) {
        return StorageDeviceSupport.rename(files, call, profile.logicalStorageCapacityBytes());
    }

    @Override
    public DeviceOperationResult fileStat(DeviceCall call) {
        return StorageDeviceSupport.stat(files, call);
    }

    private HardwareRuntime requireRuntime() {
        if (runtime == null) {
            throw new IllegalStateException("Hardware runtime is not attached");
        }
        return runtime;
    }

    private static DeviceOperationResult readOnly() {
        return DeviceOperationResult.failure(DeviceOperationResult.Status.PERMISSION_DENIED,
                "HARDWARE_POWER_READ_ONLY", "Hardware power state is read-only to guest programs", false);
    }

    private static DeviceOperationResult unsupportedNetwork() {
        return DeviceOperationResult.failure(DeviceOperationResult.Status.UNSUPPORTED,
                "HARDWARE_NETWORK_UNSUPPORTED", "Network packet I/O is not implemented by the hardware adapter", false);
    }

    private static void put(DeviceCall call, DictValue dictionary, String key, Value value) {
        dictionary.put(call.values().string(key), value);
    }
}
