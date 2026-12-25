package dev.powerup.hardware.peripheral;

import java.util.Objects;
import java.util.UUID;

public record PeripheralEndpoint(UUID peripheralInstanceId, String portId) {
    public PeripheralEndpoint {
        Objects.requireNonNull(peripheralInstanceId, "peripheralInstanceId");
        portId = text(portId);
    }

    public UUID instanceId() {
        return peripheralInstanceId;
    }

    private static String text(String value) {
        Objects.requireNonNull(value, "portId");
        if (value.isBlank() || value.length() > 128 || value.strip().length() != value.length()) {
            throw new IllegalArgumentException("Peripheral port identifier is invalid");
        }
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                throw new IllegalArgumentException("Peripheral port identifier contains a control character");
            }
        }
        return value;
    }
}
