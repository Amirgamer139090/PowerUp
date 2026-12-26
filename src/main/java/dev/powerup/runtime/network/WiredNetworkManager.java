package dev.powerup.runtime.network;

import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceResourceProfile;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

public final class WiredNetworkManager {
    public static final int MAX_SCOPES = 64;
    public static final int MAX_NODES_PER_SCOPE = 64;
    public static final int MAX_CABLES_PER_SCOPE = 256;
    public static final int MAX_QUEUE_MESSAGES = 32;
    public static final int MAX_SCAN_NODES = 32;

    private static final int MAX_TOPOLOGY_POSITIONS = MAX_NODES_PER_SCOPE + MAX_CABLES_PER_SCOPE;

    private final Map<NetworkScope, ScopeState> scopes = new HashMap<>();
    private long currentTick;

    public synchronized void registerNode(NetworkScope scope, DeviceId id, NetworkPos position) {
        registerNode(scope, id, position, DeviceResourceProfile.defaults(), true);
    }

    public synchronized void registerNode(NetworkScope scope, DeviceId id, NetworkPos position,
                                          DeviceResourceProfile limits, boolean networkCapability) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(limits, "limits");
        if (!networkCapability) {
            throw new SecurityException("NETWORK_CAPABILITY_DENIED");
        }
        ScopeState state = state(scope, true);
        Node existing = state.nodes.get(id);
        if (existing != null && !existing.position.equals(position)) {
            throw new IllegalArgumentException("Duplicate network node identity");
        }
        DeviceId positionOwner = state.nodePositions.get(position);
        if (positionOwner != null && !positionOwner.equals(id)) {
            throw new IllegalArgumentException("Network node position conflict");
        }
        if (state.cables.contains(position)) {
            throw new IllegalArgumentException("Network node and cable position conflict");
        }
        if (existing == null && state.nodes.size() >= MAX_NODES_PER_SCOPE) {
            throw new IllegalArgumentException("Network node limit exceeded");
        }
        state.nodes.put(id, new Node(id, position, limits, networkCapability));
        rebuild(state);
        purgeInvalid(state);
    }

    public synchronized void registerCable(NetworkScope scope, NetworkPos position) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(position, "position");
        ScopeState state = state(scope, true);
        if (state.nodePositions.containsKey(position)) {
            throw new IllegalArgumentException("Network cable and node position conflict");
        }
        if (state.cables.contains(position)) {
            return;
        }
        if (state.cables.size() >= MAX_CABLES_PER_SCOPE) {
            throw new IllegalArgumentException("Network cable limit exceeded");
        }
        state.cables.add(position);
        rebuild(state);
        purgeInvalid(state);
    }

    public synchronized void removeNode(NetworkScope scope, DeviceId id) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(id, "id");
        ScopeState state = existing(scope);
        if (state == null || state.nodes.remove(id) == null) {
            return;
        }
        rebuildNodePositions(state);
        state.outboxes.remove(id);
        state.inboxes.remove(id);
        rebuild(state);
        purgeInvalid(state);
        removeScopeIfEmpty(state);
    }

    public synchronized void removeCable(NetworkScope scope, NetworkPos position) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(position, "position");
        ScopeState state = existing(scope);
        if (state == null || !state.cables.remove(position)) {
            return;
        }
        rebuild(state);
        purgeInvalid(state);
        removeScopeIfEmpty(state);
    }

    public synchronized void setNodeAvailable(NetworkScope scope, DeviceId id, boolean available) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(id, "id");
        ScopeState state = existing(scope);
        if (state == null) {
            return;
        }
        Node node = state.nodes.get(id);
        if (node == null || node.available == available) {
            return;
        }
        node.available = available;
        if (!available) {
            state.outboxes.remove(id);
            state.inboxes.remove(id);
        }
        rebuild(state);
        purgeInvalid(state);
    }

    public synchronized Optional<NetworkAddress> address(NetworkScope scope, DeviceId id) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(id, "id");
        ScopeState state = existing(scope);
        if (state == null) {
            return Optional.empty();
        }
        Node node = state.nodes.get(id);
        if (node == null || !node.available || !node.networkCapability) {
            return Optional.empty();
        }
        return Optional.of(NetworkAddress.of(id));
    }

    public synchronized boolean connected(NetworkScope scope, DeviceId id) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(id, "id");
        ScopeState state = existing(scope);
        return state != null && state.connected.contains(id);
    }

    public synchronized List<NetworkNodeInfo> scan(NetworkScope scope, DeviceId id) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(id, "id");
        ScopeState state = existing(scope);
        if (state == null || !state.connected.contains(id)) {
            return List.of();
        }
        Set<DeviceId> reachable = state.reachable.getOrDefault(id, Set.of());
        ArrayList<NetworkNodeInfo> result = new ArrayList<>();
        for (Node node : state.nodes.values()) {
            if (node.id.equals(id) || !node.available || !reachable.contains(node.id)) {
                continue;
            }
            result.add(new NetworkNodeInfo(node.id, NetworkAddress.of(node.id)));
            if (result.size() == MAX_SCAN_NODES) {
                break;
            }
        }
        return List.copyOf(result);
    }

    public synchronized NetworkSendResult send(NetworkScope scope, DeviceId source, NetworkAddress destination,
                                                NetworkPayload payload) {
        return send(scope, source, destination, payload, NetworkPacket.DEFAULT_TTL_TICKS);
    }

    public synchronized NetworkSendResult send(NetworkScope scope, DeviceId source, NetworkAddress destination,
                                                NetworkPayload payload, long ttlTicks) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(payload, "payload");
        if (ttlTicks <= 0 || ttlTicks > NetworkPacket.MAX_TTL_TICKS) {
            throw new IllegalArgumentException("Invalid network TTL");
        }
        ScopeState state = existing(scope);
        if (state == null) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.NODE_UNAVAILABLE);
        }
        Node sourceNode = state.nodes.get(source);
        if (sourceNode == null || !sourceNode.available) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.NODE_UNAVAILABLE);
        }
        if (!sourceNode.networkCapability) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.CAPABILITY_DENIED);
        }
        if (source.equals(destination.nodeId())) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.INVALID_DESTINATION);
        }
        Node destinationNode = state.nodes.get(destination.nodeId());
        if (destinationNode == null) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.INVALID_DESTINATION);
        }
        if (!destinationNode.available) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.NODE_UNAVAILABLE);
        }
        if (!destinationNode.networkCapability) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.CAPABILITY_DENIED);
        }
        if (!canRoute(state, source, destination.nodeId())) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.NOT_CONNECTED);
        }
        final int payloadBytes;
        try {
            payloadBytes = payload.sizeBytes();
        } catch (IllegalArgumentException error) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.PAYLOAD_TOO_LARGE);
        }
        if (payloadBytes > NetworkPayload.MAX_PAYLOAD_BYTES || payloadBytes > sourceNode.limits.maxPayloadBytes()
                || payloadBytes > destinationNode.limits.maxPayloadBytes()) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.PAYLOAD_TOO_LARGE);
        }
        ArrayDeque<NetworkPacket> outbox = state.outboxes.computeIfAbsent(source,
                ignored -> new ArrayDeque<>());
        if (outbox.size() >= outboxLimit(sourceNode)) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.QUEUE_FULL);
        }
        if (state.nextSequence <= 0) {
            return NetworkSendResult.rejected(NetworkSendResult.Status.SEQUENCE_EXHAUSTED);
        }
        long sequence = state.nextSequence;
        state.nextSequence = sequence == Long.MAX_VALUE ? 0 : sequence + 1;
        NetworkPacket packet = new NetworkPacket(scope, source, destination.nodeId(), NetworkAddress.of(source),
                destination, payload, sequence, sequence, currentTick, ttlTicks);
        outbox.addLast(packet);
        Set<Long> delivered = pump(state);
        return delivered.contains(sequence) ? NetworkSendResult.sent(packet) : NetworkSendResult.queued(packet);
    }

    public synchronized NetworkPacket receive(NetworkScope scope, DeviceId endpoint) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(endpoint, "endpoint");
        ScopeState state = existing(scope);
        if (state == null) {
            return null;
        }
        Node node = state.nodes.get(endpoint);
        if (node == null || !node.available) {
            return null;
        }
        pump(state);
        purgeInvalid(state);
        ArrayDeque<NetworkPacket> inbox = state.inboxes.get(endpoint);
        return inbox == null ? null : inbox.pollFirst();
    }

    public synchronized int pending(NetworkScope scope, DeviceId endpoint) {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(endpoint, "endpoint");
        ScopeState state = existing(scope);
        if (state == null) {
            return 0;
        }
        Node node = state.nodes.get(endpoint);
        if (node == null || !node.available) {
            return 0;
        }
        pump(state);
        purgeInvalid(state);
        ArrayDeque<NetworkPacket> inbox = state.inboxes.get(endpoint);
        return inbox == null ? 0 : inbox.size();
    }

    public synchronized void tick(long tick) {
        if (tick < currentTick) {
            throw new IllegalArgumentException("Network time cannot move backwards");
        }
        currentTick = tick;
        for (ScopeState state : new ArrayList<>(scopes.values())) {
            state.currentTick = currentTick;
            pump(state);
            purgeInvalid(state);
        }
    }

    public synchronized long currentTick() {
        return currentTick;
    }

    public synchronized int nodeCount(NetworkScope scope) {
        ScopeState state = existing(scope);
        return state == null ? 0 : state.nodes.size();
    }

    public synchronized int cableCount(NetworkScope scope) {
        ScopeState state = existing(scope);
        return state == null ? 0 : state.cables.size();
    }

    public synchronized int scopeCount() {
        return scopes.size();
    }

    public synchronized void clear() {
        scopes.clear();
        currentTick = 0;
    }

    private ScopeState existing(NetworkScope scope) {
        ScopeState state = scopes.get(Objects.requireNonNull(scope, "scope"));
        if (state != null) {
            state.currentTick = currentTick;
        }
        return state;
    }

    private ScopeState state(NetworkScope scope, boolean create) {
        ScopeState state = existing(scope);
        if (state != null || !create) {
            return state;
        }
        if (scopes.size() >= MAX_SCOPES) {
            throw new IllegalArgumentException("Network scope limit exceeded");
        }
        state = new ScopeState(scope);
        state.currentTick = currentTick;
        scopes.put(scope, state);
        return state;
    }

    private static boolean canRoute(ScopeState state, DeviceId source, DeviceId destination) {
        Node sourceNode = state.nodes.get(source);
        Node destinationNode = state.nodes.get(destination);
        if (sourceNode == null || destinationNode == null || !sourceNode.available || !destinationNode.available
                || !sourceNode.networkCapability || !destinationNode.networkCapability) {
            return false;
        }
        return state.reachable.getOrDefault(source, Set.of()).contains(destination);
    }

    private static int outboxLimit(Node source) {
        return (int) Math.max(0, Math.min(MAX_QUEUE_MESSAGES, source.limits.maxMessages()));
    }

    private static int inboxLimit(Node source, Node destination) {
        return (int) Math.max(0, Math.min(MAX_QUEUE_MESSAGES,
                Math.min(source.limits.maxMessages(), destination.limits.maxMessages())));
    }

    private static Set<Long> pump(ScopeState state) {
        purgeInvalid(state);
        Set<Long> delivered = new HashSet<>();
        while (true) {
            Map.Entry<DeviceId, ArrayDeque<NetworkPacket>> candidateEntry = null;
            NetworkPacket candidate = null;
            for (Map.Entry<DeviceId, ArrayDeque<NetworkPacket>> entry : state.outboxes.entrySet()) {
                Node sourceNode = state.nodes.get(entry.getKey());
                ArrayDeque<NetworkPacket> outbox = entry.getValue();
                if (sourceNode == null || !sourceNode.available) {
                    outbox.clear();
                    continue;
                }
                while (!outbox.isEmpty() && (outbox.peekFirst().isExpired(state.currentTick)
                        || !canRoute(state, outbox.peekFirst().source(), outbox.peekFirst().destination()))) {
                    outbox.removeFirst();
                }
                if (outbox.isEmpty()) {
                    continue;
                }
                NetworkPacket packet = outbox.peekFirst();
                Node destination = state.nodes.get(packet.destination());
                ArrayDeque<NetworkPacket> inbox = state.inboxes.get(packet.destination());
                int pending = inbox == null ? 0 : inbox.size();
                if (pending >= inboxLimit(sourceNode, destination)) {
                    continue;
                }
                if (candidate == null || packet.sequence() < candidate.sequence()) {
                    candidate = packet;
                    candidateEntry = entry;
                }
            }
            if (candidate == null) {
                break;
            }
            ArrayDeque<NetworkPacket> inbox = state.inboxes.computeIfAbsent(candidate.destination(),
                    ignored -> new ArrayDeque<>());
            inbox.addLast(candidate);
            candidateEntry.getValue().removeFirst();
            delivered.add(candidate.sequence());
        }
        return delivered;
    }

    private static void purgeInvalid(ScopeState state) {
        for (ArrayDeque<NetworkPacket> queue : state.outboxes.values()) {
            queue.removeIf(packet -> packet.isExpired(state.currentTick) || !canRoute(state, packet.source(), packet.destination()));
        }
        for (ArrayDeque<NetworkPacket> queue : state.inboxes.values()) {
            queue.removeIf(packet -> packet.isExpired(state.currentTick) || !canRoute(state, packet.source(), packet.destination()));
        }
    }

    private static void rebuild(ScopeState state) {
        rebuildNodePositions(state);
        Map<DeviceId, Set<DeviceId>> reachable = new HashMap<>();
        Set<DeviceId> connected = new HashSet<>();
        for (Node node : state.nodes.values()) {
            if (!node.available || !node.networkCapability) {
                reachable.put(node.id, Set.of());
                continue;
            }
            TopologyWalk walk = walk(state, node);
            reachable.put(node.id, Set.copyOf(walk.nodes));
            if (!walk.nodes.isEmpty()) {
                connected.add(node.id);
            }
        }
        state.reachable = reachable;
        state.connected = Set.copyOf(connected);
    }

    private static TopologyWalk walk(ScopeState state, Node start) {
        ArrayDeque<NetworkPos> pending = new ArrayDeque<>();
        Set<NetworkPos> visited = new HashSet<>();
        Set<DeviceId> found = new HashSet<>();
        pending.add(start.position);
        visited.add(start.position);
        while (!pending.isEmpty()) {
            NetworkPos current = pending.removeFirst();
            boolean currentIsCable = state.cables.contains(current);
            for (NetworkPos next : current.neighbours()) {
                if (visited.contains(next)) {
                    continue;
                }
                if (state.cables.contains(next)) {
                    visited.add(next);
                    pending.addLast(next);
                    continue;
                }
                DeviceId other = state.nodePositions.get(next);
                if (other != null && currentIsCable && !other.equals(start.id)) {
                    Node node = state.nodes.get(other);
                    if (node != null && node.available && node.networkCapability) {
                        visited.add(next);
                        pending.addLast(next);
                        found.add(other);
                    }
                }
            }
            if (visited.size() > MAX_TOPOLOGY_POSITIONS) {
                return new TopologyWalk(Set.of());
            }
        }
        return new TopologyWalk(found);
    }

    private static void rebuildNodePositions(ScopeState state) {
        state.nodePositions.clear();
        for (Node node : state.nodes.values()) {
            state.nodePositions.put(node.position, node.id);
        }
    }

    private void removeScopeIfEmpty(ScopeState state) {
        if (!state.nodes.isEmpty() || !state.cables.isEmpty() || !queuesEmpty(state.outboxes)
                || !queuesEmpty(state.inboxes)) {
            return;
        }
        scopes.remove(state.scope);
    }

    private static boolean queuesEmpty(Map<DeviceId, ArrayDeque<NetworkPacket>> queues) {
        for (ArrayDeque<NetworkPacket> queue : queues.values()) {
            if (!queue.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static final class Node {
        private final DeviceId id;
        private final NetworkPos position;
        private final DeviceResourceProfile limits;
        private boolean available = true;
        private final boolean networkCapability;

        private Node(DeviceId id, NetworkPos position, DeviceResourceProfile limits, boolean networkCapability) {
            this.id = id;
            this.position = position;
            this.limits = limits;
            this.networkCapability = networkCapability;
        }
    }

    private static final class ScopeState {
        private final NetworkScope scope;
        private final TreeMap<DeviceId, Node> nodes = new TreeMap<>((left, right) -> left.value().compareTo(right.value()));
        private final TreeSet<NetworkPos> cables = new TreeSet<>((left, right) -> {
            int result = Long.compare(left.x(), right.x());
            if (result != 0) {
                return result;
            }
            result = Long.compare(left.y(), right.y());
            return result != 0 ? result : Long.compare(left.z(), right.z());
        });
        private final Map<NetworkPos, DeviceId> nodePositions = new HashMap<>();
        private final TreeMap<DeviceId, ArrayDeque<NetworkPacket>> outboxes = new TreeMap<>(
                (left, right) -> left.value().compareTo(right.value()));
        private final TreeMap<DeviceId, ArrayDeque<NetworkPacket>> inboxes = new TreeMap<>(
                (left, right) -> left.value().compareTo(right.value()));
        private Map<DeviceId, Set<DeviceId>> reachable = Map.of();
        private Set<DeviceId> connected = Set.of();
        private long nextSequence = 1;
        private long currentTick;

        private ScopeState(NetworkScope scope) {
            this.scope = scope;
        }
    }

    private record TopologyWalk(Set<DeviceId> nodes) {
    }
}
