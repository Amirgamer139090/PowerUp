package dev.powerup.runtime.sensor;

import java.util.List;

/**
 * Platform boundary for server-authoritative world observation. Implementations
 * live at the NeoForge layer and never expose Minecraft objects to the runtime
 * core. All queries are bounded: callers pass explicit maximum result counts and
 * implementations never force-load chunks.
 */
public interface SensorWorld {
    boolean isLoaded(long dimension, int x, int y, int z);

    SensorBlockState blockAt(long dimension, int x, int y, int z);

    List<SensorEntityReading> entitiesNear(long dimension, int x, int y, int z, int radius, int maxResults);

    SensorEnvironmentReading environment(long dimension, int x, int y, int z);
}
