package dev.powerup.runtime.network;

import dev.powerup.runtime.device.DeviceId;
import java.util.Objects;

public record NetworkAddress(DeviceId nodeId) {
    public static final String PREFIX = "wired:";

    public NetworkAddress {
        Objects.requireNonNull(nodeId, "nodeId");
    }

    public NetworkAddress(String value) {
        this(parseNode(value));
    }

    public static NetworkAddress of(DeviceId nodeId) {
        return new NetworkAddress(nodeId);
    }

    public static NetworkAddress parse(String value) {
        return new NetworkAddress(value);
    }

    public String value() {
        return PREFIX + nodeId.value();
    }

    @Override
    public String toString() {
        return value();
    }

    private static DeviceId parseNode(String value) {
        Objects.requireNonNull(value, "value");
        if (!value.startsWith(PREFIX) || value.length() == PREFIX.length()) {
            throw new IllegalArgumentException("Invalid wired network address");
        }
        return DeviceId.of(value.substring(PREFIX.length()));
    }
}
