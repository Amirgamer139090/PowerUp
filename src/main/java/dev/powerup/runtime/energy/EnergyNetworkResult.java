package dev.powerup.runtime.energy;

import java.util.List;
import java.util.Objects;

public record EnergyNetworkResult(List<Transfer> transfers, long generated, long consumed, long transferred,
                                  int partitions, boolean overloaded, State state) {
    public EnergyNetworkResult {
        transfers = List.copyOf(Objects.requireNonNull(transfers, "transfers"));
        if (generated < 0 || consumed < 0 || transferred < 0 || partitions < 0 || state == null) {
            throw new IllegalArgumentException("Invalid energy network result");
        }
    }

    public enum State {
        OFFLINE,
        IDLE,
        ACTIVE,
        OVERLOADED
    }

    public record Transfer(String linkId, String source, String destination, long amount) {
        public Transfer {
            Objects.requireNonNull(linkId, "linkId");
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(destination, "destination");
            if (amount <= 0) {
                throw new IllegalArgumentException("Transfer amount must be positive");
            }
        }
    }
}
