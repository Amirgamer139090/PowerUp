package dev.powerup.runtime.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SensorSupportTest {
    private static final long DIMENSION = 1L;
    private static final SensorBlockState AIR = new SensorBlockState("minecraft:air", false, true, false);
    private static final SensorBlockState STONE = new SensorBlockState("minecraft:stone", true, false, true);

    @Test
    void blockReadsWithinOffsetsAndRejectsOutOfRange() {
        FakeWorld world = new FakeWorld();
        world.put(DIMENSION, 10, 64, 10, STONE);
        SensorBlockState block = SensorSupport.block(world, DIMENSION, 10, 64, 10, 1, 0, -1,
                SensorLimits.BASIC_MAX_BLOCK_OFFSET);
        assertEquals(AIR, block);
        SensorBlockState read = SensorSupport.block(world, DIMENSION, 10, 64, 10, 0, 0, 0,
                SensorLimits.BASIC_MAX_BLOCK_OFFSET);
        assertEquals(STONE, read);
        SensorException error = assertThrows(SensorException.class,
                () -> SensorSupport.block(world, DIMENSION, 10, 64, 10, 3, 0, 0, SensorLimits.BASIC_MAX_BLOCK_OFFSET));
        assertEquals("SENSOR_RANGE_LIMIT", error.code());
    }

    @Test
    void blockRejectsInvalidWorldPositionsAndUnloadedChunks() {
        FakeWorld world = new FakeWorld();
        SensorException position = assertThrows(SensorException.class,
                () -> SensorSupport.block(world, DIMENSION, 10, 2031, 10, 0, 1, 0,
                        SensorLimits.ADVANCED_MAX_BLOCK_OFFSET));
        assertEquals("SENSOR_POSITION_INVALID", position.code());
        world.unload(DIMENSION, 11, 64, 10);
        SensorException unloaded = assertThrows(SensorException.class,
                () -> SensorSupport.block(world, DIMENSION, 10, 64, 10, 1, 0, 0,
                        SensorLimits.BASIC_MAX_BLOCK_OFFSET));
        assertEquals("SENSOR_CHUNK_UNLOADED", unloaded.code());
    }

    @Test
    void scanEnforcesRadiusBoundsAndSkipsUnloadedAndAir() {
        FakeWorld world = new FakeWorld();
        world.put(DIMENSION, 11, 64, 10, STONE);
        world.put(DIMENSION, 10, 65, 10, STONE);
        world.unload(DIMENSION, 9, 64, 10);
        Map<Long, String> previous = new HashMap<>();
        List<SensorSupport.SensorScanEntry> entries = SensorSupport.scan(world, DIMENSION, 10, 64, 10, 1,
                SensorLimits.BASIC_MAX_SCAN_RADIUS, SensorLimits.BASIC_MAX_SCAN_RESULTS, previous);
        assertEquals(2, entries.size());
        assertTrue(entries.stream().allMatch(entry -> entry.block().occupied()));
        assertTrue(entries.stream().noneMatch(entry -> entry.dx() == -1 && entry.dy() == 0 && entry.dz() == 0));

        SensorException radius = assertThrows(SensorException.class,
                () -> SensorSupport.scan(world, DIMENSION, 10, 64, 10, 0, SensorLimits.BASIC_MAX_SCAN_RADIUS,
                        SensorLimits.BASIC_MAX_SCAN_RESULTS, previous));
        assertEquals("SENSOR_RADIUS_LIMIT", radius.code());
        SensorException tooLarge = assertThrows(SensorException.class,
                () -> SensorSupport.scan(world, DIMENSION, 10, 64, 10, 3, SensorLimits.BASIC_MAX_SCAN_RADIUS,
                        SensorLimits.BASIC_MAX_SCAN_RESULTS, previous));
        assertEquals("SENSOR_RADIUS_LIMIT", tooLarge.code());
    }

    @Test
    void scanDetectsChangesAgainstPreviousSnapshotAndBoundsResults() {
        FakeWorld world = new FakeWorld();
        world.put(DIMENSION, 11, 64, 10, STONE);
        Map<Long, String> previous = new HashMap<>();
        List<SensorSupport.SensorScanEntry> first = SensorSupport.scan(world, DIMENSION, 10, 64, 10, 1,
                SensorLimits.BASIC_MAX_SCAN_RADIUS, SensorLimits.BASIC_MAX_SCAN_RESULTS, previous);
        assertEquals(1, first.size());
        assertFalse(first.get(0).changed());
        previous.put(SensorSupport.packOffset(first.get(0).dx(), first.get(0).dy(), first.get(0).dz()),
                first.get(0).block().id());

        world.put(DIMENSION, 11, 64, 10, new SensorBlockState("minecraft:dirt", true, false, true));
        List<SensorSupport.SensorScanEntry> second = SensorSupport.scan(world, DIMENSION, 10, 64, 10, 1,
                SensorLimits.BASIC_MAX_SCAN_RADIUS, SensorLimits.BASIC_MAX_SCAN_RESULTS, previous);
        assertEquals(1, second.size());
        assertTrue(second.get(0).changed());

        FakeWorld crowded = new FakeWorld();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (dx != 0 || dz != 0) {
                    crowded.put(DIMENSION, 10 + dx, 64, 10 + dz, STONE);
                }
            }
        }
        List<SensorSupport.SensorScanEntry> bounded = SensorSupport.scan(crowded, DIMENSION, 10, 64, 10, 2,
                SensorLimits.BASIC_MAX_SCAN_RADIUS, 5, new HashMap<>());
        assertEquals(5, bounded.size());
    }

    @Test
    void entitiesEnforceRadiusLoadedChecksSortingAndLimits() {
        FakeWorld world = new FakeWorld();
        world.entities = List.of(new SensorEntityReading("zombie", 12, 64, 10),
                new SensorEntityReading("player", 11, 64, 10), new SensorEntityReading("far", 20, 64, 10));
        List<SensorEntityReading> readings = SensorSupport.entities(world, DIMENSION, 10, 64, 10, 4,
                SensorLimits.BASIC_MAX_ENTITY_RADIUS, SensorLimits.BASIC_MAX_ENTITY_RESULTS);
        assertEquals(2, readings.size());
        assertEquals("player", readings.get(0).category());
        assertEquals("zombie", readings.get(1).category());

        List<SensorEntityReading> bounded = SensorSupport.entities(world, DIMENSION, 10, 64, 10, 4,
                SensorLimits.BASIC_MAX_ENTITY_RADIUS, 1);
        assertEquals(1, bounded.size());
        assertEquals("player", bounded.get(0).category());

        SensorException radius = assertThrows(SensorException.class,
                () -> SensorSupport.entities(world, DIMENSION, 10, 64, 10, 5,
                        SensorLimits.BASIC_MAX_ENTITY_RADIUS, SensorLimits.BASIC_MAX_ENTITY_RESULTS));
        assertEquals("SENSOR_RADIUS_LIMIT", radius.code());

        world.unload(DIMENSION, 10, 64, 10);
        SensorException unloaded = assertThrows(SensorException.class,
                () -> SensorSupport.entities(world, DIMENSION, 10, 64, 10, 4,
                        SensorLimits.BASIC_MAX_ENTITY_RADIUS, SensorLimits.BASIC_MAX_ENTITY_RESULTS));
        assertEquals("SENSOR_CHUNK_UNLOADED", unloaded.code());
    }

    @Test
    void distanceUsesChebyshevMetricWithBoundedOffsets() {
        assertEquals(3, SensorSupport.distance(3, -2, 1));
        assertEquals(0, SensorSupport.distance(0, 0, 0));
        assertEquals(64, SensorSupport.distance(64, 0, 0));
        SensorException error = assertThrows(SensorException.class, () -> SensorSupport.distance(65, 0, 0));
        assertEquals("SENSOR_RANGE_LIMIT", error.code());
        assertEquals(7, SensorSupport.distance(10, 64, 10, 17, 64, 10));
    }

    @Test
    void environmentRequiresLoadedChunk() {
        FakeWorld world = new FakeWorld();
        SensorEnvironmentReading reading = SensorSupport.environment(world, DIMENSION, 10, 64, 10);
        assertEquals("minecraft:plains", reading.biome());
        world.unload(DIMENSION, 10, 64, 10);
        SensorException error = assertThrows(SensorException.class,
                () -> SensorSupport.environment(world, DIMENSION, 10, 64, 10));
        assertEquals("SENSOR_CHUNK_UNLOADED", error.code());
    }

    @Test
    void packOffsetProducesDistinctBoundedKeys() {
        Set<Long> keys = new HashSet<>();
        int total = 0;
        for (int dx = -64; dx <= 64; dx += 17) {
            for (int dy = -64; dy <= 64; dy += 19) {
                for (int dz = -64; dz <= 64; dz += 23) {
                    keys.add(SensorSupport.packOffset(dx, dy, dz));
                    total++;
                }
            }
        }
        assertEquals(total, keys.size());
    }

    private static final class FakeWorld implements SensorWorld {
        private final Map<Key, SensorBlockState> blocks = new HashMap<>();
        private final Set<Key> unloaded = new HashSet<>();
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
            return blocks.getOrDefault(new Key(dimension, x, y, z), AIR);
        }

        @Override
        public List<SensorEntityReading> entitiesNear(long dimension, int x, int y, int z, int radius,
                                                      int maxResults) {
            return new ArrayList<>(entities);
        }

        @Override
        public SensorEnvironmentReading environment(long dimension, int x, int y, int z) {
            return new SensorEnvironmentReading("minecraft:plains", 0.8, 1000, true, false, false, true);
        }

        private record Key(long dimension, int x, int y, int z) {
        }
    }
}
