package dev.powerup.runtime.energy;

import java.util.Objects;

public record EnergyNetworkLink(String id, String source, String destination, long maxTransfer) {
    public EnergyNetworkLink {
        requireId(id, "Link ID");
        requireId(source, "Source node ID");
        requireId(destination, "Destination node ID");
        if (source.equals(destination)) {
            throw new IllegalArgumentException("A network link cannot connect a node to itself");
        }
        if (maxTransfer <= 0 || maxTransfer > 1_000_000_000L) {
            throw new IllegalArgumentException("Link transfer rate must be positive and bounded");
        }
    }

    private static void requireId(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank() || value.length() > 64) {
            throw new IllegalArgumentException(name + " must contain 1 to 64 characters");
        }
    }
}
