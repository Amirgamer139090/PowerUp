package dev.powerup.integration.neoforge;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceCall;
import dev.powerup.runtime.device.DeviceMetadata;
import dev.powerup.runtime.device.DeviceOperationResult;
import dev.powerup.runtime.device.DeviceState;
import dev.powerup.runtime.device.EnergyDeviceAdapter;
import dev.powerup.runtime.device.MachineDeviceAdapter;
import dev.powerup.runtime.device.NetworkDeviceAdapter;
import dev.powerup.runtime.device.StorageDeviceAdapter;
import dev.powerup.runtime.device.WiredNetworkDeviceSupport;
import dev.powerup.runtime.device.SystemDeviceAdapter;
import dev.powerup.runtime.device.TimeDeviceAdapter;
import dev.powerup.runtime.machine.ProgrammableMachineDeviceAdapter;
import dev.powerup.runtime.computer.ComputerHardwareProfile;
import dev.powerup.runtime.computer.ComputerNetworkService;
import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.storage.PersistentDataCodec;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.storage.StorageMetadata;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class ComputerDeviceAdapter implements SystemDeviceAdapter, TimeDeviceAdapter, EnergyDeviceAdapter,
        StorageDeviceAdapter, NetworkDeviceAdapter, MachineDeviceAdapter {
    private final ComputerBlockEntity computer;
    private final DeviceMetadata metadata;

    public ComputerDeviceAdapter(ComputerBlockEntity computer) {
        this.computer = Objects.requireNonNull(computer, "computer");
        ComputerHardwareProfile hardware = computer.hardware();
        this.metadata = new DeviceMetadata(computer.deviceId(), "powerup.computer", "Power Up! Computer",
                hardware.supportedCapabilities(), DeviceState.AVAILABLE, hardware.toDeviceResourceProfile(),
                ApiVersion.V1_0);
    }

    @Override
    public DeviceMetadata metadata() {
        return metadata;
    }

    @Override
    public boolean supportsTargetedMachineOperations() {
        return false;
    }

    @Override
    public DeviceOperationResult systemInfo(DeviceCall call) {
        DictValue result = call.values().dictionary();
        put(call, result, "id", call.values().string(metadata.id().value()));
        put(call, result, "type", call.values().string(metadata.type()));
        put(call, result, "name", call.values().string(metadata.displayName()));
        put(call, result, "state", call.values().string(computer.deviceState().name()));
        put(call, result, "runtimeState", call.values().string(computer.runtimeState().name()));
        put(call, result, "apiMajor", call.values().integer(metadata.apiVersion().major()));
        put(call, result, "apiMinor", call.values().integer(metadata.apiVersion().minor()));
        put(call, result, "energy", call.values().integer(computer.energyStored()));
        put(call, result, "energyCapacity", call.values().integer(computer.energyCapacity()));
        put(call, result, "cpuInstructionBudget", call.values().integer(computer.hardware().cpuInstructionBudget()));
        put(call, result, "ramCapacityBytes", call.values().integer(computer.hardware().ramCapacityBytes()));
        put(call, result, "storageCapacityBytes", call.values().integer(computer.hardware().storageCapacityBytes()));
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
        Optional<ComputerProgramReference> reference = computer.programReference();
        return DeviceOperationResult.success(call.values().string(reference.isPresent()
                ? reference.orElseThrow().programId().value() : ""));
    }

    @Override
    public DeviceOperationResult systemDiagnostics(DeviceCall call) {
        return DeviceOperationResult.success(call.values().string("device=" + metadata.id().value()
                + ",state=" + computer.deviceState().name() + ",runtime=" + computer.runtimeState().name()
                + ",diagnostic=" + computer.diagnostic()));
    }

    @Override
    public DeviceOperationResult logicalTime(DeviceCall call) {
        return DeviceOperationResult.success(call.values().integer(call.logicalTime()));
    }

    @Override
    public DeviceOperationResult ticksToMillis(DeviceCall call) {
        long ticks = intArgument(call, 0);
        if (ticks < 0) {
            return invalid("DEVICE_NEGATIVE_TIME", "Ticks must be non-negative");
        }
        try {
            return DeviceOperationResult.success(call.values().integer(Math.multiplyExact(ticks, 50)));
        } catch (ArithmeticException error) {
            return invalid("DEVICE_TIME_OVERFLOW", "Tick conversion overflow");
        }
    }

    @Override
    public DeviceOperationResult energyState(DeviceCall call) {
        return DeviceOperationResult.success(intList(call, computer.energyStored(), computer.energyCapacity(),
                computer.maxEnergyTransfer()));
    }

    @Override
    public DeviceOperationResult energyExtract(DeviceCall call) {
        long amount = intArgument(call, 0);
        if (!validEnergyAmount(amount)) {
            return invalid("DEVICE_ENERGY_LIMIT", "Energy amount is outside the transfer limit");
        }
        try {
            return DeviceOperationResult.success(call.values().integer(computer.extractEnergy(amount)));
        } catch (IllegalArgumentException error) {
            return invalid("DEVICE_ENERGY_LIMIT", "Energy extraction is outside the available limits");
        }
    }

    @Override
    public DeviceOperationResult energyInsert(DeviceCall call) {
        long amount = intArgument(call, 0);
        if (!validEnergyAmount(amount)) {
            return invalid("DEVICE_ENERGY_LIMIT", "Energy amount is outside the transfer limit");
        }
        try {
            return DeviceOperationResult.success(call.values().integer(computer.insertEnergy(amount)));
        } catch (IllegalArgumentException error) {
            return invalid("DEVICE_ENERGY_LIMIT", "Energy insertion is outside the available limits");
        }
    }

    @Override
    public DeviceOperationResult storageRead(DeviceCall call) {
        try {
            StorageIdentifier id = storageId(call, stringArgument(call, 0));
            byte[] bytes = computer.storageBackend().read(id);
            var decoded = PersistentDataCodec.decode(bytes,
                    new ValueRuntime(new ResourceAccounting(computer.hardware().toPersistentDataProfile().maxMemoryBytes(),
                            computer.hardware().toPersistentDataProfile().maxCollectionElements())),
                    computer.hardware().toPersistentDataProfile());
            if (!decoded.isSuccess()) {
                return invalid("DEVICE_STORAGE_CORRUPT", "Stored guest data is invalid");
            }
            return DeviceOperationResult.success(decoded.valueOrThrow());
        } catch (StorageException error) {
            return storageFailure(error);
        } catch (IllegalArgumentException error) {
            return invalid("DEVICE_STORAGE_KEY", "Invalid storage key");
        }
    }

    @Override
    public DeviceOperationResult storageWrite(DeviceCall call) {
        try {
            StorageIdentifier id = storageId(call, stringArgument(call, 0));
            var encoded = PersistentDataCodec.encode(call.arguments().get(1), computer.hardware().toPersistentDataProfile());
            if (!encoded.isSuccess()) {
                return invalid("DEVICE_STORAGE_VALUE", "Value cannot be persisted");
            }
            byte[] bytes = encoded.valueOrThrow();
            if (bytes.length > computer.hardware().storageCapacityBytes()) {
                return resource("DEVICE_STORAGE_LIMIT", "Persistent value exceeds its storage limit");
            }
            if (computer.storageBackend().exists(id)) {
                computer.storageBackend().atomicReplace(id, bytes, computer.storageBackend().metadata(id).generation());
            } else {
                computer.storageBackend().write(id, bytes);
            }
            computer.setChanged();
            return DeviceOperationResult.success(call.values().bool(true));
        } catch (StorageException error) {
            return storageFailure(error);
        } catch (IllegalArgumentException error) {
            return invalid("DEVICE_STORAGE_KEY", "Invalid storage key");
        }
    }

    @Override
    public DeviceOperationResult storageDelete(DeviceCall call) {
        try {
            boolean deleted = computer.storageBackend().delete(storageId(call, stringArgument(call, 0)));
            if (deleted) {
                computer.setChanged();
            }
            return DeviceOperationResult.success(call.values().bool(deleted));
        } catch (StorageException error) {
            return storageFailure(error);
        } catch (IllegalArgumentException error) {
            return invalid("DEVICE_STORAGE_KEY", "Invalid storage key");
        }
    }

    @Override
    public DeviceOperationResult storageList(DeviceCall call) {
        try {
            String prefix = stringArgument(call, 0);
            String base = call.programId().value();
            StorageIdentifier baseId = StorageIdentifier.of("data", base + (prefix.isEmpty() ? "" : "/" + prefix));
            List<StorageMetadata> records = computer.storageBackend().list("data", baseId.path(), null, 64);
            ListValue result = call.values().list();
            for (StorageMetadata record : records) {
                String path = record.id().path();
                if (path.startsWith(base + "/")) {
                    result.add(call.values().string(path.substring(base.length() + 1)));
                }
            }
            return DeviceOperationResult.success(result);
        } catch (StorageException error) {
            return storageFailure(error);
        } catch (IllegalArgumentException error) {
            return invalid("DEVICE_STORAGE_KEY", "Invalid storage prefix");
        }
    }

    @Override
    public boolean networkAddressBased() {
        return true;
    }

    @Override
    public DeviceOperationResult networkSend(DeviceCall call) {
        ComputerNetworkService service = computer.networkService();
        return service == null ? DeviceOperationResult.unsupported()
                : WiredNetworkDeviceSupport.send(call, service.manager(), service.scope());
    }

    @Override
    public DeviceOperationResult networkReceive(DeviceCall call) {
        ComputerNetworkService service = computer.networkService();
        return service == null ? DeviceOperationResult.unsupported()
                : WiredNetworkDeviceSupport.receive(call, service.manager(), service.scope());
    }

    @Override
    public DeviceOperationResult networkAddress(DeviceCall call) {
        ComputerNetworkService service = computer.networkService();
        return service == null ? DeviceOperationResult.unsupported()
                : WiredNetworkDeviceSupport.address(call, service.manager(), service.scope());
    }

    @Override
    public DeviceOperationResult networkScan(DeviceCall call) {
        ComputerNetworkService service = computer.networkService();
        return service == null ? DeviceOperationResult.unsupported()
                : WiredNetworkDeviceSupport.scan(call, service.manager(), service.scope());
    }

    @Override
    public DeviceOperationResult networkPending(DeviceCall call) {
        ComputerNetworkService service = computer.networkService();
        return service == null ? DeviceOperationResult.unsupported()
                : WiredNetworkDeviceSupport.pending(call, service.manager(), service.scope());
    }

    @Override
    public DeviceOperationResult networkConnected(DeviceCall call) {
        ComputerNetworkService service = computer.networkService();
        return service == null ? DeviceOperationResult.unsupported()
                : WiredNetworkDeviceSupport.connected(call, service.manager(), service.scope());
    }

    @Override
    public DeviceOperationResult machineState(DeviceCall call) {
        ProgrammableMachineDeviceAdapter machine = defaultMachine();
        return machine == null ? machineRequired() : machine.machineState(call);
    }

    @Override
    public DeviceOperationResult machineStart(DeviceCall call) {
        ProgrammableMachineDeviceAdapter machine = defaultMachine();
        return machine == null ? machineRequired() : machine.machineStart(call);
    }

    @Override
    public DeviceOperationResult machineStop(DeviceCall call) {
        ProgrammableMachineDeviceAdapter machine = defaultMachine();
        return machine == null ? machineRequired() : machine.machineStop(call);
    }

    @Override
    public DeviceOperationResult machineProgress(DeviceCall call) {
        ProgrammableMachineDeviceAdapter machine = defaultMachine();
        return machine == null ? machineRequired() : machine.machineProgress(call);
    }

    @Override
    public DeviceOperationResult machineConfigure(DeviceCall call) {
        ProgrammableMachineDeviceAdapter machine = defaultMachine();
        return machine == null ? machineRequired() : machine.machineConfigure(call);
    }

    @Override
    public DeviceOperationResult machineIdentity(DeviceCall call) {
        ProgrammableMachineDeviceAdapter machine = defaultMachine();
        return machine == null ? machineRequired() : machine.machineIdentity(call);
    }

    @Override
    public DeviceOperationResult machineInputs(DeviceCall call) {
        ProgrammableMachineDeviceAdapter machine = defaultMachine();
        return machine == null ? machineRequired() : machine.machineInputs(call);
    }

    @Override
    public DeviceOperationResult machineOutputs(DeviceCall call) {
        ProgrammableMachineDeviceAdapter machine = defaultMachine();
        return machine == null ? machineRequired() : machine.machineOutputs(call);
    }

    @Override
    public DeviceOperationResult machineEnergy(DeviceCall call) {
        ProgrammableMachineDeviceAdapter machine = defaultMachine();
        return machine == null ? machineRequired() : machine.machineEnergy(call);
    }

    private ProgrammableMachineDeviceAdapter defaultMachine() {
        ProgrammableMachineBlockEntity machine = computer.defaultMachine();
        return machine == null ? null : machine.deviceAdapter();
    }

    private static DeviceOperationResult machineRequired() {
        return DeviceOperationResult.failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, "MACHINE_NOT_ATTACHED",
                "Exactly one adjacent programmable machine is required", false);
    }

    private boolean validEnergyAmount(long amount) {
        return amount >= 0 && amount <= Integer.MAX_VALUE && amount <= computer.maxEnergyTransfer();
    }

    private StorageIdentifier storageId(DeviceCall call, String key) {
        if (key.isEmpty() || key.startsWith("/") || key.endsWith("/") || key.contains("//")) {
            throw new IllegalArgumentException("Invalid storage key");
        }
        return StorageIdentifier.of("data", call.programId().value() + "/" + key);
    }

    private DeviceOperationResult storageFailure(StorageException error) {
        if (error.code().equals("QUOTA_EXCEEDED") || error.code().equals("LIMIT_EXCEEDED")) {
            return resource("DEVICE_STORAGE_QUOTA", "Storage quota is exhausted");
        }
        if (error.code().equals("CORRUPT_RECORD")) {
            return invalid("DEVICE_STORAGE_CORRUPT", "Stored guest data is corrupt");
        }
        return DeviceOperationResult.failure(DeviceOperationResult.Status.ADAPTER_FAILURE,
                "DEVICE_STORAGE_FAILURE", "Storage operation failed", false);
    }

    private static DeviceOperationResult invalid(String code, String message) {
        return DeviceOperationResult.failure(DeviceOperationResult.Status.INVALID_ARGUMENT, code, message, true);
    }

    private static DeviceOperationResult resource(String code, String message) {
        return DeviceOperationResult.failure(DeviceOperationResult.Status.RESOURCE_EXHAUSTED, code, message, false);
    }

    private static long intArgument(DeviceCall call, int index) {
        return ((IntValue) call.arguments().get(index)).value();
    }

    private static String stringArgument(DeviceCall call, int index) {
        return ((dev.powerup.runtime.StringValue) call.arguments().get(index)).value();
    }

    private static ListValue intList(DeviceCall call, long... values) {
        ListValue result = call.values().list();
        for (long value : values) {
            result.add(call.values().integer(value));
        }
        return result;
    }

    private static void put(DeviceCall call, DictValue dictionary, String key, Value value) {
        dictionary.put(call.values().string(key), value);
    }
}
