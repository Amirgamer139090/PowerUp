package dev.powerup.hardware.peripheral;

import java.util.Objects;

public final class PeripheralConnectionStore {
    private PeripheralConnectionState state = PeripheralConnectionState.empty();

    public synchronized void save(PeripheralConnectionState value) {
        state = Objects.requireNonNull(value, "value");
    }

    public synchronized PeripheralConnectionState state() {
        return state;
    }

    public synchronized void restore(PeripheralConnectionState value) {
        save(value);
    }
}
