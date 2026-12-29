package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareConfigurationConnection;
import dev.powerup.hardware.HardwarePowerConnection;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public record DesktopComputer(UUID id, Optional<UUID> ownerId, DesktopPlatformKey platformKey,
                              Optional<DesktopPlatformDefinition> platform,
                              DesktopPlatformReferenceStatus platformStatus,
                              List<DesktopComponentAssignment> components,
                              List<HardwareConfigurationConnection> connections,
                              List<HardwarePowerConnection> powerConnections,
                              DesktopAssemblyState assemblyState, DesktopReadinessState readinessState) {
    private static final Comparator<DesktopComponentAssignment> ASSIGNMENT_ORDER = Comparator
            .comparing((DesktopComponentAssignment value) -> value.slot())
            .thenComparingInt(DesktopComponentAssignment::position)
            .thenComparing(value -> value.instance().id().toString());

    public DesktopComputer {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(platformKey, "platformKey");
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(platformStatus, "platformStatus");
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(connections, "connections");
        Objects.requireNonNull(powerConnections, "powerConnections");
        Objects.requireNonNull(assemblyState, "assemblyState");
        Objects.requireNonNull(readinessState, "readinessState");
        if (components.size() > DesktopLimits.MAX_COMPONENTS || connections.size() > DesktopLimits.MAX_DATA_CONNECTIONS
                || powerConnections.size() > DesktopLimits.MAX_POWER_CONNECTIONS) {
            throw new IllegalArgumentException("Desktop computer exceeds its structural bounds");
        }
        if (platformStatus == DesktopPlatformReferenceStatus.RESOLVED && platform.isEmpty()
                || (platformStatus == DesktopPlatformReferenceStatus.UNKNOWN_PLATFORM
                || platformStatus == DesktopPlatformReferenceStatus.UNSUPPORTED_REVISION) && platform.isPresent()
                || platform.isPresent() && !platform.get().key().equals(platformKey)) {
            throw new IllegalArgumentException("Desktop platform reference state is inconsistent");
        }
        List<DesktopComponentAssignment> sortedComponents = new ArrayList<>(components);
        sortedComponents.sort(ASSIGNMENT_ORDER);
        components = List.copyOf(sortedComponents);
        connections = List.copyOf(connections.stream().sorted(Comparator.comparing(HardwareConfigurationConnection::id)).toList());
        powerConnections = List.copyOf(powerConnections.stream().sorted(Comparator.comparing(HardwarePowerConnection::id)).toList());
        Set<UUID> componentIds = new HashSet<>();
        Set<String> positions = new HashSet<>();
        for (DesktopComponentAssignment assignment : components) {
            if (!componentIds.add(assignment.instance().id())
                    || !positions.add(assignment.slot().id() + ":" + assignment.position())) {
                throw new IllegalArgumentException("Duplicate desktop component identity or position");
            }
        }
        Set<String> connectionIds = new HashSet<>();
        for (HardwareConfigurationConnection connection : connections) {
            if (!connectionIds.add(connection.id())) {
                throw new IllegalArgumentException("Duplicate desktop connection identifier");
            }
        }
        for (HardwarePowerConnection connection : powerConnections) {
            if (!connectionIds.add(connection.id())) {
                throw new IllegalArgumentException("Duplicate desktop connection identifier");
            }
        }
    }

    public static DesktopComputer create(UUID id, DesktopPlatformKey platformKey, DesktopPlatformDefinition platform,
                                         Optional<UUID> ownerId) {
        return new DesktopComputer(id, ownerId, platformKey, Optional.of(platform),
                DesktopPlatformReferenceStatus.RESOLVED, List.of(), List.of(), List.of(), DesktopAssemblyState.DRAFT,
                DesktopReadinessState.NOT_ASSESSED);
    }

    public DesktopComponentAssignment assignment(DesktopSlotKey slot, int position) {
        return components.stream().filter(value -> value.slot().equals(slot) && value.position() == position).findFirst()
                .orElse(null);
    }

    public Optional<DesktopComponentAssignment> findComponent(UUID componentId) {
        return components.stream().filter(value -> value.instance().id().equals(componentId)).findFirst();
    }

    public DesktopComputer withComponents(List<DesktopComponentAssignment> value) {
        return new DesktopComputer(id, ownerId, platformKey, platform, platformStatus, value, connections, powerConnections,
                assemblyState, readinessState);
    }

    public DesktopComputer withConnections(List<HardwareConfigurationConnection> value,
                                           List<HardwarePowerConnection> powerValue) {
        return new DesktopComputer(id, ownerId, platformKey, platform, platformStatus, components, value, powerValue,
                assemblyState, readinessState);
    }

    public DesktopComputer withState(DesktopAssemblyState assembly, DesktopReadinessState readiness) {
        return new DesktopComputer(id, ownerId, platformKey, platform, platformStatus, components, connections,
                powerConnections, assembly, readiness);
    }

    public DesktopComputer withPlatform(DesktopPlatformDefinition value, DesktopPlatformReferenceStatus status) {
        return new DesktopComputer(id, ownerId, platformKey, Optional.ofNullable(value), status, components, connections,
                powerConnections, assemblyState, readinessState);
    }
}
