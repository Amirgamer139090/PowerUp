package dev.powerup.runtime.network;

import java.util.Objects;
import java.util.Optional;

public record NetworkSendResult(Status status, Optional<NetworkPacket> packet) {
    public enum Status {
        SENT, QUEUED, QUEUE_FULL, INVALID_DESTINATION, NOT_CONNECTED, NODE_UNAVAILABLE,
        PAYLOAD_TOO_LARGE, CAPABILITY_DENIED, SEQUENCE_EXHAUSTED, OUT_OF_RANGE, CHANNEL_MISMATCH,
        DIMENSION_MISMATCH, INSUFFICIENT_ENERGY
    }

    public NetworkSendResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(packet, "packet");
        if (status == Status.SENT || status == Status.QUEUED) {
            if (packet.isEmpty()) {
                throw new IllegalArgumentException("Accepted network send requires a packet");
            }
        } else if (packet.isPresent()) {
            throw new IllegalArgumentException("Rejected network send cannot contain a packet");
        }
    }

    public static NetworkSendResult sent(NetworkPacket packet) {
        return new NetworkSendResult(Status.SENT, Optional.of(packet));
    }

    public static NetworkSendResult queued(NetworkPacket packet) {
        return new NetworkSendResult(Status.QUEUED, Optional.of(packet));
    }

    public static NetworkSendResult rejected(Status status) {
        if (status == Status.SENT || status == Status.QUEUED) {
            throw new IllegalArgumentException("Accepted status requires a packet");
        }
        return new NetworkSendResult(status, Optional.empty());
    }

    public long sequence() {
        return packet.map(NetworkPacket::sequence).orElse(-1L);
    }
}
