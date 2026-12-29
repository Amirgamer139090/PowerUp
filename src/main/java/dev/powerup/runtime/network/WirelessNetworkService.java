package dev.powerup.runtime.network;

import dev.powerup.runtime.device.DeviceId;
import java.util.List;
import java.util.Objects;
import java.util.function.LongPredicate;

/**
 * Per-device view of the wireless transport. Wraps the shared
 * {@link WirelessNetworkManager} with the device identity and its energy
 * charge callback, so device adapters and the NeoForge lifecycle layer never
 * handle raw manager state.
 */
public final class WirelessNetworkService {
    private final WirelessNetworkManager manager;
    private final DeviceId nodeId;
    private final LongPredicate energyCharge;

    public WirelessNetworkService(WirelessNetworkManager manager, DeviceId nodeId, LongPredicate energyCharge) {
        this.manager = Objects.requireNonNull(manager, "manager");
        this.nodeId = Objects.requireNonNull(nodeId, "nodeId");
        this.energyCharge = energyCharge;
    }

    public boolean available() {
        return manager.available(nodeId);
    }

    public String address() {
        return manager.address(nodeId).map(NetworkAddress::value).orElse("");
    }

    public List<WirelessDeviceInfo> scan() {
        return manager.discover(nodeId);
    }

    public NetworkSendResult send(NetworkAddress destination, NetworkPayload payload) {
        return manager.send(nodeId, destination, payload, energyCharge);
    }

    public NetworkPacket receive() {
        return manager.receive(nodeId);
    }

    public int pending() {
        return manager.pending(nodeId);
    }

    public int signal(NetworkAddress destination) {
        if (destination.transport() != Transport.WIRELESS) {
            return 0;
        }
        return manager.signal(nodeId, destination.nodeId());
    }

    public String channel() {
        return manager.endpoint(nodeId).map(WirelessEndpoint::channel).orElse(WirelessLimits.DEFAULT_CHANNEL);
    }

    public boolean setChannel(String channel) {
        return manager.updateChannel(nodeId, channel);
    }

    public DeviceId nodeId() {
        return nodeId;
    }

    public WirelessNetworkManager manager() {
        return manager;
    }
}
