package dev.powerup.runtime.sensor;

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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SensorDeviceSupportTest {
    private static final long DIMENSION = 7L;
    private static final ValueRuntime VALUES = new ValueRuntime();

    @Test
    void availableRequiresSensorHardwareAndReportsLoadedState() {
        FakeWorld world = new FakeWorld();
        DeviceOperationResult missing = SensorDeviceSupport.available(call("available", List.of()), world, DIMENSION,
                0, 64, 0, 0);
        assertFalse(missing.isSuccess());
        assertEquals("SENSOR_UNAVAILABLE", missing.error().orElseThrow().code());

        DeviceOperationResult loaded = SensorDeviceSupport.available(call("available", List.of()), world, DIMENSION,
                0, 64, 0, 1);
        assertTrue(loaded.isSuccess());
        assertTrue(((BooleanValue) loaded.valueOrThrow()).value());

        world.unload(DIMENSION, 0, 64, 0);
        DeviceOperationResult unloaded = SensorDeviceSupport.available(call("available", List.of()), world,
                DIMENSION, 0, 64, 0, 1);
        assertTrue(unloaded.isSuccess());
        assertFalse(((BooleanValue) unloaded.valueOrThrow()).value());
    }

    @Test
    void blockReturnsStructuredStateAndValidatesOffsets() {
        FakeWorld world = new FakeWorld();
        world.put(DIMENSION, 1, 64, 0, new SensorBlockState("minecraft:stone", true, false, true));
        DeviceOperationResult result = SensorDeviceSupport.block(call("block",
                List.of(VALUES.integer(1), VALUES.integer(0), VALUES.integer(0))), world, DIMENSION, 0, 64, 0, 1);
        assertTrue(result.isSuccess());
        DictValue block = (DictValue) result.valueOrThrow();
        assertEquals("minecraft:stone", ((StringValue) block.get(VALUES.string("id"))).value());
        assertTrue(((BooleanValue) block.get(VALUES.string("solid"))).value());
        assertFalse(((BooleanValue) block.get(VALUES.string("replaceable"))).value());
        assertTrue(((BooleanValue) block.get(VALUES.string("occupied"))).value());

        DeviceOperationResult outOfRange = SensorDeviceSupport.block(call("block",
                List.of(VALUES.integer(3), VALUES.integer(0), VALUES.integer(0))), world, DIMENSION, 0, 64, 0, 1);
        assertFalse(outOfRange.isSuccess());
        assertEquals("SENSOR_RANGE_LIMIT", outOfRange.error().orElseThrow().code());

        DeviceOperationResult advanced = SensorDeviceSupport.block(call("block",
                List.of(VALUES.integer(3), VALUES.integer(0), VALUES.integer(0))), world, DIMENSION, 0, 64, 0, 2);
        assertTrue(advanced.isSuccess());
    }

    @Test
    void scanReturnsBoundedEntriesAndTracksChanges() {
        FakeWorld world = new FakeWorld();
        world.put(DIMENSION, 1, 64, 0, new SensorBlockState("minecraft:stone", true, false, true));
        Map<Long, String> cache = new HashMap<>();
        DeviceOperationResult first = SensorDeviceSupport.scan(call("scan", List.of(VALUES.integer(1))), world,
                DIMENSION, 0, 64, 0, 1, cache);
        assertTrue(first.isSuccess());
        ListValue entries = (ListValue) first.valueOrThrow();
        assertEquals(1, entries.size());
        DictValue entry = (DictValue) entries.get(0);
        assertEquals("minecraft:stone", ((StringValue) entry.get(VALUES.string("id"))).value());
        assertFalse(((BooleanValue) entry.get(VALUES.string("changed"))).value());
        assertFalse(cache.isEmpty());

        world.put(DIMENSION, 1, 64, 0, new SensorBlockState("minecraft:dirt", true, false, true));
        DeviceOperationResult second = SensorDeviceSupport.scan(call("scan", List.of(VALUES.integer(1))), world,
                DIMENSION, 0, 64, 0, 1, cache);
        DictValue changed = (DictValue) ((ListValue) second.valueOrThrow()).get(0);
        assertTrue(((BooleanValue) changed.get(VALUES.string("changed"))).value());

        DeviceOperationResult tooLarge = SensorDeviceSupport.scan(call("scan", List.of(VALUES.integer(3))), world,
                DIMENSION, 0, 64, 0, 1, cache);
        assertFalse(tooLarge.isSuccess());
        assertEquals("SENSOR_RADIUS_LIMIT", tooLarge.error().orElseThrow().code());
    }

    @Test
    void entitiesReturnCategorizedSortedReadings() {
        FakeWorld world = new FakeWorld();
        world.entities = List.of(new SensorEntityReading("zombie", 3, 64, 0),
                new SensorEntityReading("player", 1, 64, 0));
        DeviceOperationResult result = SensorDeviceSupport.entities(call("entities", List.of(VALUES.integer(4))),
                world, DIMENSION, 0, 64, 0, 1);
        assertTrue(result.isSuccess());
        ListValue readings = (ListValue) result.valueOrThrow();
        assertEquals(2, readings.size());
        DictValue first = (DictValue) readings.get(0);
        assertEquals("player", ((StringValue) first.get(VALUES.string("category"))).value());
        assertEquals(1, ((IntValue) first.get(VALUES.string("distance"))).value());
        assertEquals(1, ((IntValue) first.get(VALUES.string("dx"))).value());
    }

    @Test
    void distanceReturnsChebyshevInteger() {
        DeviceOperationResult result = SensorDeviceSupport.distance(call("distance",
                List.of(VALUES.integer(3), VALUES.integer(-2), VALUES.integer(1))));
        assertTrue(result.isSuccess());
        assertEquals(3, ((IntValue) result.valueOrThrow()).value());

        DeviceOperationResult invalid = SensorDeviceSupport.distance(call("distance",
                List.of(VALUES.integer(65), VALUES.integer(0), VALUES.integer(0))));
        assertFalse(invalid.isSuccess());
        assertEquals("SENSOR_RANGE_LIMIT", invalid.error().orElseThrow().code());
    }

    @Test
    void energyReportsPercentAndLowCondition() {
        DeviceOperationResult result = SensorDeviceSupport.energy(call("energy", List.of()), 50, 200);
        DictValue energy = (DictValue) result.valueOrThrow();
        assertEquals(50, ((IntValue) energy.get(VALUES.string("stored"))).value());
        assertEquals(200, ((IntValue) energy.get(VALUES.string("capacity"))).value());
        assertEquals(25, ((IntValue) energy.get(VALUES.string("percent"))).value());
        assertFalse(((BooleanValue) energy.get(VALUES.string("low"))).value());

        DeviceOperationResult low = SensorDeviceSupport.energy(call("energy", List.of()), 10, 200);
        assertTrue(((BooleanValue) ((DictValue) low.valueOrThrow()).get(VALUES.string("low"))).value());
    }

    @Test
    void environmentRequiresAdvancedTier() {
        FakeWorld world = new FakeWorld();
        DeviceOperationResult basic = SensorDeviceSupport.environment(call("environment", List.of()), world,
                DIMENSION, 0, 64, 0, 1);
        assertFalse(basic.isSuccess());
        assertEquals("SENSOR_TIER_REQUIRED", basic.error().orElseThrow().code());

        DeviceOperationResult advanced = SensorDeviceSupport.environment(call("environment", List.of()), world,
                DIMENSION, 0, 64, 0, 2);
        assertTrue(advanced.isSuccess());
        DictValue reading = (DictValue) advanced.valueOrThrow();
        assertEquals("minecraft:plains", ((StringValue) reading.get(VALUES.string("biome"))).value());
        assertTrue(((BooleanValue) reading.get(VALUES.string("day"))).value());
        assertTrue(((BooleanValue) reading.get(VALUES.string("skyVisible"))).value());
    }

    @Test
    void readCombinesPositionBlockEnergyAndEnvironment() {
        FakeWorld world = new FakeWorld();
        world.put(DIMENSION, 0, 65, 0, new SensorBlockState("minecraft:stone", true, false, true));
        DeviceOperationResult result = SensorDeviceSupport.read(call("read", List.of()), world, DIMENSION, 0, 64, 0,
                2, 0, 1, 0, 50L, 200L);
        assertTrue(result.isSuccess());
        DictValue snapshot = (DictValue) result.valueOrThrow();
        assertTrue(((BooleanValue) snapshot.get(VALUES.string("available"))).value());
        ListValue position = (ListValue) snapshot.get(VALUES.string("position"));
        assertEquals(0, ((IntValue) position.get(0)).value());
        assertEquals(64, ((IntValue) position.get(1)).value());
        DictValue block = (DictValue) snapshot.get(VALUES.string("block"));
        assertEquals("minecraft:stone", ((StringValue) block.get(VALUES.string("id"))).value());
        DictValue energy = (DictValue) snapshot.get(VALUES.string("energy"));
        assertEquals(25, ((IntValue) energy.get(VALUES.string("percent"))).value());
        DictValue environment = (DictValue) snapshot.get(VALUES.string("environment"));
        assertEquals("minecraft:plains", ((StringValue) environment.get(VALUES.string("biome"))).value());

        DeviceOperationResult basic = SensorDeviceSupport.read(call("read", List.of()), world, DIMENSION, 0, 64, 0,
                1, 0, 1, 0, null, null);
        DictValue basicSnapshot = (DictValue) basic.valueOrThrow();
        assertFalse(basicSnapshot.containsKey(VALUES.string("environment")));
        assertFalse(basicSnapshot.containsKey(VALUES.string("energy")));
    }

    @Test
    void scalarOperationsReturnProgrammableValues() {
        FakeWorld world = new FakeWorld();
        world.put(DIMENSION, 1, 64, 0, new SensorBlockState("minecraft:stone", true, false, true));
        world.entities = List.of(new SensorEntityReading("player", 1, 64, 0), new SensorEntityReading("zombie", 2, 64, 0));

        DeviceOperationResult blockId = SensorDeviceSupport.blockId(call("blockId",
                List.of(VALUES.integer(1), VALUES.integer(0), VALUES.integer(0))), world, DIMENSION, 0, 64, 0, 1);
        assertTrue(blockId.isSuccess());
        assertEquals("minecraft:stone", ((StringValue) blockId.valueOrThrow()).value());

        DeviceOperationResult solid = SensorDeviceSupport.blockSolid(call("blockSolid",
                List.of(VALUES.integer(1), VALUES.integer(0), VALUES.integer(0))), world, DIMENSION, 0, 64, 0, 1);
        assertTrue(((BooleanValue) solid.valueOrThrow()).value());
        DeviceOperationResult airSolid = SensorDeviceSupport.blockSolid(call("blockSolid",
                List.of(VALUES.integer(0), VALUES.integer(1), VALUES.integer(0))), world, DIMENSION, 0, 64, 0, 1);
        assertFalse(((BooleanValue) airSolid.valueOrThrow()).value());

        DeviceOperationResult count = SensorDeviceSupport.entityCount(call("entityCount",
                List.of(VALUES.integer(4))), world, DIMENSION, 0, 64, 0, 1);
        assertTrue(count.isSuccess());
        assertEquals(2, ((IntValue) count.valueOrThrow()).value());

        DeviceOperationResult percent = SensorDeviceSupport.energyPercent(call("energyPercent", List.of()), 50, 200);
        assertEquals(25, ((IntValue) percent.valueOrThrow()).value());
        assertTrue(((BooleanValue) SensorDeviceSupport.energyLow(call("energyLow", List.of()), 10, 200)
                .valueOrThrow()).value());
        assertFalse(((BooleanValue) SensorDeviceSupport.energyLow(call("energyLow", List.of()), 50, 200)
                .valueOrThrow()).value());

        DeviceOperationResult day = SensorDeviceSupport.isDay(call("isDay", List.of()), world, DIMENSION, 0, 64, 0, 2);
        assertTrue(((BooleanValue) day.valueOrThrow()).value());
        DeviceOperationResult raining = SensorDeviceSupport.isRaining(call("isRaining", List.of()), world, DIMENSION,
                0, 64, 0, 2);
        assertFalse(((BooleanValue) raining.valueOrThrow()).value());
        DeviceOperationResult tiered = SensorDeviceSupport.isDay(call("isDay", List.of()), world, DIMENSION, 0, 64, 0,
                1);
        assertFalse(tiered.isSuccess());
        assertEquals("SENSOR_TIER_REQUIRED", tiered.error().orElseThrow().code());
    }

    private static DeviceCall call(String function, List<Value> arguments) {
        return new DeviceCall(DeviceId.of("sensor-test-device"), ProgramId.of("sensor-test-program"), "powerup.sensor",
                function, arguments, 0, VALUES);
    }

    private static final class FakeWorld implements SensorWorld {
        private final Map<Key, SensorBlockState> blocks = new HashMap<>();
        private final java.util.Set<Key> unloaded = new java.util.HashSet<>();
        private List<SensorEntityReading> entities = List.of();

        void put(long dimension, int x, int y, int z, SensorBlockState state) {
            blocks.put(new Key(dimension, x, y, z), state);
        }

        void unload(long dimension, int x, int y, int z) {
            unloaded.add(new Key(dimension, x, y, z));
        }

        @Override
        public boolean isLoaded(long dimension, int x, int y, int z) {
            return !unloaded.contains(new Key(dimension, x, y, z));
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
