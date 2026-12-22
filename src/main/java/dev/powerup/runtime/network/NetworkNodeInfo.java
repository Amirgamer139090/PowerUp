package dev.powerup.runtime.network;

import dev.powerup.runtime.device.DeviceId;
import java.util.Objects;

public record NetworkNodeInfo(DeviceId nodeId, NetworkAddress address) {
    public NetworkNodeInfo {
        Objects.requireNonNull(nodeId, "nodeId");
        Objects.requireNonNull(address, "address");
        if (!nodeId.equals(address.nodeId())) {
            throw new IllegalArgumentException("Node identity and address do not match");
        }
    }
}
