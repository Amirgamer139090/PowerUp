package dev.powerup.runtime.device;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

public final class NetworkBus {
    private final Map<DeviceId, ArrayDeque<NetworkMessage>> inboxes = new HashMap<>();
    private long nextSequence = 1;

    public synchronized int inboxSize(DeviceId endpoint) {
        ArrayDeque<NetworkMessage> inbox = inboxes.get(endpoint);
        return inbox == null ? 0 : inbox.size();
    }

    public synchronized NetworkMessage send(DeviceId source, DeviceId destination, String payload) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(payload, "payload");
        if (nextSequence <= 0) {
            throw new IllegalStateException("Network sequence limit exhausted");
        }
        long sequence = nextSequence;
        nextSequence = nextSequence == Long.MAX_VALUE ? 0 : nextSequence + 1;
        NetworkMessage message = new NetworkMessage(source, destination, payload, sequence);
        inboxes.computeIfAbsent(destination, ignored -> new ArrayDeque<>()).addLast(message);
        return message;
    }

    public synchronized NetworkMessage receive(DeviceId endpoint) {
        Objects.requireNonNull(endpoint, "endpoint");
        ArrayDeque<NetworkMessage> inbox = inboxes.get(endpoint);
        return inbox == null ? null : inbox.pollFirst();
    }
}
