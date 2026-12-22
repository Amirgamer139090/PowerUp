package dev.powerup.runtime.network;

import dev.powerup.runtime.device.DeviceId;
import java.util.Objects;

public record NetworkPacket(NetworkScope scope, DeviceId source, DeviceId destination,
                            NetworkAddress sourceAddress, NetworkAddress destinationAddress,
                            NetworkPayload payload, Type messageType, long sequence, long correlationId,
                            long sentAt, long ttlTicks) {
    public static final long DEFAULT_TTL_TICKS = 100;
    public static final long MAX_TTL_TICKS = 6_000;

    public enum Type {
        MESSAGE("message");

        private final String id;

        Type(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }
    }

    public NetworkPacket(NetworkScope scope, DeviceId source, DeviceId destination,
                         NetworkAddress sourceAddress, NetworkAddress destinationAddress,
                         NetworkPayload payload, long sequence, long correlationId, long sentAt, long ttlTicks) {
        this(scope, source, destination, sourceAddress, destinationAddress, payload, Type.MESSAGE, sequence,
                correlationId, sentAt, ttlTicks);
    }

    public NetworkPacket {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(sourceAddress, "sourceAddress");
        Objects.requireNonNull(destinationAddress, "destinationAddress");
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(messageType, "messageType");
        if (!source.equals(sourceAddress.nodeId()) || !destination.equals(destinationAddress.nodeId())) {
            throw new IllegalArgumentException("Packet addresses do not match packet endpoints");
        }
        if (sequence <= 0 || correlationId < 0 || sentAt < 0 || ttlTicks <= 0 || ttlTicks > MAX_TTL_TICKS) {
            throw new IllegalArgumentException("Invalid packet sequence, time, or TTL");
        }
    }

    public long expiresAt() {
        try {
            return Math.addExact(sentAt, ttlTicks);
        } catch (ArithmeticException error) {
            return Long.MAX_VALUE;
        }
    }

    public boolean isExpired(long now) {
        return now >= expiresAt();
    }

    public int payloadBytes() {
        return payload.sizeBytes();
    }

    public String typeId() {
        return messageType.id();
    }
}
