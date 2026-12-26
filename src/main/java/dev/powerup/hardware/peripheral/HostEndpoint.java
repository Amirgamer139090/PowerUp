package dev.powerup.hardware.peripheral;

import java.util.Objects;
import java.util.UUID;

public record HostEndpoint(UUID desktopId, UUID componentInstanceId, String portId) {
    public HostEndpoint {
        Objects.requireNonNull(desktopId, "desktopId");
        Objects.requireNonNull(componentInstanceId, "componentInstanceId");
        Objects.requireNonNull(portId, "portId");
        if (portId.isBlank() || portId.length() > 128 || portId.strip().length() != portId.length()) {
            throw new IllegalArgumentException("Host port identifier is invalid");
        }
        for (int index = 0; index < portId.length(); index++) {
            if (Character.isISOControl(portId.charAt(index))) {
                throw new IllegalArgumentException("Host port identifier contains a control character");
            }
        }
    }

    public UUID componentId() {
        return componentInstanceId;
    }
}
