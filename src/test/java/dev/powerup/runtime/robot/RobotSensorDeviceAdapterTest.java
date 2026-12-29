package dev.powerup.runtime.robot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.BooleanValue;
import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.device.DeviceCall;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceOperationResult;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.sensor.SensorBlockState;
import dev.powerup.runtime.sensor.SensorEntityReading;
import dev.powerup.runtime.sensor.SensorEnvironmentReading;
import dev.powerup.runtime.sensor.SensorWorld;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RobotSensorDeviceAdapterTest {
    private static final ValueRuntime VALUES = new ValueRuntime();
    private static final long DIMENSION = 0L;

    @Test
    void sensorTierReflectsInstalledSensorModules() {
        RobotHardwareDeviceAdapter none = adapter(hardware("robot-sensor-none", List.of()));
        assertEquals(0, none.sensorTier());
        DeviceOperationResult unavailable = none.sensorAvailable(call("available", List.of()));
        assertFalse(unavailable.isSuccess());
        assertEquals("SENSOR_UNAVAILABLE", unavailable.error().orElseThrow().code());

        RobotHardwareDeviceAdapter basic = adapter(hardware("robot-sensor-basic", List.of("basic_sensor_module")));
        assertEquals(1, basic.sensorTier());

        RobotHardwareDeviceAdapter advanced = adapter(hardware("robot-sensor-advanced",
                List.of("advanced_sensor_module")));
        assertEquals(2, advanced.sensorTier());

        RobotHardwareDeviceAdapter both = adapter(hardware("robot-sensor-both",
                List.of("basic_sensor_module", "advanced_sensor_module")));
        assertEquals(2, both.sensorTier());
    }

    @Test
    void sensorOperationsReadThroughThePoseWorld() {
        RobotHardware hardware = hardware("robot-sensor-ops", List.of("advanced_sensor_module"));
        RobotHardwareDeviceAdapter adapter = adapter(hardware);
        FakeWorld world = new FakeWorld();
        world.put(DIMENSION, 0, 65, -1, new SensorBlockState("minecraft:stone", true, false, true));
        world.put(DIMENSION, 0, 64, -1, new SensorBlockState("minecraft:stone", true, false, true));
        world.entities = List.of(new SensorEntityReading("player", 2, 64, 0));
        adapter.setSensorWorld(world);
        adapter.setMovementController(movement(hardware, 0, 64, 0, RobotMovementDirection.NORTH));

        DeviceOperationResult available = adapter.sensorAvailable(call("available", List.of()));
        assertTrue(available.isSuccess());
        assertTrue(((BooleanValue) available.valueOrThrow()).value());

        DeviceOperationResult block = adapter.sensorBlock(call("block",
                List.of(VALUES.integer(0), VALUES.integer(1), VALUES.integer(-1))));
        assertTrue(block.isSuccess());
        DictValue blockValue = (DictValue) block.valueOrThrow();
        assertEquals("minecraft:stone", ((StringValue) blockValue.get(VALUES.string("id"))).value());

        DeviceOperationResult scan = adapter.sensorScan(call("scan", List.of(VALUES.integer(2))));
        assertTrue(scan.isSuccess());
        assertEquals(2, ((ListValue) scan.valueOrThrow()).size());

        DeviceOperationResult entities = adapter.sensorEntities(call("entities", List.of(VALUES.integer(4))));
        assertTrue(entities.isSuccess());
        ListValue readings = (ListValue) entities.valueOrThrow();
        assertEquals(1, readings.size());
        DictValue reading = (DictValue) readings.get(0);
        assertEquals("player", ((StringValue) reading.get(VALUES.string("category"))).value());
        assertEquals(2, ((IntValue) reading.get(VALUES.string("distance"))).value());

        DeviceOperationResult energy = adapter.sensorEnergy(call("energy", List.of()));
        assertTrue(energy.isSuccess());
        DictValue energyValue = (DictValue) energy.valueOrThrow();
        assertEquals(10_000, ((IntValue) energyValue.get(VALUES.string("capacity"))).value());

        DeviceOperationResult environment = adapter.sensorEnvironment(call("environment", List.of()));
        assertTrue(environment.isSuccess());
        assertEquals("minecraft:plains",
                ((StringValue) ((DictValue) environment.valueOrThrow()).get(VALUES.string("biome"))).value());

        DeviceOperationResult read = adapter.sensorRead(call("read", List.of()));
        assertTrue(read.isSuccess());
        DictValue snapshot = (DictValue) read.valueOrThrow();
        assertEquals("minecraft:stone",
                ((StringValue) ((DictValue) snapshot.get(VALUES.string("block"))).get(VALUES.string("id"))).value());
    }

    @Test
    void sensorOperationsRejectInvalidArgumentsAndUnavailableWorld() {
        RobotHardware hardware = hardware("robot-sensor-errors", List.of("advanced_sensor_module"));
        RobotHardwareDeviceAdapter adapter = adapter(hardware);
        DeviceOperationResult noWorld = adapter.sensorBlock(call("block",
                List.of(VALUES.integer(1), VALUES.integer(0), VALUES.integer(0))));
        assertFalse(noWorld.isSuccess());
        assertEquals("SENSOR_UNAVAILABLE", noWorld.error().orElseThrow().code());

        adapter.setSensorWorld(new FakeWorld());
        adapter.setMovementController(movement(hardware, 0, 64, 0, RobotMovementDirection.NORTH));

        DeviceOperationResult outOfRange = adapter.sensorBlock(call("block",
                List.of(VALUES.integer(5), VALUES.integer(0), VALUES.integer(0))));
        assertFalse(outOfRange.isSuccess());
        assertEquals("SENSOR_RANGE_LIMIT", outOfRange.error().orElseThrow().code());

        DeviceOperationResult badRadius = adapter.sensorScan(call("scan", List.of(VALUES.integer(9))));
        assertFalse(badRadius.isSuccess());
        assertEquals("SENSOR_RADIUS_LIMIT", badRadius.error().orElseThrow().code());
    }

    @Test
    void robotStateExposesOperationalHardwareAndProgramInfo() {
        RobotHardware hardware = hardware("robot-sensor-state", List.of("advanced_sensor_module"));
        RobotHardwareDeviceAdapter adapter = adapter(hardware);
        adapter.setSensorWorld(new FakeWorld());
        adapter.setMovementController(movement(hardware, 5, 64, -3, RobotMovementDirection.EAST));

        DeviceOperationResult result = adapter.sensorRobotState(call("robotState", List.of()));
        assertTrue(result.isSuccess());
        DictValue state = (DictValue) result.valueOrThrow();
        assertTrue(((BooleanValue) state.get(VALUES.string("operational"))).value());
        assertEquals("EAST", ((StringValue) state.get(VALUES.string("direction"))).value());
        ListValue position = (ListValue) state.get(VALUES.string("position"));
        assertEquals(5, ((IntValue) position.get(0)).value());
        assertEquals(64, ((IntValue) position.get(1)).value());
        assertEquals(-3, ((IntValue) position.get(2)).value());
        assertTrue(((ListValue) state.get(VALUES.string("capabilities"))).size() > 0);
        assertEquals(10_000,
                ((IntValue) ((DictValue) state.get(VALUES.string("energy"))).get(VALUES.string("capacity"))).value());
        assertTrue(((IntValue) state.get(VALUES.string("durability"))).value() > 0);
        assertTrue(((BooleanValue) state.get(VALUES.string("movementAvailable"))).value());
        assertFalse(((BooleanValue) state.get(VALUES.string("obstacleAhead"))).value());
        assertEquals("", ((StringValue) state.get(VALUES.string("program"))).value());
        assertEquals("UNASSIGNED", ((StringValue) state.get(VALUES.string("programState"))).value());
        assertFalse(((BooleanValue) state.get(VALUES.string("behaviorRunning"))).value());
    }

    private static RobotHardwareDeviceAdapter adapter(RobotHardware hardware) {
        return new RobotHardwareDeviceAdapter(hardware);
    }

    private static RobotHardware hardware(String id, List<String> extraModules) {
        List<String> modules = new ArrayList<>(List.of("advanced_processor", "advanced_battery", "advanced_motor"));
        modules.addAll(extraModules);
        return RobotHardware.create(id, "advanced_chassis", modules, RobotModuleRegistry.withDefaults(), 100);
    }

    private static RobotMovementController movement(RobotHardware hardware, int x, int y, int z,
                                                    RobotMovementDirection direction) {
        return new RobotMovementController(hardware, new TestMovementWorld(), (from, to) -> true,
                new RobotMovementPose(DIMENSION, x, y, z, direction));
    }

    private static DeviceCall call(String function, List<Value> arguments) {
        return new DeviceCall(DeviceId.of("robot-sensor-test"), ProgramId.of("robot-sensor-program"), "powerup.sensor",
                function, arguments, 0, VALUES);
    }

    private static final class TestMovementWorld implements RobotMovementWorld {
        @Override
        public boolean isLoaded(long dimension, int x, int y, int z) {
            return true;
        }

        @Override
        public boolean isSolid(long dimension, int x, int y, int z) {
            return false;
        }
    }

    private static final class FakeWorld implements SensorWorld {
        private final Map<Key, SensorBlockState> blocks = new HashMap<>();
        private List<SensorEntityReading> entities = List.of();

        void put(long dimension, int x, int y, int z, SensorBlockState state) {
            blocks.put(new Key(dimension, x, y, z), state);
        }

        @Override
        public boolean isLoaded(long dimension, int x, int y, int z) {
            return true;
        }

        @Override
        public SensorBlockState blockAt(long dimension, int x, int y, int z) {
            return blocks.getOrDefault(new Key(dimension, x, y, z),
                    new SensorBlockState("minecraft:air", false, true, false));
        }

        @Override
        public List<SensorEntityReading> entitiesNear(long dimension, int x, int y, int z, int radius,
                                                      int maxResults) {
            return entities;
        }

        @Override
        public SensorEnvironmentReading environment(long dimension, int x, int y, int z) {
            return new SensorEnvironmentReading("minecraft:plains", 0.8, 1000, true, false, false, true);
        }

        private record Key(long dimension, int x, int y, int z) {
        }
    }
}
