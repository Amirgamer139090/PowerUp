package dev.powerup.runtime.network;

/**
 * Centralized wireless link limits. Both tiers share the global
 * {@link NetworkPayload} protocol ceiling of 1 KiB per message; tiers differ
 * in range, queue capacity, and transmission energy cost. Signal quality is a
 * bounded deterministic value derived only from distance and tier range: no
 * obstruction ray tracing, interference randomness, or cross-dimension links.
 */
public final class WirelessLimits {
    public static final int BASIC_TIER = 1;
    public static final int ADVANCED_TIER = 2;

    public static final int BASIC_RANGE_BLOCKS = 32;
    public static final int ADVANCED_RANGE_BLOCKS = 128;

    public static final int BASIC_MAX_QUEUED_MESSAGES = 16;
    public static final int ADVANCED_MAX_QUEUED_MESSAGES = 64;

    public static final long BASIC_ENERGY_BASE = 1;
    public static final long ADVANCED_ENERGY_BASE = 2;
    public static final long BASIC_ENERGY_BYTES_PER_UNIT = 512;
    public static final long ADVANCED_ENERGY_BYTES_PER_UNIT = 256;

    public static final int MAX_REGISTERED_DEVICES = 256;
    public static final int MAX_DISCOVERY_RESULTS = 32;
    public static final int MAX_CHANNEL_LENGTH = 32;
    public static final String DEFAULT_CHANNEL = "default";
    public static final int MAX_SIGNAL = 100;

    private WirelessLimits() {
    }

    public static int rangeBlocks(int tier) {
        return tier >= ADVANCED_TIER ? ADVANCED_RANGE_BLOCKS : BASIC_RANGE_BLOCKS;
    }

    public static int maxQueuedMessages(int tier) {
        return tier >= ADVANCED_TIER ? ADVANCED_MAX_QUEUED_MESSAGES : BASIC_MAX_QUEUED_MESSAGES;
    }

    public static long energyBase(int tier) {
        return tier >= ADVANCED_TIER ? ADVANCED_ENERGY_BASE : BASIC_ENERGY_BASE;
    }

    public static long energyBytesPerUnit(int tier) {
        return tier >= ADVANCED_TIER ? ADVANCED_ENERGY_BYTES_PER_UNIT : BASIC_ENERGY_BYTES_PER_UNIT;
    }

    public static long energyCost(int tier, int payloadBytes) {
        long unit = energyBytesPerUnit(tier);
        long variable = (payloadBytes + unit - 1) / unit;
        return energyBase(tier) + variable;
    }

    public static boolean validTier(int tier) {
        return tier == BASIC_TIER || tier == ADVANCED_TIER;
    }

    public static boolean validChannel(String channel) {
        if (channel == null || channel.isBlank() || channel.length() > MAX_CHANNEL_LENGTH) {
            return false;
        }
        for (int index = 0; index < channel.length(); index++) {
            if (Character.isISOControl(channel.charAt(index))) {
                return false;
            }
        }
        return true;
    }
}
