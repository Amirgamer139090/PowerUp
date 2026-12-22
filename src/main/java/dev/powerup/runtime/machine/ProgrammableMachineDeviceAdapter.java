package dev.powerup.runtime.machine;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceCall;
import dev.powerup.runtime.device.DeviceMetadata;
import dev.powerup.runtime.device.DeviceOperationResult;
import dev.powerup.runtime.device.DeviceResourceProfile;
import dev.powerup.runtime.device.DeviceState;
import dev.powerup.runtime.device.EnergyDeviceAdapter;
import dev.powerup.runtime.device.MachineDeviceAdapter;
import dev.powerup.runtime.device.SensorDeviceAdapter;
import dev.powerup.runtime.sensor.SensorDeviceSupport;
import dev.powerup.runtime.sensor.SensorWorld;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ProgrammableMachineDeviceAdapter implements MachineDeviceAdapter, EnergyDeviceAdapter,
        SensorDeviceAdapter {
    private static final int SENSOR_TIER = 2;
    private final ProgrammableMachine machine;
    private final DeviceMetadata metadata;
    private final Runnable changeListener;
    private final Map<Long, String> sensorScanCache = new HashMap<>();
    private SensorWorld sensorWorld;
    private long sensorDimension;
    private int sensorX;
    private int sensorY;
    private int sensorZ;

    public ProgrammableMachineDeviceAdapter(ProgrammableMachine machine) {
        this(machine, () -> {
        });
    }

    public ProgrammableMachineDeviceAdapter(ProgrammableMachine machine, Runnable changeListener) {
        this.machine = Objects.requireNonNull(machine, "machine");
        this.changeListener = Objects.requireNonNull(changeListener, "changeListener");
        this.metadata = new DeviceMetadata(machine.id(), "powerup.machine." + machine.kind().id(), displayName(machine),
                Set.of(Capability.MACHINE, Capability.ENERGY, Capability.SENSOR), DeviceState.AVAILABLE,
                DeviceResourceProfile.defaults(), ApiVersion.V1_0);
    }

    public ProgrammableMachine machine() {
        return machine;
    }

    @Override
    public DeviceMetadata metadata() {
        return metadata;
    }

    @Override
    public DeviceOperationResult machineState(DeviceCall call) {
        return DeviceOperationResult.success(call.values().string(machine.state().id()));
    }

    @Override
    public DeviceOperationResult machineStart(DeviceCall call) {
        MachineResult result = machine.start();
        changeListener.run();
        return operationResult(result, call.values().string(machine.state().id()));
    }

    @Override
    public DeviceOperationResult machineStop(DeviceCall call) {
        MachineResult result = machine.stop();
        changeListener.run();
        return operationResult(result, call.values().string(machine.state().id()));
    }

    @Override
    public DeviceOperationResult machineProgress(DeviceCall call) {
        return DeviceOperationResult.success(call.values().integer(machine.progressPercent()));
    }

    @Override
    public DeviceOperationResult machineConfigure(DeviceCall call) {
        MachineResult result = machine.configure(stringArgument(call, 0), stringArgument(call, 1));
        changeListener.run();
        return operationResult(result, call.values().bool(true));
    }

    @Override
    public DeviceOperationResult machineIdentity(DeviceCall call) {
        DictValue result = call.values().dictionary();
        put(call, result, "id", call.values().string(machine.id().value()));
        put(call, result, "type", call.values().string(metadata.type()));
        put(call, result, "name", call.values().string(metadata.displayName()));
        put(call, result, "state", call.values().string(machine.state().id()));
        put(call, result, "diagnostic", call.values().string(machine.diagnostic()));
        put(call, result, "progress", call.values().integer(machine.progressPercent()));
        put(call, result, "selectedRecipe", call.values().string(machine.selectedRecipe()));
        put(call, result, "speed", call.values().integer(machine.speed()));
        put(call, result, "energy", call.values().integer(machine.energy().stored()));
        put(call, result, "energyCapacity", call.values().integer(machine.energy().capacity()));
        return DeviceOperationResult.success(result);
    }

    @Override
    public DeviceOperationResult machineInputs(DeviceCall call) {
        return DeviceOperationResult.success(itemDictionary(call, machine.input().contents()));
    }

    @Override
    public DeviceOperationResult machineOutputs(DeviceCall call) {
        if (machine.kind() != MachineKind.SORTER) {
            return DeviceOperationResult.success(itemDictionary(call, machine.output().contents()));
        }
        DictValue result = call.values().dictionary();
        for (int index = 0; index < machine.destinations().size(); index++) {
            put(call, result, "output-" + index,
                    itemDictionary(call, machine.destinations().get(index).contents()));
        }
        return DeviceOperationResult.success(result);
    }

    @Override
    public DeviceOperationResult machineEnergy(DeviceCall call) {
        return DeviceOperationResult.success(energyList(call));
    }

    @Override
    public DeviceOperationResult energyState(DeviceCall call) {
        return DeviceOperationResult.success(energyList(call));
    }

    @Override
    public DeviceOperationResult energyExtract(DeviceCall call) {
        long amount = intArgument(call, 0);
        if (amount < 0 || amount > Integer.MAX_VALUE || amount > machine.energy().maxOutput()) {
            return invalid("DEVICE_ENERGY_LIMIT", "Energy amount is outside the transfer limit");
        }
        long extracted = machine.energy().extract(amount);
        changeListener.run();
        return DeviceOperationResult.success(call.values().integer(extracted));
    }

    @Override
    public DeviceOperationResult energyInsert(DeviceCall call) {
        long amount = intArgument(call, 0);
        if (amount < 0 || amount > Integer.MAX_VALUE || amount > machine.energy().maxInput()) {
            return invalid("DEVICE_ENERGY_LIMIT", "Energy amount is outside the transfer limit");
        }
        long inserted = machine.energy().insert(amount);
        changeListener.run();
        return DeviceOperationResult.success(call.values().integer(inserted));
    }

    private ListValue energyList(DeviceCall call) {
        ListValue result = call.values().list();
        result.add(call.values().integer(machine.energy().stored()));
        result.add(call.values().integer(machine.energy().capacity()));
        result.add(call.values().integer(machine.energy().maxOutput()));
        return result;
    }

    private static DictValue itemDictionary(DeviceCall call, Map<String, Long> contents) {
        DictValue result = call.values().dictionary();
        for (Map.Entry<String, Long> entry : contents.entrySet()) {
            put(call, result, entry.getKey(), call.values().integer(entry.getValue()));
        }
        return result;
    }

    private static DeviceOperationResult operationResult(MachineResult result, Value successValue) {
        if (result.success()) {
            return DeviceOperationResult.success(successValue);
        }
        DeviceOperationResult.Status status = switch (result.code()) {
            case "INSUFFICIENT_ENERGY", "OUTPUT_FULL", "ENERGY_LIMIT", "ROUTING_FAILED" ->
                    DeviceOperationResult.Status.RESOURCE_EXHAUSTED;
            case "MACHINE_UNAVAILABLE", "MACHINE_FAILED", "RECOVERY_REQUIRED" ->
                    DeviceOperationResult.Status.DEVICE_UNAVAILABLE;
            default -> DeviceOperationResult.Status.INVALID_ARGUMENT;
        };
        return DeviceOperationResult.failure(status, result.code(), result.message(), status == DeviceOperationResult.Status.INVALID_ARGUMENT);
    }

    public void setSensorContext(SensorWorld world, long dimension, int x, int y, int z) {
        this.sensorWorld = world;
        this.sensorDimension = dimension;
        this.sensorX = x;
        this.sensorY = y;
        this.sensorZ = z;
        clearSensorCache();
    }

    public void clearSensorCache() {
        sensorScanCache.clear();
    }

    private boolean sensorReady() {
        return sensorWorld != null;
    }

    @Override
    public DeviceOperationResult sensorAvailable(DeviceCall call) {
        if (!sensorReady()) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this machine");
        }
        return SensorDeviceSupport.available(call, sensorWorld, sensorDimension, sensorX, sensorY, sensorZ,
                SENSOR_TIER);
    }

    @Override
    public DeviceOperationResult sensorBlock(DeviceCall call) {
        if (!sensorReady()) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this machine");
        }
        return SensorDeviceSupport.block(call, sensorWorld, sensorDimension, sensorX, sensorY, sensorZ, SENSOR_TIER);
    }

    @Override
    public DeviceOperationResult sensorScan(DeviceCall call) {
        if (!sensorReady()) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this machine");
        }
        return SensorDeviceSupport.scan(call, sensorWorld, sensorDimension, sensorX, sensorY, sensorZ, SENSOR_TIER,
                sensorScanCache);
    }

    @Override
    public DeviceOperationResult sensorEntities(DeviceCall call) {
        if (!sensorReady()) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this machine");
        }
        return SensorDeviceSupport.entities(call, sensorWorld, sensorDimension, sensorX, sensorY, sensorZ,
                SENSOR_TIER);
    }

    @Override
    public DeviceOperationResult sensorDistance(DeviceCall call) {
        return SensorDeviceSupport.distance(call);
    }

    @Override
    public DeviceOperationResult sensorEnergy(DeviceCall call) {
        return SensorDeviceSupport.energy(call, machine.energy().stored(), machine.energy().capacity());
    }

    @Override
    public DeviceOperationResult sensorEnvironment(DeviceCall call) {
        if (!sensorReady()) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this machine");
        }
        return SensorDeviceSupport.environment(call, sensorWorld, sensorDimension, sensorX, sensorY, sensorZ,
                SENSOR_TIER);
    }

    @Override
    public DeviceOperationResult sensorRead(DeviceCall call) {
        if (!sensorReady()) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this machine");
        }
        return SensorDeviceSupport.read(call, sensorWorld, sensorDimension, sensorX, sensorY, sensorZ, SENSOR_TIER, 0,
                1, 0, machine.energy().stored(), machine.energy().capacity());
    }

    @Override
    public DeviceOperationResult sensorBlockId(DeviceCall call) {
        if (!sensorReady()) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this machine");
        }
        return SensorDeviceSupport.blockId(call, sensorWorld, sensorDimension, sensorX, sensorY, sensorZ, SENSOR_TIER);
    }

    @Override
    public DeviceOperationResult sensorBlockSolid(DeviceCall call) {
        if (!sensorReady()) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this machine");
        }
        return SensorDeviceSupport.blockSolid(call, sensorWorld, sensorDimension, sensorX, sensorY, sensorZ,
                SENSOR_TIER);
    }

    @Override
    public DeviceOperationResult sensorEntityCount(DeviceCall call) {
        if (!sensorReady()) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this machine");
        }
        return SensorDeviceSupport.entityCount(call, sensorWorld, sensorDimension, sensorX, sensorY, sensorZ,
                SENSOR_TIER);
    }

    @Override
    public DeviceOperationResult sensorEnergyPercent(DeviceCall call) {
        return SensorDeviceSupport.energyPercent(call, machine.energy().stored(), machine.energy().capacity());
    }

    @Override
    public DeviceOperationResult sensorEnergyLow(DeviceCall call) {
        return SensorDeviceSupport.energyLow(call, machine.energy().stored(), machine.energy().capacity());
    }

    @Override
    public DeviceOperationResult sensorIsDay(DeviceCall call) {
        if (!sensorReady()) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this machine");
        }
        return SensorDeviceSupport.isDay(call, sensorWorld, sensorDimension, sensorX, sensorY, sensorZ, SENSOR_TIER);
    }

    @Override
    public DeviceOperationResult sensorIsRaining(DeviceCall call) {
        if (!sensorReady()) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this machine");
        }
        return SensorDeviceSupport.isRaining(call, sensorWorld, sensorDimension, sensorX, sensorY, sensorZ,
                SENSOR_TIER);
    }

    private static DeviceOperationResult invalid(String code, String message) {
        return DeviceOperationResult.failure(DeviceOperationResult.Status.INVALID_ARGUMENT, code, message, true);
    }

    private static long intArgument(DeviceCall call, int index) {
        return ((IntValue) call.arguments().get(index)).value();
    }

    private static String stringArgument(DeviceCall call, int index) {
        return ((dev.powerup.runtime.StringValue) call.arguments().get(index)).value();
    }

    private static void put(DeviceCall call, DictValue dictionary, String key, Value value) {
        dictionary.put(call.values().string(key), value);
    }

    private static String displayName(ProgrammableMachine machine) {
        return switch (machine.kind()) {
            case PROCESSOR -> "Programmable Processor";
            case SORTER -> "Programmable Sorter";
            case FABRICATOR -> "Programmable Fabricator";
        };
    }
}
