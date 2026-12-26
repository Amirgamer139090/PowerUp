package dev.powerup.hardware.peripheral;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwarePortProfile;
import dev.powerup.hardware.desktop.DesktopPorts;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class PeripheralPorts {
    private PeripheralPorts() {
    }

    public static List<HardwarePortProfile> ports(HardwareModel model) {
        Objects.requireNonNull(model, "model");
        return DesktopPorts.dataPorts(model);
    }

    public static List<PeripheralEndpoint> endpoints(HardwareComponentInstance instance) {
        Objects.requireNonNull(instance, "instance");
        if (instance.model().isEmpty()) {
            return List.of();
        }
        List<PeripheralEndpoint> result = new ArrayList<>();
        for (HardwarePortProfile port : ports(instance.model().orElseThrow())) {
            result.add(new PeripheralEndpoint(instance.id(), port.id()));
        }
        return List.copyOf(result);
    }

    public static Optional<HardwarePortProfile> port(HardwareModel model, String portId) {
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(portId, "portId");
        return ports(model).stream().filter(port -> port.id().equals(portId)).findFirst();
    }
}
