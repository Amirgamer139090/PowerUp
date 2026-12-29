package dev.powerup.runtime.sensor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Centralized, platform-independent sensor validation and query execution.
 * Every operation enforces argument bounds, maximum ranges, maximum result
 * counts, and loaded-chunk checks before touching the world. Implementations
 * of {@link SensorWorld} live at the platform boundary; this class never
 * exposes Minecraft objects.
 */
public final class SensorSupport {
    public record SensorScanEntry(int dx, int dy, int dz, SensorBlockState block, boolean changed) {
        public SensorScanEntry {
            Objects.requireNonNull(block, "block");
        }
    }

    private SensorSupport() {
    }

    public static SensorBlockState block(SensorWorld world, long dimension, int x, int y, int z, int dx, int dy,
                                         int dz, int maxOffset) {
        Objects.requireNonNull(world, "world");
        requireOffset(dx, maxOffset, "dx");
        requireOffset(dy, maxOffset, "dy");
        requireOffset(dz, maxOffset, "dz");
        long targetX = (long) x + dx;
        long targetY = (long) y + dy;
        long targetZ = (long) z + dz;
        requireWorldPosition(targetX, targetY, targetZ);
        requireLoaded(world, dimension, (int) targetX, (int) targetY, (int) targetZ);
        return world.blockAt(dimension, (int) targetX, (int) targetY, (int) targetZ);
    }

    public static List<SensorScanEntry> scan(SensorWorld world, long dimension, int x, int y, int z, int radius,
                                             int maxRadius, int maxResults, Map<Long, String> previousBlocks) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(previousBlocks, "previousBlocks");
        if (radius < 1 || radius > maxRadius) {
            throw new SensorException("SENSOR_RADIUS_LIMIT", "Sensor scan radius is outside the allowed range");
        }
        List<SensorScanEntry> result = new ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) {
                        continue;
                    }
                    long targetX = (long) x + dx;
                    long targetY = (long) y + dy;
                    long targetZ = (long) z + dz;
                    requireWorldPosition(targetX, targetY, targetZ);
                    if (!world.isLoaded(dimension, (int) targetX, (int) targetY, (int) targetZ)) {
                        continue;
                    }
                    SensorBlockState block = world.blockAt(dimension, (int) targetX, (int) targetY, (int) targetZ);
                    if (!block.occupied()) {
                        continue;
                    }
                    long key = packOffset(dx, dy, dz);
                    String previous = previousBlocks.get(key);
                    boolean changed = previous != null && !previous.equals(block.id());
                    result.add(new SensorScanEntry(dx, dy, dz, block, changed));
                    if (result.size() >= maxResults) {
                        return List.copyOf(result);
                    }
                }
            }
        }
        return List.copyOf(result);
    }

    public static List<SensorEntityReading> entities(SensorWorld world, long dimension, int x, int y, int z,
                                                     int radius, int maxRadius, int maxResults) {
        Objects.requireNonNull(world, "world");
        if (radius < 1 || radius > maxRadius) {
            throw new SensorException("SENSOR_RADIUS_LIMIT", "Sensor entity radius is outside the allowed range");
        }
        if (!world.isLoaded(dimension, x, y, z)) {
            throw new SensorException("SENSOR_CHUNK_UNLOADED", "Sensor position chunk is not loaded");
        }
        List<SensorEntityReading> nearby = world.entitiesNear(dimension, x, y, z, radius, maxResults);
        List<SensorEntityReading> result = new ArrayList<>(nearby.size());
        for (SensorEntityReading reading : nearby) {
            if (reading == null || reading.category() == null) {
                continue;
            }
            long dx = (long) reading.x() - x;
            long dy = (long) reading.y() - y;
            long dz = (long) reading.z() - z;
            if (Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz))) > radius) {
                continue;
            }
            result.add(reading);
        }
        result.sort(Comparator.comparingLong(reading -> distance(x, y, z, reading.x(), reading.y(), reading.z())));
        if (result.size() > maxResults) {
            return List.copyOf(result.subList(0, maxResults));
        }
        return List.copyOf(result);
    }

    public static int distance(int dx, int dy, int dz) {
        requireOffset(dx, SensorLimits.MAX_DISTANCE_OFFSET, "dx");
        requireOffset(dy, SensorLimits.MAX_DISTANCE_OFFSET, "dy");
        requireOffset(dz, SensorLimits.MAX_DISTANCE_OFFSET, "dz");
        return (int) Math.max(Math.abs((long) dx), Math.max(Math.abs((long) dy), Math.abs((long) dz)));
    }

    public static int distance(int x, int y, int z, int targetX, int targetY, int targetZ) {
        long dx = (long) targetX - x;
        long dy = (long) targetY - y;
        long dz = (long) targetZ - z;
        return (int) Math.min(Integer.MAX_VALUE,
                Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz))));
    }

    public static SensorEnvironmentReading environment(SensorWorld world, long dimension, int x, int y, int z) {
        Objects.requireNonNull(world, "world");
        requireLoaded(world, dimension, x, y, z);
        return world.environment(dimension, x, y, z);
    }

    public static long packOffset(int dx, int dy, int dz) {
        return ((long) (dx + 64) << 16) | ((long) (dy + 64) << 8) | (dz + 64);
    }

    private static void requireOffset(int value, int maximum, String name) {
        if (value < -maximum || value > maximum) {
            throw new SensorException("SENSOR_RANGE_LIMIT", "Sensor " + name + " is outside the allowed range");
        }
    }

    private static void requireWorldPosition(long x, long y, long z) {
        if (x < -30_000_000 || x > 30_000_000 || y < -2_032 || y > 2_031 || z < -30_000_000 || z > 30_000_000) {
            throw new SensorException("SENSOR_POSITION_INVALID", "Sensor target position is outside the world");
        }
    }

    private static void requireLoaded(SensorWorld world, long dimension, int x, int y, int z) {
        if (!world.isLoaded(dimension, x, y, z)) {
            throw new SensorException("SENSOR_CHUNK_UNLOADED", "Sensor target chunk is not loaded");
        }
    }
}
