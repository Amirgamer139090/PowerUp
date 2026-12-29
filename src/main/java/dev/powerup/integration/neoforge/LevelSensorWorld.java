package dev.powerup.integration.neoforge;

import dev.powerup.runtime.sensor.SensorBlockState;
import dev.powerup.runtime.sensor.SensorEntityReading;
import dev.powerup.runtime.sensor.SensorEnvironmentReading;
import dev.powerup.runtime.sensor.SensorException;
import dev.powerup.runtime.sensor.SensorWorld;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.biome.Biome;

/**
 * NeoForge world adapter for sensor queries. Resolves the server level from a
 * source block entity at call time, never force-loads chunks, and returns only
 * bounded, primitive sensor data. Nearby robots and programmable machines are
 * detected as blocks alongside entity entities.
 */
public final class LevelSensorWorld implements SensorWorld {
    private final BlockEntity source;

    public LevelSensorWorld(BlockEntity source) {
        this.source = source;
    }

    @Override
    public boolean isLoaded(long dimension, int x, int y, int z) {
        ServerLevel level = level();
        return level != null && dimension == dimensionId(level) && level.isLoaded(new BlockPos(x, y, z));
    }

    @Override
    public SensorBlockState blockAt(long dimension, int x, int y, int z) {
        ServerLevel level = requireLevel(dimension);
        BlockState state = level.getBlockState(new BlockPos(x, y, z));
        return new SensorBlockState(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(), state.isSolid(),
                state.canBeReplaced(), !state.isAir());
    }

    @Override
    public List<SensorEntityReading> entitiesNear(long dimension, int x, int y, int z, int radius, int maxResults) {
        ServerLevel level = level();
        if (level == null || dimension != dimensionId(level)) {
            return List.of();
        }
        BlockPos center = new BlockPos(x, y, z);
        List<SensorEntityReading> result = new ArrayList<>();
        for (Entity entity : level.getEntities(EntityTypeTest.forClass(Entity.class),
                candidate -> candidate.isAlive() && withinRadius(candidate.blockPosition(), x, y, z, radius))) {
            BlockPos pos = entity.blockPosition();
            result.add(new SensorEntityReading(categoryOf(entity), pos.getX(), pos.getY(), pos.getZ()));
        }
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) {
                        continue;
                    }
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (!level.isLoaded(pos)) {
                        continue;
                    }
                    BlockState state = level.getBlockState(pos);
                    String category = deviceCategory(state);
                    if (category != null) {
                        result.add(new SensorEntityReading(category, pos.getX(), pos.getY(), pos.getZ()));
                    }
                }
            }
        }
        result.sort(Comparator.comparingLong(reading -> (long) Math.max(Math.abs(reading.x() - x),
                Math.max(Math.abs(reading.y() - y), Math.abs(reading.z() - z)))));
        return result.size() > maxResults ? List.copyOf(result.subList(0, maxResults)) : List.copyOf(result);
    }

    @Override
    public SensorEnvironmentReading environment(long dimension, int x, int y, int z) {
        ServerLevel level = requireLevel(dimension);
        BlockPos pos = new BlockPos(x, y, z);
        Holder<Biome> biome = level.getBiome(pos);
        long dayTime = Math.floorMod(level.getDayTime(), 24000L);
        return new SensorEnvironmentReading(
                biome.unwrapKey().map(key -> key.identifier().toString()).orElse("minecraft:plains"),
                biome.value().getBaseTemperature(), dayTime, dayTime < 12000, level.isRaining(),
                level.isThundering(), level.canSeeSky(pos));
    }

    private ServerLevel level() {
        return source.getLevel() instanceof ServerLevel serverLevel ? serverLevel : null;
    }

    private ServerLevel requireLevel(long dimension) {
        ServerLevel level = level();
        if (level == null || dimension != dimensionId(level)) {
            throw new SensorException("SENSOR_CHUNK_UNLOADED", "Sensor target chunk is not loaded");
        }
        return level;
    }

    private static long dimensionId(Level level) {
        return level.dimension().identifier().toString().hashCode() & 0x7fffffffL;
    }

    private static boolean withinRadius(BlockPos pos, int x, int y, int z, int radius) {
        return Math.max(Math.abs(pos.getX() - x), Math.max(Math.abs(pos.getY() - y), Math.abs(pos.getZ() - z)))
                <= radius;
    }

    private static String categoryOf(Entity entity) {
        if (entity instanceof Player) {
            return "player";
        }
        if (entity instanceof Monster) {
            return "monster";
        }
        if (entity instanceof Animal) {
            return "animal";
        }
        return "other";
    }

    private static String deviceCategory(BlockState state) {
        if (state.getBlock() instanceof RobotBlock) {
            return "robot";
        }
        if (state.getBlock() instanceof ProgrammableMachineBlock) {
            return "machine";
        }
        return null;
    }
}
