package dev.powerup.runtime.network;

import dev.powerup.runtime.device.DeviceId;
import java.util.Objects;

/**
 * Unified network address for every transport. {@code NetworkAddress.of(id)}
 * keeps the M27 wired semantics; wireless peers use
 * {@code NetworkAddress.of(Transport.WIRELESS, id)}. Parsing accepts both
 * prefixes so existing wired address strings remain valid.
 */
public record NetworkAddress(Transport transport, DeviceId nodeId) {
    public NetworkAddress {
        Objects.requireNonNull(transport, "transport");
        Objects.requireNonNull(nodeId, "nodeId");
    }

    public NetworkAddress(DeviceId nodeId) {
        this(Transport.WIRED, nodeId);
    }

    public NetworkAddress(String value) {
        this(parseTransport(value), parseNode(value));
    }

    public static NetworkAddress of(DeviceId nodeId) {
        return new NetworkAddress(Transport.WIRED, nodeId);
    }

    public static NetworkAddress of(Transport transport, DeviceId nodeId) {
        return new NetworkAddress(transport, nodeId);
    }

    public static NetworkAddress parse(String value) {
        return new NetworkAddress(value);
    }

    public String value() {
        return transport.prefix() + nodeId.value();
    }

    @Override
    public String toString() {
        return value();
    }

    private static Transport parseTransport(String value) {
        Objects.requireNonNull(value, "value");
        Transport transport = Transport.fromPrefix(value);
        if (transport == null) {
            throw new IllegalArgumentException("Unknown network address transport");
        }
        return transport;
    }

    private static DeviceId parseNode(String value) {
        Transport transport = Transport.fromPrefix(value);
        if (transport == null || value.length() == transport.prefix().length()) {
            throw new IllegalArgumentException("Invalid network address");
        }
        return DeviceId.of(value.substring(transport.prefix().length()));
    }
}
