package dev.powerup.runtime.computer;

import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.network.NetworkNodeInfo;
import dev.powerup.runtime.network.NetworkScope;
import dev.powerup.runtime.network.WiredNetworkManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class ComputerNetworkService {
    private final WiredNetworkManager networks;
    private final NetworkScope scope;
    private final DeviceId nodeId;

    public ComputerNetworkService(WiredNetworkManager networks, NetworkScope scope, DeviceId nodeId) {
        this.networks = Objects.requireNonNull(networks, "networks");
        this.scope = Objects.requireNonNull(scope, "scope");
        this.nodeId = Objects.requireNonNull(nodeId, "nodeId");
    }

    public String address() {
        return networks.address(scope, nodeId).map(address -> address.value()).orElse("");
    }

    public List<NetworkNodeInfo> scan() {
        return networks.scan(scope, nodeId);
    }

    public int pending() {
        return networks.pending(scope, nodeId);
    }

    public boolean connected() {
        return networks.connected(scope, nodeId);
    }

    public List<String> status() {
        List<String> result = new ArrayList<>(4);
        result.add("connected=" + connected());
        result.add("address=" + (address().isEmpty() ? "none" : address()));
        result.add("nodes=" + scan().size());
        result.add("pending=" + pending());
        return List.copyOf(result);
    }

    public WiredNetworkManager manager() {
        return networks;
    }

    public NetworkScope scope() {
        return scope;
    }

    public DeviceId nodeId() {
        return nodeId;
    }
}
