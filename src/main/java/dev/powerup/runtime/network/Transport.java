package dev.powerup.runtime.network;

import java.util.Objects;

/**
 * Transport type of a network address. Wired addresses use cable-topology
 * scopes; wireless addresses use channel, dimension, and range based links.
 * Both transports share the same addressing, payload, packet, and result
 * contracts so application-level message handling does not change.
 */
public enum Transport {
    WIRED("wired:"),
    WIRELESS("wireless:");

    private final String prefix;

    Transport(String prefix) {
        this.prefix = prefix;
    }

    public String prefix() {
        return prefix;
    }

    public static Transport fromPrefix(String value) {
        Objects.requireNonNull(value, "value");
        for (Transport transport : values()) {
            if (value.startsWith(transport.prefix)) {
                return transport;
            }
        }
        return null;
    }
}
