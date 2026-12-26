package dev.powerup.runtime.sensor;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.device.DeviceCall;
import dev.powerup.runtime.device.DeviceOperationResult;
import java.util.List;
import java.util.Map;

/**
 * Shared, platform-independent implementation of the {@code powerup.sensor}
 * device operations. Device adapters at the runtime and platform boundary
 * delegate here with their world adapter, position, sensor tier, and energy
 * state, so validation, bounds, and result shaping stay consistent across
 * computers, robots, and programmable machines.
 */
public final class SensorDeviceSupport {
    private SensorDeviceSupport() {
    }

    public static DeviceOperationResult available(DeviceCall call, SensorWorld world, long dimension, int x, int y,
                                                  int z, int tier) {
        if (tier <= 0 || world == null) {
            return invalid("SENSOR_UNAVAILABLE", "No sensor hardware is installed on this device");
        }
        return DeviceOperationResult.success(call.values().bool(world.isLoaded(dimension, x, y, z)));
    }

    public static DeviceOperationResult block(DeviceCall call, SensorWorld world, long dimension, int x, int y, int z,
                                              int tier) {
        requireTier(tier);
        try {
            int dx = intArgument(call, 0);
            int dy = intArgument(call, 1);
            int dz = intArgument(call, 2);
            SensorBlockState block = SensorSupport.block(world, dimension, x, y, z, dx, dy, dz, maxBlockOffset(tier));
            return DeviceOperationResult.success(blockValue(call.values(), block, dx, dy, dz));
        } catch (SensorException error) {
            return invalid(error.code(), error.getMessage());
        } catch (RuntimeException error) {
            return invalid("SENSOR_ARGUMENT_INVALID", "Sensor block arguments must be integers");
        }
    }

    public static DeviceOperationResult scan(DeviceCall call, SensorWorld world, long dimension, int x, int y, int z,
                                             int tier, Map<Long, String> scanCache) {
        requireTier(tier);
        try {
            int radius = intArgument(call, 0);
            List<SensorSupport.SensorScanEntry> entries = SensorSupport.scan(world, dimension, x, y, z, radius,
                    maxScanRadius(tier), maxScanResults(tier), scanCache);
            scanCache.clear();
            for (SensorSupport.SensorScanEntry entry : entries) {
                scanCache.put(SensorSupport.packOffset(entry.dx(), entry.dy(), entry.dz()), entry.block().id());
            }
            ListValue result = call.values().list();
            for (SensorSupport.SensorScanEntry entry : entries) {
                result.add(scanEntryValue(call.values(), entry));
            }
            return DeviceOperationResult.success(result);
        } catch (SensorException error) {
            return invalid(error.code(), error.getMessage());
        } catch (RuntimeException error) {
            return invalid("SENSOR_ARGUMENT_INVALID", "Sensor scan radius must be an integer");
        }
    }

    public static DeviceOperationResult entities(DeviceCall call, SensorWorld world, long dimension, int x, int y,
                                                 int z, int tier) {
        requireTier(tier);
        try {
            int radius = intArgument(call, 0);
            List<SensorEntityReading> readings = SensorSupport.entities(world, dimension, x, y, z, radius,
                    maxEntityRadius(tier), maxEntityResults(tier));
            ListValue result = call.values().list();
            for (SensorEntityReading reading : readings) {
                result.add(entityValue(call.values(), reading, x, y, z));
            }
            return DeviceOperationResult.success(result);
        } catch (SensorException error) {
            return invalid(error.code(), error.getMessage());
        } catch (RuntimeException error) {
            return invalid("SENSOR_ARGUMENT_INVALID", "Sensor entity radius must be an integer");
        }
    }

    public static DeviceOperationResult distance(DeviceCall call) {
        try {
            int dx = intArgument(call, 0);
            int dy = intArgument(call, 1);
            int dz = intArgument(call, 2);
            return DeviceOperationResult.success(call.values().integer(SensorSupport.distance(dx, dy, dz)));
        } catch (SensorException error) {
            return invalid(error.code(), error.getMessage());
        } catch (RuntimeException error) {
            return invalid("SENSOR_ARGUMENT_INVALID", "Sensor distance arguments must be integers");
        }
    }

    public static DeviceOperationResult energy(DeviceCall call, long stored, long capacity) {
        return DeviceOperationResult.success(energyValue(call.values(), stored, capacity));
    }

    public static DeviceOperationResult blockId(DeviceCall call, SensorWorld world, long dimension, int x, int y,
                                                int z, int tier) {
        requireTier(tier);
        try {
            int dx = intArgument(call, 0);
            int dy = intArgument(call, 1);
            int dz = intArgument(call, 2);
            SensorBlockState block = SensorSupport.block(world, dimension, x, y, z, dx, dy, dz, maxBlockOffset(tier));
            return DeviceOperationResult.success(call.values().string(block.id()));
        } catch (SensorException error) {
            return invalid(error.code(), error.getMessage());
        } catch (RuntimeException error) {
            return invalid("SENSOR_ARGUMENT_INVALID", "Sensor block arguments must be integers");
        }
    }

    public static DeviceOperationResult blockSolid(DeviceCall call, SensorWorld world, long dimension, int x, int y,
                                                   int z, int tier) {
        requireTier(tier);
        try {
            int dx = intArgument(call, 0);
            int dy = intArgument(call, 1);
            int dz = intArgument(call, 2);
            SensorBlockState block = SensorSupport.block(world, dimension, x, y, z, dx, dy, dz, maxBlockOffset(tier));
            return DeviceOperationResult.success(call.values().bool(block.solid() && !block.replaceable()));
        } catch (SensorException error) {
            return invalid(error.code(), error.getMessage());
        } catch (RuntimeException error) {
            return invalid("SENSOR_ARGUMENT_INVALID", "Sensor block arguments must be integers");
        }
    }

    public static DeviceOperationResult entityCount(DeviceCall call, SensorWorld world, long dimension, int x, int y,
                                                    int z, int tier) {
        requireTier(tier);
        try {
            int radius = intArgument(call, 0);
            List<SensorEntityReading> readings = SensorSupport.entities(world, dimension, x, y, z, radius,
                    maxEntityRadius(tier), maxEntityResults(tier));
            return DeviceOperationResult.success(call.values().integer(readings.size()));
        } catch (SensorException error) {
            return invalid(error.code(), error.getMessage());
        } catch (RuntimeException error) {
            return invalid("SENSOR_ARGUMENT_INVALID", "Sensor entity radius must be an integer");
        }
    }

    public static DeviceOperationResult energyPercent(DeviceCall call, long stored, long capacity) {
        return DeviceOperationResult.success(call.values().integer(capacity > 0 ? stored * 100 / capacity : 0));
    }

    public static DeviceOperationResult energyLow(DeviceCall call, long stored, long capacity) {
        long percent = capacity > 0 ? stored * 100 / capacity : 0;
        return DeviceOperationResult.success(call.values().bool(percent < SensorLimits.LOW_ENERGY_PERCENT));
    }

    public static DeviceOperationResult isDay(DeviceCall call, SensorWorld world, long dimension, int x, int y,
                                              int z, int tier) {
        return environmentFlag(call, world, dimension, x, y, z, tier, true);
    }

    public static DeviceOperationResult isRaining(DeviceCall call, SensorWorld world, long dimension, int x, int y,
                                                  int z, int tier) {
        return environmentFlag(call, world, dimension, x, y, z, tier, false);
    }

    public static DeviceOperationResult environment(DeviceCall call, SensorWorld world, long dimension, int x, int y,
                                                    int z, int tier) {
        if (tier < 2) {
            return invalid("SENSOR_TIER_REQUIRED", "Environment readings require an advanced sensor module");
        }
        try {
            SensorEnvironmentReading reading = SensorSupport.environment(world, dimension, x, y, z);
            return DeviceOperationResult.success(environmentValue(call.values(), reading));
        } catch (SensorException error) {
            return invalid(error.code(), error.getMessage());
        }
    }

    public static DeviceOperationResult read(DeviceCall call, SensorWorld world, long dimension, int x, int y, int z,
                                             int tier, int primaryDx, int primaryDy, int primaryDz, Long energyStored,
                                             Long energyCapacity) {
        if (tier <= 0 || world == null) {
            return invalid("SENSOR_UNAVAILABLE", "No sensor hardware is installed on this device");
        }
        DictValue result = call.values().dictionary();
        ValueRuntime values = call.values();
        put(values, result, "available", values.bool(world.isLoaded(dimension, x, y, z)));
        ListValue position = values.list();
        position.add(values.integer(x));
        position.add(values.integer(y));
        position.add(values.integer(z));
        put(values, result, "position", position);
        try {
            SensorBlockState block = SensorSupport.block(world, dimension, x, y, z, primaryDx, primaryDy, primaryDz,
                    maxBlockOffset(tier));
            put(values, result, "block", blockValue(values, block, primaryDx, primaryDy, primaryDz));
        } catch (SensorException error) {
            put(values, result, "block", values.string(""));
        }
        if (energyStored != null && energyCapacity != null) {
            put(values, result, "energy", energyValue(values, energyStored, energyCapacity));
        }
        if (tier >= 2) {
            try {
                put(values, result, "environment",
                        environmentValue(values, SensorSupport.environment(world, dimension, x, y, z)));
            } catch (SensorException error) {
                put(values, result, "environment", values.string(""));
            }
        }
        return DeviceOperationResult.success(result);
    }

    public static DictValue blockValue(ValueRuntime values, SensorBlockState block, int dx, int dy, int dz) {
        DictValue result = values.dictionary();
        put(values, result, "id", values.string(block.id()));
        put(values, result, "solid", values.bool(block.solid()));
        put(values, result, "replaceable", values.bool(block.replaceable()));
        put(values, result, "occupied", values.bool(block.occupied()));
        put(values, result, "dx", values.integer(dx));
        put(values, result, "dy", values.integer(dy));
        put(values, result, "dz", values.integer(dz));
        return result;
    }

    public static DictValue scanEntryValue(ValueRuntime values, SensorSupport.SensorScanEntry entry) {
        DictValue result = blockValue(values, entry.block(), entry.dx(), entry.dy(), entry.dz());
        put(values, result, "changed", values.bool(entry.changed()));
        return result;
    }

    public static DictValue entityValue(ValueRuntime values, SensorEntityReading reading, int deviceX, int deviceY,
                                        int deviceZ) {
        DictValue result = values.dictionary();
        int dx = reading.x() - deviceX;
        int dy = reading.y() - deviceY;
        int dz = reading.z() - deviceZ;
        put(values, result, "category", values.string(reading.category()));
        put(values, result, "dx", values.integer(dx));
        put(values, result, "dy", values.integer(dy));
        put(values, result, "dz", values.integer(dz));
        put(values, result, "distance", values.integer(SensorSupport.distance(deviceX, deviceY, deviceZ, reading.x(),
                reading.y(), reading.z())));
        return result;
    }

    public static DictValue environmentValue(ValueRuntime values, SensorEnvironmentReading reading) {
        DictValue result = values.dictionary();
        put(values, result, "biome", values.string(reading.biome()));
        put(values, result, "biomeTemperature", values.integerFromFloat(reading.biomeTemperature()));
        put(values, result, "dayTime", values.integer(reading.dayTime()));
        put(values, result, "day", values.bool(reading.day()));
        put(values, result, "raining", values.bool(reading.raining()));
        put(values, result, "thundering", values.bool(reading.thundering()));
        put(values, result, "skyVisible", values.bool(reading.skyVisible()));
        return result;
    }

    public static DictValue energyValue(ValueRuntime values, long stored, long capacity) {
        DictValue result = values.dictionary();
        long percent = capacity > 0 ? stored * 100 / capacity : 0;
        put(values, result, "stored", values.integer(stored));
        put(values, result, "capacity", values.integer(capacity));
        put(values, result, "percent", values.integer(percent));
        put(values, result, "low", values.bool(percent < SensorLimits.LOW_ENERGY_PERCENT));
        return result;
    }

    public static int maxBlockOffset(int tier) {
        return tier >= 2 ? SensorLimits.ADVANCED_MAX_BLOCK_OFFSET : SensorLimits.BASIC_MAX_BLOCK_OFFSET;
    }

    public static int maxScanRadius(int tier) {
        return tier >= 2 ? SensorLimits.ADVANCED_MAX_SCAN_RADIUS : SensorLimits.BASIC_MAX_SCAN_RADIUS;
    }

    public static int maxScanResults(int tier) {
        return tier >= 2 ? SensorLimits.ADVANCED_MAX_SCAN_RESULTS : SensorLimits.BASIC_MAX_SCAN_RESULTS;
    }

    public static int maxEntityRadius(int tier) {
        return tier >= 2 ? SensorLimits.ADVANCED_MAX_ENTITY_RADIUS : SensorLimits.BASIC_MAX_ENTITY_RADIUS;
    }

    public static int maxEntityResults(int tier) {
        return tier >= 2 ? SensorLimits.ADVANCED_MAX_ENTITY_RESULTS : SensorLimits.BASIC_MAX_ENTITY_RESULTS;
    }

    private static void requireTier(int tier) {
        if (tier <= 0) {
            throw new SensorException("SENSOR_UNAVAILABLE", "No sensor hardware is installed on this device");
        }
    }

    private static DeviceOperationResult environmentFlag(DeviceCall call, SensorWorld world, long dimension, int x,
                                                         int y, int z, int tier, boolean day) {
        if (tier < 2) {
            return invalid("SENSOR_TIER_REQUIRED", "Environment readings require an advanced sensor module");
        }
        try {
            SensorEnvironmentReading reading = SensorSupport.environment(world, dimension, x, y, z);
            return DeviceOperationResult.success(call.values().bool(day ? reading.day() : reading.raining()));
        } catch (SensorException error) {
            return invalid(error.code(), error.getMessage());
        }
    }

    private static DeviceOperationResult invalid(String code, String message) {
        return DeviceOperationResult.failure(DeviceOperationResult.Status.INVALID_ARGUMENT, code, message, true);
    }

    private static int intArgument(DeviceCall call, int index) {
        return Math.toIntExact(((IntValue) call.arguments().get(index)).value());
    }

    private static void put(ValueRuntime values, DictValue dictionary, String key, Value value) {
        dictionary.put(values.string(key), value);
    }
}
