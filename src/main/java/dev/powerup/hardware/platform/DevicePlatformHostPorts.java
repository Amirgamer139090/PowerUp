package dev.powerup.hardware.platform;

import dev.powerup.hardware.HardwarePortProfile;
import dev.powerup.hardware.desktop.DesktopComponentAssignment;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.peripheral.DesktopHostPorts;
import dev.powerup.hardware.peripheral.HostCapabilities;
import dev.powerup.hardware.peripheral.HostEndpoint;
import dev.powerup.hardware.peripheral.HostPort;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class DevicePlatformHostPorts {
    private DevicePlatformHostPorts() {
    }

    public static List<HostPort> fromPlatform(DesktopComputer desktop) {
        return fromPlatform(desktop, Map.of());
    }

    public static List<HostPort> fromPlatform(DesktopComputer desktop, Map<UUID, HostCapabilities> explicitCapabilities) {
        return select(desktop, explicitCapabilities, false);
    }

    public static List<HostPort> internalPorts(DesktopComputer desktop) {
        return select(desktop, Map.of(), true);
    }

    public static Optional<HostPort> find(DesktopComputer desktop, HostEndpoint endpoint) {
        return fromPlatform(desktop).stream().filter(port -> port.endpoint().equals(endpoint)).findFirst();
    }

    public static Optional<PlatformPortDefinition> pinDefinition(DesktopComputer desktop, DevicePinKey pin) {
        if (desktop.platform().isEmpty()) {
            return Optional.empty();
        }
        return desktop.platform().orElseThrow().devicePorts().stream()
                .filter(port -> port.pin().equals(Optional.of(pin))).findFirst();
    }

    private static List<HostPort> select(DesktopComputer desktop, Map<UUID, HostCapabilities> explicitCapabilities,
                                         boolean internal) {
        Objects.requireNonNull(desktop, "desktop");
        Objects.requireNonNull(explicitCapabilities, "explicitCapabilities");
        if (desktop.platform().isEmpty() || desktop.platform().orElseThrow().family() == PlatformFamily.DESKTOP) {
            return internal ? List.of() : DesktopHostPorts.fromDesktop(desktop, explicitCapabilities);
        }
        DesktopPlatformDefinitionAccess platform = new DesktopPlatformDefinitionAccess(desktop);
        Map<HostEndpoint, HostCapabilities> inferred = new HashMap<>();
        for (HostPort port : DesktopHostPorts.fromDesktop(desktop, explicitCapabilities)) {
            inferred.put(port.endpoint(), port.capabilities());
        }
        List<HostPort> result = new ArrayList<>();
        Set<HostEndpoint> endpoints = new HashSet<>();
        for (PlatformPortDefinition definition : platform.definition.devicePorts()) {
            if (internal ? definition.scope() == PlatformPortDefinition.PortScope.EXTERNAL
                    : definition.scope() != PlatformPortDefinition.PortScope.EXTERNAL) {
                continue;
            }
            DesktopComponentAssignment assignment = platform.assignment(definition.slot(), definition.position());
            if (assignment == null || assignment.instance().model().isEmpty()) {
                continue;
            }
            if (assignment.component().ports().stream().noneMatch(port -> port.id().equals(definition.profile().id()))) {
                continue;
            }
            HostEndpoint endpoint = new HostEndpoint(desktop.id(), assignment.instance().id(), definition.profile().id());
            if (!endpoints.add(endpoint)) {
                throw new DevicePlatformException("DUPLICATE_HOST_ENDPOINT", "The platform derives a duplicate host endpoint");
            }
            HostCapabilities capabilities = explicitCapabilities.getOrDefault(assignment.instance().id(),
                    inferred.getOrDefault(endpoint, HostCapabilities.unknown()));
            HardwarePortProfile profile = new HardwarePortProfile(definition.profile().id(), definition.profile().specification(),
                    definition.profile().lanes(), definition.profile().requiredLanes(), Set.of());
            result.add(new HostPort(endpoint, profile, capabilities, definition.capacity(), definition.exclusive()));
        }
        result.sort(java.util.Comparator.comparing((HostPort port) -> port.endpoint().componentInstanceId().toString())
                .thenComparing(port -> port.endpoint().portId()));
        return List.copyOf(result);
    }

    private static final class DesktopPlatformDefinitionAccess {
        private final dev.powerup.hardware.desktop.DesktopPlatformDefinition definition;
        private final DesktopComputer desktop;

        private DesktopPlatformDefinitionAccess(DesktopComputer desktop) {
            this.desktop = desktop;
            this.definition = desktop.platform().orElseThrow();
        }

        private DesktopComponentAssignment assignment(dev.powerup.hardware.desktop.DesktopSlotKey slot, int position) {
            return desktop.components().stream().filter(assignment -> assignment.slot().equals(slot)
                    && assignment.position() == position).findFirst().orElse(null);
        }
    }
}
