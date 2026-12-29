package dev.powerup.hardware.peripheral;

import java.util.Objects;

public record PeripheralConnection(String id, PeripheralEndpoint peripheral, HostEndpoint host,
                                   PeripheralConnectionKind kind) {
    public PeripheralConnection {
        Objects.requireNonNull(id, "id");
        if (id.isBlank() || id.length() > 128 || id.strip().length() != id.length()) {
            throw new IllegalArgumentException("Peripheral connection identifier is invalid");
        }
        for (int index = 0; index < id.length(); index++) {
            if (Character.isISOControl(id.charAt(index))) {
                throw new IllegalArgumentException("Peripheral connection identifier contains a control character");
            }
        }
        Objects.requireNonNull(peripheral, "peripheral");
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(kind, "kind");
    }
}
