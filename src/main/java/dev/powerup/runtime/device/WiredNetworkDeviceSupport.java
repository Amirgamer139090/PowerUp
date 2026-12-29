package dev.powerup.runtime.device;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.network.NetworkAddress;
import dev.powerup.runtime.network.NetworkNodeInfo;
import dev.powerup.runtime.network.NetworkPacket;
import dev.powerup.runtime.network.NetworkPayload;
import dev.powerup.runtime.network.NetworkScope;
import dev.powerup.runtime.network.NetworkSendResult;
import dev.powerup.runtime.network.WiredNetworkManager;
import java.util.Objects;

public final class WiredNetworkDeviceSupport {
    private WiredNetworkDeviceSupport() {
    }

    public static DeviceOperationResult send(DeviceCall call, WiredNetworkManager networks, NetworkScope scope) {
        Objects.requireNonNull(networks, "networks");
        Objects.requireNonNull(scope, "scope");
        final NetworkAddress destination;
        try {
            destination = NetworkAddress.parse(stringArgument(call, 0));
        } catch (IllegalArgumentException error) {
            return invalid("DEVICE_NETWORK_TARGET", "Invalid wired network destination");
        }
        final NetworkPayload payload;
        try {
            payload = NetworkPayload.fromGuest(call.arguments().get(1));
        } catch (IllegalArgumentException error) {
            return invalid("DEVICE_NETWORK_PAYLOAD", "Unsupported wired network payload");
        }
        NetworkSendResult result = networks.send(scope, call.deviceId(), destination, payload);
        if (result.status() == NetworkSendResult.Status.SENT || result.status() == NetworkSendResult.Status.QUEUED) {
            return DeviceOperationResult.success(call.values().integer(result.sequence()));
        }
        return switch (result.status()) {
            case QUEUE_FULL -> resource("DEVICE_NETWORK_QUOTA", "Wired network queue is full");
            case PAYLOAD_TOO_LARGE -> resource("DEVICE_NETWORK_PAYLOAD", "Wired network payload exceeds its limit");
            case INVALID_DESTINATION -> invalid("DEVICE_NETWORK_TARGET", "Wired network destination is unknown");
            case NOT_CONNECTED -> unavailable("DEVICE_NETWORK_DISCONNECTED", "Wired network destination is not reachable");
            case NODE_UNAVAILABLE -> unavailable("DEVICE_NETWORK_ENDPOINT", "Wired network endpoint is unavailable");
            case CAPABILITY_DENIED -> DeviceOperationResult.failure(DeviceOperationResult.Status.PERMISSION_DENIED,
                    "DEVICE_NETWORK_ENDPOINT_DENIED", "Wired network capability is not granted", false);
            case SEQUENCE_EXHAUSTED -> resource("DEVICE_NETWORK_SEQUENCE", "Wired network sequence is exhausted");
            case OUT_OF_RANGE -> unavailable("DEVICE_NETWORK_DISCONNECTED", "Wired network destination is not reachable");
            case CHANNEL_MISMATCH -> unavailable("DEVICE_NETWORK_CHANNEL", "Wired network channel does not match");
            case DIMENSION_MISMATCH -> unavailable("DEVICE_NETWORK_DIMENSION",
                    "Wired network devices are in different dimensions");
            case INSUFFICIENT_ENERGY -> resource("DEVICE_INSUFFICIENT_ENERGY", "Insufficient energy for transmission");
            case SENT, QUEUED -> throw new IllegalStateException("Accepted network result was not handled");
        };
    }

    public static DeviceOperationResult receive(DeviceCall call, WiredNetworkManager networks, NetworkScope scope) {
        Objects.requireNonNull(networks, "networks");
        Objects.requireNonNull(scope, "scope");
        NetworkPacket packet = networks.receive(scope, call.deviceId());
        if (packet == null) {
            return DeviceOperationResult.success(NoneValue.INSTANCE);
        }
        return DeviceOperationResult.success(packetDict(call, packet));
    }

    public static DictValue packetDict(DeviceCall call, NetworkPacket packet) {
        DictValue result = call.values().dictionary();
        put(call, result, "source", call.values().string(packet.sourceAddress().value()));
        put(call, result, "sourceId", call.values().string(packet.source().value()));
        put(call, result, "destination", call.values().string(packet.destinationAddress().value()));
        put(call, result, "payload", packet.payload().toGuest(call.values()));
        put(call, result, "type", call.values().string(packet.payload().typeId()));
        put(call, result, "messageType", call.values().string(packet.typeId()));
        put(call, result, "sequence", call.values().integer(packet.sequence()));
        put(call, result, "correlation", call.values().integer(packet.correlationId()));
        put(call, result, "sentAt", call.values().integer(packet.sentAt()));
        put(call, result, "ttl", call.values().integer(packet.ttlTicks()));
        return result;
    }

    public static DeviceOperationResult address(DeviceCall call, WiredNetworkManager networks, NetworkScope scope) {
        Objects.requireNonNull(networks, "networks");
        Objects.requireNonNull(scope, "scope");
        return DeviceOperationResult.success(call.values().string(networks.address(scope, call.deviceId())
                .map(NetworkAddress::value).orElse("")));
    }

    public static DeviceOperationResult scan(DeviceCall call, WiredNetworkManager networks, NetworkScope scope) {
        Objects.requireNonNull(networks, "networks");
        Objects.requireNonNull(scope, "scope");
        ListValue result = call.values().list();
        for (NetworkNodeInfo node : networks.scan(scope, call.deviceId())) {
            DictValue entry = call.values().dictionary();
            put(call, entry, "address", call.values().string(node.address().value()));
            put(call, entry, "nodeId", call.values().string(node.nodeId().value()));
            result.add(entry);
        }
        return DeviceOperationResult.success(result);
    }

    public static DeviceOperationResult pending(DeviceCall call, WiredNetworkManager networks, NetworkScope scope) {
        Objects.requireNonNull(networks, "networks");
        Objects.requireNonNull(scope, "scope");
        return DeviceOperationResult.success(call.values().integer(networks.pending(scope, call.deviceId())));
    }

    public static DeviceOperationResult connected(DeviceCall call, WiredNetworkManager networks, NetworkScope scope) {
        Objects.requireNonNull(networks, "networks");
        Objects.requireNonNull(scope, "scope");
        return DeviceOperationResult.success(call.values().bool(networks.connected(scope, call.deviceId())));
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
