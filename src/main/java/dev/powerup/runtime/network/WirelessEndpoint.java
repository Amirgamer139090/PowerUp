package dev.powerup.runtime.network;

import dev.powerup.runtime.device.DeviceId;
import java.util.Objects;

/**
 * Registered wireless endpoint state. Registration implies the device block
 * entity is loaded; chunk unload, destruction, and pickup unregister the
 * endpoint, so stale connections cannot remain valid.
 */
public record WirelessEndpoint(DeviceId id, long dimension, int x, int y, int z, int tier, String channel,
                               boolean available) {
    public WirelessEndpoint {
        Objects.requireNonNull(id, "id");
        if (!WirelessLimits.validTier(tier)) {
            throw new IllegalArgumentException("Invalid wireless tier");
        }
        if (!WirelessLimits.validChannel(channel)) {
            throw new IllegalArgumentException("Invalid wireless channel");
        }
        if (x < -30_000_000 || x > 30_000_000 || y < -2_032 || y > 2_031 || z < -30_000_000 || z > 30_000_000) {
            throw new IllegalArgumentException("Wireless endpoint position is outside the world");
        }
    }

    public WirelessEndpoint withAvailability(boolean newAvailable) {
        return new WirelessEndpoint(id, dimension, x, y, z, tier, channel, newAvailable);
    }

    public WirelessEndpoint withChannel(String newChannel) {
        return new WirelessEndpoint(id, dimension, x, y, z, tier, newChannel, available);
    }

    public WirelessEndpoint withPosition(long newDimension, int newX, int newY, int newZ) {
        return new WirelessEndpoint(id, newDimension, newX, newY, newZ, tier, channel, available);
    }

    public int rangeBlocks() {
        return WirelessLimits.rangeBlocks(tier);
    }

    public int maxQueuedMessages() {
        return WirelessLimits.maxQueuedMessages(tier);
    }
}
