package dev.powerup.runtime.device;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.network.NetworkAddress;
import dev.powerup.runtime.network.NetworkPacket;
import dev.powerup.runtime.network.NetworkPayload;
import dev.powerup.runtime.network.NetworkSendResult;
import dev.powerup.runtime.network.WirelessDeviceInfo;
import dev.powerup.runtime.network.WirelessNetworkService;
import java.util.Objects;

/**
 * Shared implementation of the wireless {@code powerup.network} device
 * operations. Wired operations remain in {@link WiredNetworkDeviceSupport};
 * adapters route each call to the matching transport support so one unified
 * {@code powerup.network} API serves both transports.
 */
public final class WirelessNetworkDeviceSupport {
    private WirelessNetworkDeviceSupport() {
    }

    public static DeviceOperationResult send(DeviceCall call, WirelessNetworkService wireless) {
        Objects.requireNonNull(wireless, "wireless");
        final NetworkAddress destination;
        try {
            destination = NetworkAddress.parse(stringArgument(call, 0));
        } catch (IllegalArgumentException error) {
            return invalid("DEVICE_NETWORK_TARGET", "Invalid network destination");
        }
        final NetworkPayload payload;
        try {
            payload = NetworkPayload.fromGuest(call.arguments().get(1));
        } catch (IllegalArgumentException error) {
            return invalid("DEVICE_NETWORK_PAYLOAD", "Unsupported network payload");
        }
        NetworkSendResult result = wireless.send(destination, payload);
        if (result.status() == NetworkSendResult.Status.SENT || result.status() == NetworkSendResult.Status.QUEUED) {
            return DeviceOperationResult.success(call.values().integer(result.sequence()));
        }
        return switch (result.status()) {
            case QUEUE_FULL -> resource("DEVICE_NETWORK_QUOTA", "Wireless inbox queue is full");
            case PAYLOAD_TOO_LARGE -> resource("DEVICE_NETWORK_PAYLOAD", "Network payload exceeds its limit");
            case INVALID_DESTINATION -> invalid("DEVICE_NETWORK_TARGET", "Network destination is unknown");
            case NOT_CONNECTED, OUT_OF_RANGE -> unavailable("DEVICE_NETWORK_DISCONNECTED",
                    "Wireless destination is out of range");
            case CHANNEL_MISMATCH -> unavailable("DEVICE_NETWORK_CHANNEL", "Wireless channel does not match");
            case DIMENSION_MISMATCH -> unavailable("DEVICE_NETWORK_DIMENSION",
                    "Wireless devices are in different dimensions");
            case NODE_UNAVAILABLE -> unavailable("DEVICE_NETWORK_ENDPOINT", "Wireless endpoint is unavailable");
            case INSUFFICIENT_ENERGY -> resource("DEVICE_INSUFFICIENT_ENERGY", "Insufficient energy for transmission");
            case CAPABILITY_DENIED -> DeviceOperationResult.failure(DeviceOperationResult.Status.PERMISSION_DENIED,
                    "DEVICE_NETWORK_ENDPOINT_DENIED", "Network capability is not granted", false);
            case SEQUENCE_EXHAUSTED -> resource("DEVICE_NETWORK_SEQUENCE", "Network sequence is exhausted");
            case SENT, QUEUED -> throw new IllegalStateException("Accepted network result was not handled");
        };
    }

    public static DeviceOperationResult receive(DeviceCall call, WirelessNetworkService wireless) {
        Objects.requireNonNull(wireless, "wireless");
        NetworkPacket packet = wireless.receive();
        if (packet == null) {
            return DeviceOperationResult.success(dev.powerup.runtime.NoneValue.INSTANCE);
        }
        return DeviceOperationResult.success(WiredNetworkDeviceSupport.packetDict(call, packet));
    }

    public static DeviceOperationResult pending(DeviceCall call, WirelessNetworkService wireless) {
        Objects.requireNonNull(wireless, "wireless");
        return DeviceOperationResult.success(call.values().integer(wireless.pending()));
    }

    public static DeviceOperationResult wirelessAvailable(DeviceCall call, WirelessNetworkService wireless) {
        Objects.requireNonNull(wireless, "wireless");
        return DeviceOperationResult.success(call.values().bool(wireless.available()));
    }

    public static DeviceOperationResult wirelessAddress(DeviceCall call, WirelessNetworkService wireless) {
        Objects.requireNonNull(wireless, "wireless");
        return DeviceOperationResult.success(call.values().string(wireless.address()));
    }

    public static DeviceOperationResult wirelessScan(DeviceCall call, WirelessNetworkService wireless) {
        Objects.requireNonNull(wireless, "wireless");
        ListValue result = call.values().list();
        for (WirelessDeviceInfo node : wireless.scan()) {
            DictValue entry = call.values().dictionary();
            put(call, entry, "address", call.values().string(node.address().value()));
            put(call, entry, "nodeId", call.values().string(node.nodeId().value()));
            put(call, entry, "distance", call.values().integer(node.distance()));
            put(call, entry, "signal", call.values().integer(node.signal()));
            result.add(entry);
        }
        return DeviceOperationResult.success(result);
    }

    public static DeviceOperationResult signal(DeviceCall call, WirelessNetworkService wireless) {
        Objects.requireNonNull(wireless, "wireless");
        final NetworkAddress destination;
        try {
            destination = NetworkAddress.parse(stringArgument(call, 0));
        } catch (IllegalArgumentException error) {
            return invalid("DEVICE_NETWORK_TARGET", "Invalid network destination");
        }
        return DeviceOperationResult.success(call.values().integer(wireless.signal(destination)));
    }

    public static DeviceOperationResult channel(DeviceCall call, WirelessNetworkService wireless) {
        Objects.requireNonNull(wireless, "wireless");
        return DeviceOperationResult.success(call.values().string(wireless.channel()));
    }

    public static DeviceOperationResult setChannel(DeviceCall call, WirelessNetworkService wireless) {
        Objects.requireNonNull(wireless, "wireless");
        String channel = stringArgument(call, 0);
        if (!wireless.setChannel(channel)) {
            return invalid("DEVICE_NETWORK_CHANNEL", "Invalid or unavailable wireless channel");
        }
        return DeviceOperationResult.success(call.values().bool(true));
    }

    private static DeviceOperationResult invalid(String code, String message) {
        return DeviceOperationResult.failure(DeviceOperationResult.Status.INVALID_ARGUMENT, code, message, true);
    }

    private static DeviceOperationResult resource(String code, String message) {
        return DeviceOperationResult.failure(DeviceOperationResult.Status.RESOURCE_EXHAUSTED, code, message, false);
    }

    private static DeviceOperationResult unavailable(String code, String message) {
        return DeviceOperationResult.failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, code, message, false);
    }

    private static String stringArgument(DeviceCall call, int index) {
        return ((dev.powerup.runtime.StringValue) call.arguments().get(index)).value();
    }

    private static void put(DeviceCall call, DictValue dictionary, String key, Value value) {
        dictionary.put(call.values().string(key), value);
    }
}
