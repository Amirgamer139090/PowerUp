package dev.powerup.runtime.network;

import dev.powerup.runtime.device.DeviceId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.LongPredicate;

/**
 * Platform-independent wireless transport. Devices register bounded endpoints
 * (dimension, position, tier, channel); links require the same dimension and
 * channel, mutual availability, and chebyshev distance within both tiers'
 * ranges. Successful sends charge energy through the supplied callback only
 * after every validation passes, then deliver immediately into the
 * destination inbox. There is no guaranteed delivery across unload or
 * destruction: unavailable destinations are rejected, and removing an endpoint
 * clears its inbox so messages are never duplicated.
 */
public final class WirelessNetworkManager {
    private final Map<DeviceId, WirelessEndpoint> endpoints = new TreeMap<>(
            (left, right) -> left.value().compareTo(right.value()));
    private final Map<DeviceId, ArrayDeque<NetworkPacket>> inboxes = new TreeMap<>(
            (left, right) -> left.value().compareTo(right.value()));
    private long currentTick;
    private long nextSequence = 1;

    public synchronized void registerEndpoint(WirelessEndpoint endpoint) {
        Objects.requireNonNull(endpoint, "endpoint");
        WirelessEndpoint existing = endpoints.get(endpoint.id());
        if (existing == null && endpoints.size() >= WirelessLimits.MAX_REGISTERED_DEVICES) {
            throw new IllegalArgumentException("Wireless device limit exceeded");
        }
        endpoints.put(endpoint.id(), endpoint);
        if (!endpoint.available()) {
            inboxes.remove(endpoint.id());
        }
    }

    public synchronized void removeEndpoint(DeviceId id) {
        Objects.requireNonNull(id, "id");
        endpoints.remove(id);
        inboxes.remove(id);
    }

    public synchronized void setEndpointAvailable(DeviceId id, boolean available) {
        Objects.requireNonNull(id, "id");
        WirelessEndpoint endpoint = endpoints.get(id);
        if (endpoint == null || endpoint.available() == available) {
            return;
        }
        endpoints.put(id, endpoint.withAvailability(available));
        if (!available) {
            inboxes.remove(id);
        }
    }

    public synchronized boolean updateChannel(DeviceId id, String channel) {
        Objects.requireNonNull(id, "id");
        if (!WirelessLimits.validChannel(channel)) {
            return false;
        }
        WirelessEndpoint endpoint = endpoints.get(id);
        if (endpoint == null) {
            return false;
        }
        endpoints.put(id, endpoint.withChannel(channel));
        return true;
    }

    public synchronized void moveEndpoint(DeviceId id, long dimension, int x, int y, int z) {
        Objects.requireNonNull(id, "id");
        WirelessEndpoint endpoint = endpoints.get(id);
        if (endpoint == null) {
            return;
        }
        endpoints.put(id, endpoint.withPosition(dimension, x, y, z));
    }

    public synchronized Optional<WirelessEndpoint> endpoint(DeviceId id) {
        Objects.requireNonNull(id, "id");
        return Optional.ofNullable(endpoints.get(id));
    }

    public synchronized boolean available(DeviceId id) {
        Objects.requireNonNull(id, "id");
        WirelessEndpoint endpoint = endpoints.get(id);
        return endpoint != null && endpoint.available();
    }

    public synchronized Optional<NetworkAddress> address(DeviceId id) {
        Objects.requireNonNull(id, "id");
        WirelessEndpoint endpoint = endpoints.get(id);
        if (endpoint == null || !endpoint.available()) {
            return Optional.empty();
        }
        return Optional.of(NetworkAddress.of(Transport.WIRELESS, id));
    }

    public synchronized List<WirelessDeviceInfo> discover(DeviceId requester) {
        Objects.requireNonNull(requester, "requester");
        WirelessEndpoint source = endpoints.get(requester);
        if (source == null || !source.available()) {
            return List.of();
        }
        List<WirelessDeviceInfo> result = new ArrayList<>();
        for (WirelessEndpoint candidate : endpoints.values()) {
            if (candidate.id().equals(requester) || !candidate.available()
                    || !linkable(source, candidate)) {
                continue;
            }
            int distance = distance(source, candidate);
            result.add(new WirelessDeviceInfo(candidate.id(), NetworkAddress.of(Transport.WIRELESS, candidate.id()),
                    distance, signal(source, candidate)));
            if (result.size() >= WirelessLimits.MAX_DISCOVERY_RESULTS) {
                break;
            }
        }
        result.sort(Comparator.comparingInt(WirelessDeviceInfo::distance)
                .thenComparing(info -> info.nodeId().value()));
        return List.copyOf(result);
    }

    public synchronized int signal(DeviceId source, DeviceId destination) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(destination, "destination");
        WirelessEndpoint from = endpoints.get(source);
        WirelessEndpoint to = endpoints.get(destination);
        if (from == null || to == null || !from.available() || !to.available() || !linkable(from, to)) {
            return 0;
        }
        return signal(from, to);
    }

    public synchronized NetworkSendResult send(DeviceId source, NetworkAddress destination,
                                               NetworkPayload payload, LongPredicate energyCharge) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(payload, "payload");
        if (destination.transport() != Transport.WIRELESS) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.INVALID_DESTINATION);
        }
        WirelessEndpoint from = endpoints.get(source);
        if (from == null || !from.available()) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.NODE_UNAVAILABLE);
        }
        DeviceId destinationId = destination.nodeId();
        if (source.equals(destinationId)) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.INVALID_DESTINATION);
        }
        WirelessEndpoint to = endpoints.get(destinationId);
        if (to == null || !to.available()) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.NODE_UNAVAILABLE);
        }
        if (from.dimension() != to.dimension()) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.DIMENSION_MISMATCH);
        }
        if (!from.channel().equals(to.channel())) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.CHANNEL_MISMATCH);
        }
        int distance = distance(from, to);
        if (distance > linkRange(from, to)) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.OUT_OF_RANGE);
        }
        final int payloadBytes;
        try {
            payloadBytes = payload.sizeBytes();
        } catch (IllegalArgumentException error) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.PAYLOAD_TOO_LARGE);
        }
        if (payloadBytes > NetworkPayload.MAX_PAYLOAD_BYTES) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.PAYLOAD_TOO_LARGE);
        }
        ArrayDeque<NetworkPacket> inbox = inboxes.computeIfAbsent(destinationId, ignored -> new ArrayDeque<>());
        int limit = Math.min(from.maxQueuedMessages(), to.maxQueuedMessages());
        purgeExpired(inbox);
        if (inbox.size() >= limit) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.QUEUE_FULL);
        }
        long cost = WirelessLimits.energyCost(from.tier(), payloadBytes);
        if (energyCharge == null || !energyCharge.test(cost)) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.INSUFFICIENT_ENERGY);
        }
        if (nextSequence <= 0) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.SEQUENCE_EXHAUSTED);
        }
        long sequence = nextSequence;
        nextSequence = sequence == Long.MAX_VALUE ? 0 : sequence + 1;
        NetworkScope scope = NetworkScope.of("wireless", "dim-" + from.dimension());
        NetworkPacket packet = new NetworkPacket(scope, source, destinationId,
                NetworkAddress.of(Transport.WIRELESS, source), destination, payload, sequence, sequence,
                currentTick, NetworkPacket.DEFAULT_TTL_TICKS);
        inbox.addLast(packet);
        return NetworkSendResult.sent(packet);
    }

    public synchronized NetworkPacket receive(DeviceId endpoint) {
        Objects.requireNonNull(endpoint, "endpoint");
        WirelessEndpoint state = endpoints.get(endpoint);
        if (state == null || !state.available()) {
            return null;
        }
        ArrayDeque<NetworkPacket> inbox = inboxes.get(endpoint);
        if (inbox == null) {
            return null;
        }
        purgeExpired(inbox);
        return inbox.pollFirst();
    }

    public synchronized int pending(DeviceId endpoint) {
        Objects.requireNonNull(endpoint, "endpoint");
        WirelessEndpoint state = endpoints.get(endpoint);
        if (state == null || !state.available()) {
            return 0;
        }
        ArrayDeque<NetworkPacket> inbox = inboxes.get(endpoint);
        if (inbox == null) {
            return 0;
        }
        purgeExpired(inbox);
        return inbox.size();
    }

    public synchronized void tick(long tick) {
        if (tick < currentTick) {
            throw new IllegalArgumentException("Wireless network time cannot move backwards");
        }
        currentTick = tick;
        for (ArrayDeque<NetworkPacket> inbox : inboxes.values()) {
            purgeExpired(inbox);
        }
    }

    public synchronized long currentTick() {
        return currentTick;
    }

    public synchronized int deviceCount() {
        return endpoints.size();
    }

    public synchronized void clear() {
        endpoints.clear();
        inboxes.clear();
        currentTick = 0;
        nextSequence = 1;
    }

    private void purgeExpired(ArrayDeque<NetworkPacket> inbox) {
        inbox.removeIf(packet -> packet.isExpired(currentTick));
    }

    private static boolean linkable(WirelessEndpoint from, WirelessEndpoint to) {
        return from.dimension() == to.dimension() && from.channel().equals(to.channel())
                && distance(from, to) <= linkRange(from, to);
    }

    private static int linkRange(WirelessEndpoint from, WirelessEndpoint to) {
        return Math.min(from.rangeBlocks(), to.rangeBlocks());
    }

    private static int distance(WirelessEndpoint from, WirelessEndpoint to) {
        long dx = Math.abs((long) from.x() - to.x());
        long dy = Math.abs((long) from.y() - to.y());
        long dz = Math.abs((long) from.z() - to.z());
        return (int) Math.min(Integer.MAX_VALUE, Math.max(dx, Math.max(dy, dz)));
    }

    private static int signal(WirelessEndpoint from, WirelessEndpoint to) {
        int range = linkRange(from, to);
        int distance = distance(from, to);
        int signal = WirelessLimits.MAX_SIGNAL - (int) (distance * (long) (WirelessLimits.MAX_SIGNAL - 1) / range);
        return Math.max(1, Math.min(WirelessLimits.MAX_SIGNAL, signal));
    }
}
