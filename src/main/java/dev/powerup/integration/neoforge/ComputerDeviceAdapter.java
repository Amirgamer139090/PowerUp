package dev.powerup.integration.neoforge;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.NoneValue;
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
import dev.powerup.runtime.device.PackageDeviceAdapter;
import dev.powerup.runtime.device.PackageDeviceSupport;
import dev.powerup.runtime.device.WirelessNetworkDeviceSupport;
import dev.powerup.runtime.device.NetworkDeviceAdapter;
import dev.powerup.runtime.device.SensorDeviceAdapter;
import dev.powerup.runtime.device.StorageDeviceAdapter;
import dev.powerup.runtime.device.StorageDeviceSupport;
import dev.powerup.runtime.device.WiredNetworkDeviceSupport;
import dev.powerup.runtime.device.SystemDeviceAdapter;
import dev.powerup.runtime.device.TimeDeviceAdapter;
import dev.powerup.runtime.machine.ProgrammableMachineDeviceAdapter;
import dev.powerup.runtime.computer.ComputerHardwareProfile;
import dev.powerup.runtime.computer.ComputerNetworkService;
import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.network.NetworkAddress;
import dev.powerup.runtime.network.Transport;
import dev.powerup.runtime.network.WirelessNetworkService;
import dev.powerup.runtime.sensor.SensorDeviceSupport;
import dev.powerup.runtime.sensor.SensorWorld;
import dev.powerup.runtime.storage.PersistentDataCodec;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.storage.StorageMetadata;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class ComputerDeviceAdapter implements SystemDeviceAdapter, TimeDeviceAdapter, EnergyDeviceAdapter,
        StorageDeviceAdapter, NetworkDeviceAdapter, MachineDeviceAdapter, SensorDeviceAdapter, PackageDeviceAdapter {
    private static final int SENSOR_TIER = 2;
    private final ComputerBlockEntity computer;
    private final DeviceMetadata metadata;
    private final SensorWorld sensorWorld;
    private final Map<Long, String> sensorScanCache = new HashMap<>();

    public ComputerDeviceAdapter(ComputerBlockEntity computer) {
        this.computer = Objects.requireNonNull(computer, "computer");
        ComputerHardwareProfile hardware = computer.hardware();
        this.metadata = new DeviceMetadata(computer.deviceId(), "powerup.computer", "Power Up! Computer",
                hardware.supportedCapabilities(), DeviceState.AVAILABLE, hardware.toDeviceResourceProfile(),
                ApiVersion.V1_0);
        this.sensorWorld = new LevelSensorWorld(computer);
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
    public DeviceOperationResult fileRead(DeviceCall call) {
        return StorageDeviceSupport.read(computer.fileSystem(), call);
    }

    @Override
    public DeviceOperationResult fileWrite(DeviceCall call) {
        return StorageDeviceSupport.write(computer.fileSystem(), call, computer.hardware().storageCapacityBytes());
    }

    @Override
    public DeviceOperationResult fileWriteRevised(DeviceCall call) {
        return StorageDeviceSupport.writeRevised(computer.fileSystem(), call,
                computer.hardware().storageCapacityBytes());
    }

    @Override
    public DeviceOperationResult fileExists(DeviceCall call) {
        return StorageDeviceSupport.exists(computer.fileSystem(), call);
    }

    @Override
    public DeviceOperationResult fileList(DeviceCall call) {
        return StorageDeviceSupport.list(computer.fileSystem(), call);
    }

    @Override
    public DeviceOperationResult fileMkdir(DeviceCall call) {
        return StorageDeviceSupport.mkdir(computer.fileSystem(), call, computer.hardware().storageCapacityBytes());
    }

    @Override
    public DeviceOperationResult fileRemove(DeviceCall call) {
        return StorageDeviceSupport.remove(computer.fileSystem(), call);
    }

    @Override
    public DeviceOperationResult fileRemoveDirectory(DeviceCall call) {
        return StorageDeviceSupport.removeDirectory(computer.fileSystem(), call);
    }

    @Override
    public DeviceOperationResult fileRename(DeviceCall call) {
        return StorageDeviceSupport.rename(computer.fileSystem(), call, computer.hardware().storageCapacityBytes());
    }

    @Override
    public DeviceOperationResult fileStat(DeviceCall call) {
        return StorageDeviceSupport.stat(computer.fileSystem(), call);
    }

    @Override
    public DeviceOperationResult packageList(DeviceCall call) {
        return PackageDeviceSupport.list(computer.packages(), call);
    }

    @Override
    public DeviceOperationResult packageInspect(DeviceCall call) {
        return PackageDeviceSupport.inspect(computer.packages(), call);
    }

    @Override
    public DeviceOperationResult packageVerify(DeviceCall call) {
        return PackageDeviceSupport.verify(computer.packages(), call);
    }

    @Override
    public boolean networkAddressBased() {
        return true;
    }

    @Override
    public DeviceOperationResult networkSend(DeviceCall call) {
        final NetworkAddress destination;
        try {
            destination = NetworkAddress.parse(stringArgument(call, 0));
        } catch (IllegalArgumentException error) {
            return DeviceOperationResult.failure(DeviceOperationResult.Status.INVALID_ARGUMENT,
                    "DEVICE_NETWORK_TARGET", "Invalid network destination", true);
        }
        if (destination.transport() == Transport.WIRELESS) {
            WirelessNetworkService wireless = computer.wirelessService();
            return wireless == null ? DeviceOperationResult.unsupported()
                    : WirelessNetworkDeviceSupport.send(call, wireless);
        }
        ComputerNetworkService service = computer.networkService();
        return service == null ? DeviceOperationResult.unsupported()
                : WiredNetworkDeviceSupport.send(call, service.manager(), service.scope());
    }

    @Override
    public DeviceOperationResult networkReceive(DeviceCall call) {
        ComputerNetworkService service = computer.networkService();
        DeviceOperationResult wired = service == null ? DeviceOperationResult.unsupported()
                : WiredNetworkDeviceSupport.receive(call, service.manager(), service.scope());
        if (wired.isSuccess() && wired.valueOrThrow() instanceof NoneValue) {
            WirelessNetworkService wireless = computer.wirelessService();
            if (wireless != null) {
                DeviceOperationResult wirelessResult = WirelessNetworkDeviceSupport.receive(call, wireless);
                if (wirelessResult.isSuccess()) {
                    return wirelessResult;
                }
            }
        }
        return wired;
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
        if (service == null) {
            return DeviceOperationResult.unsupported();
        }
        DeviceOperationResult wired = WiredNetworkDeviceSupport.pending(call, service.manager(), service.scope());
        WirelessNetworkService wireless = computer.wirelessService();
        if (!wired.isSuccess() || wireless == null) {
            return wired;
        }
        DeviceOperationResult wirelessPending = WirelessNetworkDeviceSupport.pending(call, wireless);
        if (!wirelessPending.isSuccess()) {
            return wired;
        }
        long total = ((IntValue) wired.valueOrThrow()).value() + ((IntValue) wirelessPending.valueOrThrow()).value();
        return DeviceOperationResult.success(call.values().integer(total));
    }

    @Override
    public DeviceOperationResult networkConnected(DeviceCall call) {
        ComputerNetworkService service = computer.networkService();
        return service == null ? DeviceOperationResult.unsupported()
                : WiredNetworkDeviceSupport.connected(call, service.manager(), service.scope());
    }

    @Override
    public DeviceOperationResult networkWirelessAvailable(DeviceCall call) {
        WirelessNetworkService wireless = computer.wirelessService();
        return wireless == null ? DeviceOperationResult.success(call.values().bool(false))
                : WirelessNetworkDeviceSupport.wirelessAvailable(call, wireless);
    }

    @Override
    public DeviceOperationResult networkWirelessAddress(DeviceCall call) {
        WirelessNetworkService wireless = computer.wirelessService();
        return wireless == null ? DeviceOperationResult.success(call.values().string(""))
                : WirelessNetworkDeviceSupport.wirelessAddress(call, wireless);
    }

    @Override
    public DeviceOperationResult networkWirelessScan(DeviceCall call) {
        WirelessNetworkService wireless = computer.wirelessService();
        return wireless == null ? DeviceOperationResult.success(call.values().list())
                : WirelessNetworkDeviceSupport.wirelessScan(call, wireless);
    }

    @Override
    public DeviceOperationResult networkSignal(DeviceCall call) {
        WirelessNetworkService wireless = computer.wirelessService();
        return wireless == null ? DeviceOperationResult.success(call.values().integer(0))
                : WirelessNetworkDeviceSupport.signal(call, wireless);
    }

    @Override
    public DeviceOperationResult networkChannel(DeviceCall call) {
        return DeviceOperationResult.success(call.values().string(computer.wirelessChannel()));
    }

    @Override
    public DeviceOperationResult networkSetChannel(DeviceCall call) {
        WirelessNetworkService wireless = computer.wirelessService();
        if (wireless == null) {
            return DeviceOperationResult.failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE,
                    "DEVICE_NETWORK_ENDPOINT", "No wireless transceiver is available on this computer", false);
        }
        String channel = stringArgument(call, 0);
        if (!wireless.setChannel(channel)) {
            return DeviceOperationResult.failure(DeviceOperationResult.Status.INVALID_ARGUMENT,
                    "DEVICE_NETWORK_CHANNEL", "Invalid or unavailable wireless channel", true);
        }
        computer.setWirelessChannel(channel);
        return DeviceOperationResult.success(call.values().bool(true));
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

    @Override
    public DeviceOperationResult sensorAvailable(DeviceCall call) {
        SensorContext context = sensorContext();
        return context == null ? sensorUnavailable()
                : SensorDeviceSupport.available(call, sensorWorld, context.dimension(), context.x(), context.y(),
                        context.z(), SENSOR_TIER);
    }

    @Override
    public DeviceOperationResult sensorBlock(DeviceCall call) {
        SensorContext context = sensorContext();
        return context == null ? sensorUnavailable()
                : SensorDeviceSupport.block(call, sensorWorld, context.dimension(), context.x(), context.y(),
                        context.z(), SENSOR_TIER);
    }

    @Override
    public DeviceOperationResult sensorScan(DeviceCall call) {
        SensorContext context = sensorContext();
        return context == null ? sensorUnavailable()
                : SensorDeviceSupport.scan(call, sensorWorld, context.dimension(), context.x(), context.y(),
                        context.z(), SENSOR_TIER, sensorScanCache);
    }

    @Override
    public DeviceOperationResult sensorEntities(DeviceCall call) {
        SensorContext context = sensorContext();
        return context == null ? sensorUnavailable()
                : SensorDeviceSupport.entities(call, sensorWorld, context.dimension(), context.x(), context.y(),
                        context.z(), SENSOR_TIER);
    }

    @Override
    public DeviceOperationResult sensorDistance(DeviceCall call) {
        return SensorDeviceSupport.distance(call);
    }

    @Override
    public DeviceOperationResult sensorEnergy(DeviceCall call) {
        if (!hasEnergyCapability()) {
            return sensorUnavailable();
        }
        return SensorDeviceSupport.energy(call, computer.energyStored(), computer.energyCapacity());
    }

    @Override
    public DeviceOperationResult sensorEnvironment(DeviceCall call) {
        SensorContext context = sensorContext();
        return context == null ? sensorUnavailable()
                : SensorDeviceSupport.environment(call, sensorWorld, context.dimension(), context.x(), context.y(),
                        context.z(), SENSOR_TIER);
    }

    @Override
    public DeviceOperationResult sensorRead(DeviceCall call) {
        SensorContext context = sensorContext();
        if (context == null) {
            return sensorUnavailable();
        }
        return SensorDeviceSupport.read(call, sensorWorld, context.dimension(), context.x(), context.y(),
                context.z(), SENSOR_TIER, 0, 1, 0, hasEnergyCapability() ? computer.energyStored() : null,
                hasEnergyCapability() ? computer.energyCapacity() : null);
    }

    @Override
    public DeviceOperationResult sensorBlockId(DeviceCall call) {
        SensorContext context = sensorContext();
        return context == null ? sensorUnavailable()
                : SensorDeviceSupport.blockId(call, sensorWorld, context.dimension(), context.x(), context.y(),
                        context.z(), SENSOR_TIER);
    }

    @Override
    public DeviceOperationResult sensorBlockSolid(DeviceCall call) {
        SensorContext context = sensorContext();
        return context == null ? sensorUnavailable()
                : SensorDeviceSupport.blockSolid(call, sensorWorld, context.dimension(), context.x(), context.y(),
                        context.z(), SENSOR_TIER);
    }

    @Override
    public DeviceOperationResult sensorEntityCount(DeviceCall call) {
        SensorContext context = sensorContext();
        return context == null ? sensorUnavailable()
                : SensorDeviceSupport.entityCount(call, sensorWorld, context.dimension(), context.x(), context.y(),
                        context.z(), SENSOR_TIER);
    }

    @Override
    public DeviceOperationResult sensorEnergyPercent(DeviceCall call) {
        if (!hasEnergyCapability()) {
            return sensorUnavailable();
        }
        return SensorDeviceSupport.energyPercent(call, computer.energyStored(), computer.energyCapacity());
    }

    @Override
    public DeviceOperationResult sensorEnergyLow(DeviceCall call) {
        if (!hasEnergyCapability()) {
            return sensorUnavailable();
        }
        return SensorDeviceSupport.energyLow(call, computer.energyStored(), computer.energyCapacity());
    }

    @Override
    public DeviceOperationResult sensorIsDay(DeviceCall call) {
        SensorContext context = sensorContext();
        return context == null ? sensorUnavailable()
                : SensorDeviceSupport.isDay(call, sensorWorld, context.dimension(), context.x(), context.y(),
                        context.z(), SENSOR_TIER);
    }

    @Override
    public DeviceOperationResult sensorIsRaining(DeviceCall call) {
        SensorContext context = sensorContext();
        return context == null ? sensorUnavailable()
                : SensorDeviceSupport.isRaining(call, sensorWorld, context.dimension(), context.x(), context.y(),
                        context.z(), SENSOR_TIER);
    }

    private SensorContext sensorContext() {
        if (computer.getLevel() == null) {
            return null;
        }
        var pos = computer.getBlockPos();
        return new SensorContext(RobotBlockEntity.dimensionId(computer.getLevel()), pos.getX(), pos.getY(),
                pos.getZ());
    }

    private boolean hasEnergyCapability() {
        return computer.hardware().supportedCapabilities().contains(Capability.ENERGY);
    }

    private record SensorContext(long dimension, int x, int y, int z) {
    }

    private static DeviceOperationResult sensorUnavailable() {
        return DeviceOperationResult.failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, "SENSOR_UNAVAILABLE",
                "Sensor world is unavailable on this computer", false);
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
