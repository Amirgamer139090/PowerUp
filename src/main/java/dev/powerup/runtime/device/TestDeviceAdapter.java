package dev.powerup.runtime.device;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.PersistentDataCodec;
import dev.powerup.runtime.storage.ProgramRepository;
import dev.powerup.runtime.storage.StorageProfile;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pkg.PackageManager;
import dev.powerup.runtime.storage.PersistentDataProfile;
import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.storage.StorageMetadata;
import dev.powerup.runtime.network.NetworkPos;
import dev.powerup.runtime.network.NetworkScope;
import dev.powerup.runtime.network.WiredNetworkManager;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

public final class TestDeviceAdapter implements SystemDeviceAdapter, TimeDeviceAdapter, EnergyDeviceAdapter,
        MachineDeviceAdapter, SensorDeviceAdapter, RobotDeviceAdapter, NetworkDeviceAdapter, StorageDeviceAdapter,
        PackageDeviceAdapter {
    private static final Set<String> ORIENTATIONS = Set.of("NORTH", "SOUTH", "EAST", "WEST", "UP", "DOWN");
    private static final Set<String> MODES = Set.of("eco", "fast", "safe");

    private final DeviceMetadata metadata;
    private final DeviceRegistry networkRegistry;
    private final NetworkBus networkBus;
    private WiredNetworkManager wiredNetwork;
    private NetworkScope wiredScope;
    private final StorageBackend storage;
    private final ComputerFileSystem fileSystem;
    private final PackageManager packages;
    private final PersistentDataProfile dataProfile;
    private long energyStored = 500;
    private long energyCapacity = 1_000;
    private long maxEnergyTransfer = 100;
    private MachineState machineState = MachineState.IDLE;
    private int machineProgress;
    private final Map<String, String> machineConfiguration = new TreeMap<>();
    private String sensorId = "sensor-1";
    private String sensorType = "temperature";
    private String sensorCategory = "temperature";
    private double sensorValue = 20;
    private boolean sensorValid = true;
    private long sensorSequence;
    private long lastSensorTime = -1;
    private long minSensorInterval;
    private long robotX;
    private long robotY;
    private long robotZ;
    private String robotOrientation = "NORTH";
    private String robotActionStatus = "idle";
    private final Map<String, Long> robotInventory = new TreeMap<>();

    public TestDeviceAdapter(DeviceId id) {
        this(defaultMetadata(id), null, null);
    }

    public TestDeviceAdapter(DeviceMetadata metadata) {
        this(metadata, null, null);
    }

    public TestDeviceAdapter(DeviceMetadata metadata, DeviceRegistry networkRegistry, StorageBackend storage) {
        this(metadata, networkRegistry, storage, PersistentDataProfile.defaults());
    }

    public TestDeviceAdapter(DeviceMetadata metadata, DeviceRegistry networkRegistry, StorageBackend storage,
                             PersistentDataProfile dataProfile) {
        this(metadata, networkRegistry, storage, new NetworkBus(), dataProfile);
    }

    public TestDeviceAdapter(DeviceMetadata metadata, DeviceRegistry networkRegistry, StorageBackend storage,
                             NetworkBus networkBus, PersistentDataProfile dataProfile) {
        this.metadata = Objects.requireNonNull(metadata, "metadata");
        this.networkRegistry = networkRegistry;
        this.networkBus = Objects.requireNonNull(networkBus, "networkBus");
        this.storage = storage;
        this.fileSystem = storage == null ? null : new ComputerFileSystem(storage, StorageProfile.defaults(),
                new ProgramRepository(storage, PbcVerificationProfile.defaults()));
        this.packages = fileSystem == null ? null : new PackageManager(fileSystem);
        this.dataProfile = Objects.requireNonNull(dataProfile, "dataProfile");
    }

    public TestDeviceAdapter(DeviceMetadata metadata, WiredNetworkManager wiredNetwork, NetworkScope wiredScope,
                             NetworkPos position) {
        this(metadata, null, null);
        this.wiredNetwork = Objects.requireNonNull(wiredNetwork, "wiredNetwork");
        this.wiredScope = Objects.requireNonNull(wiredScope, "wiredScope");
        if (metadata.supportedCapabilities().contains(Capability.NETWORK)) {
            this.wiredNetwork.registerNode(wiredScope, metadata.id(), position, metadata.resourceProfile(), true);
        }
    }

    public static DeviceMetadata defaultMetadata(DeviceId id) {
        return new DeviceMetadata(id, "test.device", "Test device", Set.of(Capability.values()), DeviceState.AVAILABLE,
                DeviceResourceProfile.defaults(), ApiVersion.V1_0);
    }

    @Override
    public DeviceMetadata metadata() {
        return metadata;
    }

    public void setEnergy(long stored, long capacity, long maximumTransfer) {
        if (stored < 0 || capacity < 0 || stored > capacity || maximumTransfer < 0) {
            throw new IllegalArgumentException("Invalid energy state");
        }
        energyStored = stored;
        energyCapacity = capacity;
        maxEnergyTransfer = maximumTransfer;
    }

    public void setMachineProgress(int progress) {
        if (progress < 0 || progress > 100) {
            throw new IllegalArgumentException("Machine progress must be between 0 and 100");
        }
        machineProgress = progress;
    }

    public void setSensorReading(String category, double value, boolean valid) {
        if (category == null || category.isBlank() || category.length() > 128 || !Double.isFinite(value)) {
            throw new IllegalArgumentException("Invalid sensor reading");
        }
        sensorCategory = category;
        sensorValue = value;
        sensorValid = valid;
    }

    public void setSensorIdentity(String id, String type) {
        if (id == null || id.isBlank() || id.length() > 128 || type == null || type.isBlank() || type.length() > 128) {
            throw new IllegalArgumentException("Invalid sensor identity");
        }
        sensorId = id;
        sensorType = type;
    }

    public void setMinSensorInterval(long ticks) {
        if (ticks < 0) {
            throw new IllegalArgumentException("Sensor interval must be non-negative");
        }
        minSensorInterval = ticks;
    }

    public void setRobotPosition(long x, long y, long z) {
        if (!validCoordinate(x) || !validCoordinate(y) || !validCoordinate(z)) {
            throw new IllegalArgumentException("Invalid robot position");
        }
        robotX = x;
        robotY = y;
        robotZ = z;
    }

    @Override
    public DeviceOperationResult systemInfo(DeviceCall call) {
        DictValue result = call.values().dictionary();
        put(call, result, "id", call.values().string(metadata.id().value()));
        put(call, result, "type", call.values().string(metadata.type()));
        put(call, result, "name", call.values().string(metadata.displayName()));
        put(call, result, "state", call.values().string(metadata.state().name()));
        put(call, result, "apiMajor", call.values().integer(metadata.apiVersion().major()));
        put(call, result, "apiMinor", call.values().integer(metadata.apiVersion().minor()));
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
        return DeviceOperationResult.success(call.values().string(call.programId().value()));
    }

    @Override
    public DeviceOperationResult systemDiagnostics(DeviceCall call) {
        return DeviceOperationResult.success(call.values().string(
                "device=" + metadata.id().value() + ",state=" + metadata.state().name()));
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
        return DeviceOperationResult.success(intList(call, energyStored, energyCapacity, maxEnergyTransfer));
    }

    @Override
    public DeviceOperationResult energyExtract(DeviceCall call) {
        long amount = intArgument(call, 0);
        if (amount < 0) {
            return invalid("DEVICE_NEGATIVE_ENERGY", "Energy amount must be non-negative");
        }
        if (amount > maxEnergyTransfer || amount > energyStored) {
            return invalid("DEVICE_ENERGY_LIMIT", "Energy extraction exceeds the available transfer limit");
        }
        energyStored -= amount;
        return DeviceOperationResult.success(call.values().integer(amount));
    }

    @Override
    public DeviceOperationResult energyInsert(DeviceCall call) {
        long amount = intArgument(call, 0);
        if (amount < 0) {
            return invalid("DEVICE_NEGATIVE_ENERGY", "Energy amount must be non-negative");
        }
        if (amount > maxEnergyTransfer || amount > energyCapacity - energyStored) {
            return invalid("DEVICE_ENERGY_LIMIT", "Energy insertion exceeds the available transfer limit");
        }
        energyStored += amount;
        return DeviceOperationResult.success(call.values().integer(amount));
    }

    @Override
    public DeviceOperationResult energyTransfer(DeviceCall call) {
        if (networkRegistry == null) {
            return DeviceOperationResult.unsupported();
        }
        final DeviceId target;
        try {
            target = DeviceId.of(stringArgument(call, 0));
        } catch (IllegalArgumentException error) {
            return invalid("DEVICE_ENERGY_TARGET", "Invalid energy destination");
        }
        if (target.equals(metadata.id())) {
            return invalid("DEVICE_ENERGY_SELF", "Energy transfer requires a different destination");
        }
        if (!(networkRegistry.adapter(target).orElse(null) instanceof TestDeviceAdapter destination)) {
            return DeviceOperationResult.unsupported();
        }
        long amount = intArgument(call, 1);
        if (amount < 0) {
            return invalid("DEVICE_NEGATIVE_ENERGY", "Energy amount must be non-negative");
        }
        if (amount > maxEnergyTransfer || amount > energyStored || amount > destination.maxEnergyTransfer
                || amount > destination.energyCapacity - destination.energyStored) {
            return invalid("DEVICE_ENERGY_LIMIT", "Energy transfer exceeds a source or destination limit");
        }
        energyStored -= amount;
        destination.energyStored += amount;
        return DeviceOperationResult.success(call.values().integer(amount));
    }

    @Override
    public DeviceOperationResult machineState(DeviceCall call) {
        return DeviceOperationResult.success(call.values().string(machineState.id()));
    }

    @Override
    public DeviceOperationResult machineStart(DeviceCall call) {
        if (machineState == MachineState.FAILED) {
            return DeviceOperationResult.failure(DeviceOperationResult.Status.ADAPTER_FAILURE,
                    "MACHINE_FAILED", "Machine is in a failed state", false);
        }
        machineState = MachineState.RUNNING;
        return DeviceOperationResult.success(call.values().string(machineState.id()));
    }

    @Override
    public DeviceOperationResult machineStop(DeviceCall call) {
        if (machineState == MachineState.FAILED) {
            return DeviceOperationResult.failure(DeviceOperationResult.Status.ADAPTER_FAILURE,
                    "MACHINE_FAILED", "Machine is in a failed state", false);
        }
        machineState = MachineState.STOPPED;
        return DeviceOperationResult.success(call.values().string(machineState.id()));
    }

    @Override
    public DeviceOperationResult machineProgress(DeviceCall call) {
        return DeviceOperationResult.success(call.values().integer(machineProgress));
    }

    @Override
    public DeviceOperationResult machineConfigure(DeviceCall call) {
        String key = stringArgument(call, 0);
        String value = stringArgument(call, 1);
        if (key.length() > 64 || value.length() > 128) {
            return invalid("DEVICE_CONFIG_LIMIT", "Machine configuration value is too large");
        }
        if (key.equals("mode")) {
            if (!MODES.contains(value)) {
                return invalid("DEVICE_CONFIG_VALUE", "Unsupported machine mode");
            }
        } else if (key.equals("speed")) {
            try {
                long speed = Long.parseLong(value);
                if (speed < 0 || speed > 1_000_000) {
                    return invalid("DEVICE_CONFIG_VALUE", "Machine speed is outside its limit");
                }
            } catch (NumberFormatException error) {
                return invalid("DEVICE_CONFIG_VALUE", "Machine speed must be an integer");
            }
        } else {
            return invalid("DEVICE_CONFIG_KEY", "Unsupported machine configuration key");
        }
        machineConfiguration.put(key, value);
        return DeviceOperationResult.success(call.values().bool(true));
    }

    @Override
    public DeviceOperationResult sensorRead(DeviceCall call) {
        if (lastSensorTime >= 0) {
            if (call.logicalTime() < lastSensorTime) {
                return invalid("DEVICE_TIME_REGRESSION", "Logical time moved backwards");
            }
            if (minSensorInterval > 0) {
                final long earliest;
                try {
                    earliest = Math.addExact(lastSensorTime, minSensorInterval);
                } catch (ArithmeticException error) {
                    return resource("SENSOR_RATE_LIMIT", "Sensor sampling limit is exhausted");
                }
                if (call.logicalTime() < earliest) {
                    return resource("SENSOR_RATE_LIMIT", "Sensor sampling limit is exhausted");
                }
            }
        }
        if (sensorSequence == Long.MAX_VALUE) {
            return resource("SENSOR_SEQUENCE_LIMIT", "Sensor sequence limit is exhausted");
        }
        lastSensorTime = call.logicalTime();
        sensorSequence++;
        DictValue result = call.values().dictionary();
        put(call, result, "sensorId", call.values().string(sensorId));
        put(call, result, "sensorType", call.values().string(sensorType));
        put(call, result, "category", call.values().string(sensorCategory));
        put(call, result, "value", call.values().floating(sensorValue));
        put(call, result, "valid", call.values().bool(sensorValid));
        put(call, result, "sequence", call.values().integer(sensorSequence));
        return DeviceOperationResult.success(result);
    }

    @Override
    public DeviceOperationResult robotMove(DeviceCall call) {
        long dx = intArgument(call, 0);
        long dy = intArgument(call, 1);
        long dz = intArgument(call, 2);
        if (Math.abs(dx) > 1_000 || Math.abs(dy) > 1_000 || Math.abs(dz) > 1_000) {
            return invalid("DEVICE_ROBOT_STEP_LIMIT", "Robot movement exceeds the operation limit");
        }
        final long x;
        final long y;
        final long z;
        try {
            x = Math.addExact(robotX, dx);
            y = Math.addExact(robotY, dy);
            z = Math.addExact(robotZ, dz);
        } catch (ArithmeticException error) {
            return invalid("DEVICE_ROBOT_OVERFLOW", "Robot position overflow");
        }
        if (!validCoordinate(x) || !validCoordinate(y) || !validCoordinate(z)) {
            return invalid("DEVICE_ROBOT_POSITION", "Robot position is outside the abstract bounds");
        }
        robotX = x;
        robotY = y;
        robotZ = z;
        robotActionStatus = "move";
        return DeviceOperationResult.success(intList(call, robotX, robotY, robotZ));
    }

    @Override
    public DeviceOperationResult robotOrientation(DeviceCall call) {
        return DeviceOperationResult.success(call.values().string(robotOrientation));
    }

    @Override
    public DeviceOperationResult robotSetOrientation(DeviceCall call) {
        String orientation = stringArgument(call, 0);
        if (!ORIENTATIONS.contains(orientation)) {
            return invalid("DEVICE_ROBOT_ORIENTATION", "Invalid robot orientation");
        }
        robotOrientation = orientation;
        robotActionStatus = "orientation";
        return DeviceOperationResult.success(call.values().string(robotOrientation));
    }

    @Override
    public DeviceOperationResult robotInventory(DeviceCall call) {
        DictValue result = call.values().dictionary();
        for (Map.Entry<String, Long> entry : robotInventory.entrySet()) {
            result.put(call.values().string(entry.getKey()), call.values().integer(entry.getValue()));
        }
        return DeviceOperationResult.success(result);
    }

    @Override
    public DeviceOperationResult robotAddItem(DeviceCall call) {
        String item = stringArgument(call, 0);
        long count = intArgument(call, 1);
        if (item.isEmpty() || item.length() > 64 || count <= 0) {
            return invalid("DEVICE_INVENTORY_ARGUMENT", "Invalid inventory item or count");
        }
        long updated = robotInventory.getOrDefault(item, 0L);
        try {
            updated = Math.addExact(updated, count);
        } catch (ArithmeticException error) {
            return invalid("DEVICE_INVENTORY_OVERFLOW", "Inventory count overflow");
        }
        if (updated > 1_000_000) {
            return invalid("DEVICE_INVENTORY_LIMIT", "Inventory count exceeds its limit");
        }
        robotInventory.put(item, updated);
        robotActionStatus = "inventory";
        return DeviceOperationResult.success(call.values().integer(updated));
    }

    @Override
    public DeviceOperationResult robotStatus(DeviceCall call) {
        DictValue result = call.values().dictionary();
        put(call, result, "id", call.values().string(metadata.id().value()));
        put(call, result, "x", call.values().integer(robotX));
        put(call, result, "y", call.values().integer(robotY));
        put(call, result, "z", call.values().integer(robotZ));
        put(call, result, "orientation", call.values().string(robotOrientation));
        put(call, result, "action", call.values().string(robotActionStatus));
        return DeviceOperationResult.success(result);
    }

    @Override
    public boolean networkAddressBased() {
        return wiredNetwork != null;
    }

    @Override
    public DeviceOperationResult networkSend(DeviceCall call) {
        if (wiredNetwork != null) {
            return WiredNetworkDeviceSupport.send(call, wiredNetwork, wiredScope);
        }
        if (networkRegistry == null) {
            return DeviceOperationResult.unsupported();
        }
        final DeviceId target;
        try {
            target = DeviceId.of(stringArgument(call, 0));
        } catch (IllegalArgumentException error) {
            return invalid("DEVICE_NETWORK_TARGET", "Invalid network endpoint");
        }
        String payload = stringArgument(call, 1);
        if (target.equals(metadata.id())) {
            return invalid("DEVICE_NETWORK_SELF", "Network messages require a different endpoint");
        }
        var targetMetadata = networkRegistry.metadata(target);
        if (targetMetadata.isEmpty() || targetMetadata.orElseThrow().state() != DeviceState.AVAILABLE
                || !targetMetadata.orElseThrow().supportedCapabilities().contains(Capability.NETWORK)) {
            return DeviceOperationResult.failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE,
                    "DEVICE_NETWORK_ENDPOINT", "Network endpoint is unavailable", false);
        }
        int payloadBytes = payload.getBytes(StandardCharsets.UTF_8).length;
        if (payloadBytes > metadata.resourceProfile().maxPayloadBytes()
                || payloadBytes > targetMetadata.orElseThrow().resourceProfile().maxPayloadBytes()) {
            return resource("DEVICE_NETWORK_PAYLOAD", "Network payload exceeds its limit");
        }
        if (networkBus.inboxSize(target) >= metadata.resourceProfile().maxMessages()
                || networkBus.inboxSize(target) >= targetMetadata.orElseThrow().resourceProfile().maxMessages()) {
            return resource("DEVICE_NETWORK_QUOTA", "Network inbox quota is exhausted");
        }
        final NetworkMessage message;
        try {
            message = networkBus.send(metadata.id(), target, payload);
        } catch (IllegalStateException error) {
            return resource("DEVICE_NETWORK_SEQUENCE", "Network sequence limit is exhausted");
        }
        return DeviceOperationResult.success(call.values().integer(message.sequence()));
    }

    @Override
    public DeviceOperationResult networkReceive(DeviceCall call) {
        if (wiredNetwork != null) {
            return WiredNetworkDeviceSupport.receive(call, wiredNetwork, wiredScope);
        }
        NetworkMessage message = networkBus.receive(metadata.id());
        if (message == null) {
            return DeviceOperationResult.success(NoneValue.INSTANCE);
        }
        DictValue result = call.values().dictionary();
        put(call, result, "source", call.values().string(message.source().value()));
        put(call, result, "payload", call.values().string(message.payload()));
        put(call, result, "sequence", call.values().integer(message.sequence()));
        return DeviceOperationResult.success(result);
    }

    @Override
    public DeviceOperationResult networkAddress(DeviceCall call) {
        return wiredNetwork == null ? DeviceOperationResult.unsupported()
                : WiredNetworkDeviceSupport.address(call, wiredNetwork, wiredScope);
    }

    @Override
    public DeviceOperationResult networkScan(DeviceCall call) {
        return wiredNetwork == null ? DeviceOperationResult.unsupported()
                : WiredNetworkDeviceSupport.scan(call, wiredNetwork, wiredScope);
    }

    @Override
    public DeviceOperationResult networkPending(DeviceCall call) {
        return wiredNetwork == null ? DeviceOperationResult.unsupported()
                : WiredNetworkDeviceSupport.pending(call, wiredNetwork, wiredScope);
    }

    @Override
    public DeviceOperationResult networkConnected(DeviceCall call) {
        return wiredNetwork == null ? DeviceOperationResult.unsupported()
                : WiredNetworkDeviceSupport.connected(call, wiredNetwork, wiredScope);
    }

    @Override
    public DeviceOperationResult storageRead(DeviceCall call) {
        if (storage == null) {
            return DeviceOperationResult.unsupported();
        }
        try {
            StorageIdentifier id = storageId(call, stringArgument(call, 0));
            byte[] bytes = storage.read(id);
            var decoded = PersistentDataCodec.decode(bytes,
                    new ValueRuntime(new ResourceAccounting(dataProfile.maxMemoryBytes(), dataProfile.maxCollectionElements())),
                    dataProfile);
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
        if (storage == null) {
            return DeviceOperationResult.unsupported();
        }
        try {
            StorageIdentifier id = storageId(call, stringArgument(call, 0));
            var encoded = PersistentDataCodec.encode(call.arguments().get(1), dataProfile);
            if (!encoded.isSuccess()) {
                return invalid("DEVICE_STORAGE_VALUE", "Value cannot be persisted");
            }
            byte[] bytes = encoded.valueOrThrow();
            if (bytes.length > metadata.resourceProfile().maxStorageBytes()) {
                return resource("DEVICE_STORAGE_LIMIT", "Persistent value exceeds its storage limit");
            }
            if (storage.exists(id)) {
                storage.atomicReplace(id, bytes, storage.metadata(id).generation());
            } else {
                storage.write(id, bytes);
            }
            return DeviceOperationResult.success(call.values().bool(true));
        } catch (StorageException error) {
            return storageFailure(error);
        } catch (IllegalArgumentException error) {
            return invalid("DEVICE_STORAGE_KEY", "Invalid storage key");
        }
    }

    @Override
    public DeviceOperationResult storageDelete(DeviceCall call) {
        if (storage == null) {
            return DeviceOperationResult.unsupported();
        }
        try {
            return DeviceOperationResult.success(call.values().bool(storage.delete(storageId(call, stringArgument(call, 0)))));
        } catch (StorageException error) {
            return storageFailure(error);
        } catch (IllegalArgumentException error) {
            return invalid("DEVICE_STORAGE_KEY", "Invalid storage key");
        }
    }

    @Override
    public DeviceOperationResult storageList(DeviceCall call) {
        if (storage == null) {
            return DeviceOperationResult.unsupported();
        }
        try {
            String prefix = stringArgument(call, 0);
            String base = call.programId().value();
            StorageIdentifier baseId = StorageIdentifier.of("data", base + (prefix.isEmpty() ? "" : "/" + prefix));
            List<StorageMetadata> records = storage.list("data", baseId.path(), null, 64);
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
        return fileSystem == null ? DeviceOperationResult.unsupported() : StorageDeviceSupport.read(fileSystem, call);
    }

    @Override
    public DeviceOperationResult fileWrite(DeviceCall call) {
        return fileSystem == null ? DeviceOperationResult.unsupported() : StorageDeviceSupport.write(fileSystem, call, metadata.resourceProfile().maxStorageBytes());
    }

    @Override
    public DeviceOperationResult fileWriteRevised(DeviceCall call) {
        return fileSystem == null ? DeviceOperationResult.unsupported()
                : StorageDeviceSupport.writeRevised(fileSystem, call, metadata.resourceProfile().maxStorageBytes());
    }

    @Override
    public DeviceOperationResult fileExists(DeviceCall call) {
        return fileSystem == null ? DeviceOperationResult.unsupported() : StorageDeviceSupport.exists(fileSystem, call);
    }

    @Override
    public DeviceOperationResult fileList(DeviceCall call) {
        return fileSystem == null ? DeviceOperationResult.unsupported() : StorageDeviceSupport.list(fileSystem, call);
    }

    @Override
    public DeviceOperationResult fileMkdir(DeviceCall call) {
        return fileSystem == null ? DeviceOperationResult.unsupported() : StorageDeviceSupport.mkdir(fileSystem, call, metadata.resourceProfile().maxStorageBytes());
    }

    @Override
    public DeviceOperationResult fileRemove(DeviceCall call) {
        return fileSystem == null ? DeviceOperationResult.unsupported() : StorageDeviceSupport.remove(fileSystem, call);
    }

    @Override
    public DeviceOperationResult fileRemoveDirectory(DeviceCall call) {
        return fileSystem == null ? DeviceOperationResult.unsupported()
                : StorageDeviceSupport.removeDirectory(fileSystem, call);
    }

    @Override
    public DeviceOperationResult fileRename(DeviceCall call) {
        return fileSystem == null ? DeviceOperationResult.unsupported() : StorageDeviceSupport.rename(fileSystem, call, metadata.resourceProfile().maxStorageBytes());
    }

    @Override
    public DeviceOperationResult fileStat(DeviceCall call) {
        return fileSystem == null ? DeviceOperationResult.unsupported() : StorageDeviceSupport.stat(fileSystem, call);
    }

    @Override
    public DeviceOperationResult packageList(DeviceCall call) {
        return packages == null ? DeviceOperationResult.unsupported() : PackageDeviceSupport.list(packages, call);
    }

    @Override
    public DeviceOperationResult packageInspect(DeviceCall call) {
        return packages == null ? DeviceOperationResult.unsupported() : PackageDeviceSupport.inspect(packages, call);
    }

    @Override
    public DeviceOperationResult packageVerify(DeviceCall call) {
        return packages == null ? DeviceOperationResult.unsupported() : PackageDeviceSupport.verify(packages, call);
    }

    public PackageManager packages() {
        return packages;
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

    private static boolean validCoordinate(long value) {
        return value >= -1_000_000 && value <= 1_000_000;
    }
}
