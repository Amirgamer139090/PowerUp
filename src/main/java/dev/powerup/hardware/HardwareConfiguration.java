package dev.powerup.hardware;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public record HardwareConfiguration(List<HardwareConfigurationComponent> components,
                                     List<HardwareConfigurationConnection> connections,
                                     List<HardwarePowerConnection> powerConnections,
                                     Set<HardwareComponentRole> requiredRoles,
                                     Optional<HardwarePlatformContext> platform) {
    public HardwareConfiguration {
        components = List.copyOf(Objects.requireNonNull(components, "components"));
        connections = List.copyOf(Objects.requireNonNull(connections, "connections"));
        powerConnections = List.copyOf(Objects.requireNonNull(powerConnections, "powerConnections"));
        requiredRoles = HardwareSpecSupport.enumSet(requiredRoles);
        Objects.requireNonNull(platform, "platform");
        if (components.size() > 1_000 || connections.size() > 4_000 || powerConnections.size() > 4_000) {
            throw new IllegalArgumentException("Hardware configuration exceeds the structural input bound");
        }
    }

    public static HardwareConfiguration of(List<HardwareConfigurationComponent> components) {
        return new HardwareConfiguration(components, List.of(), List.of(), Set.of(), Optional.empty());
    }
}
