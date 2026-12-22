package dev.powerup.runtime.network;

import dev.powerup.runtime.device.DeviceId;
import java.util.Objects;

/**
 * One wireless discovery result: a reachable peer with its unified wireless
 * address, chebyshev distance, and bounded signal quality.
 */
public record WirelessDeviceInfo(DeviceId nodeId, NetworkAddress address, int distance, int signal) {
    public WirelessDeviceInfo {
        Objects.requireNonNull(nodeId, "nodeId");
        Objects.requireNonNull(address, "address");
        if (address.transport() != Transport.WIRELESS || !nodeId.equals(address.nodeId())) {
            throw new IllegalArgumentException("Wireless discovery address does not match the node");
        }
        if (distance < 0 || signal < 0 || signal > WirelessLimits.MAX_SIGNAL) {
            throw new IllegalArgumentException("Invalid wireless discovery metrics");
        }
    }
}
