package dev.powerup.hardware.platform;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record DevicePlatformMetadata(PlatformFamily family,
                                     List<IntegratedComponentDefinition> integratedComponents,
                                     List<PlatformPortDefinition> ports,
                                     List<DevicePinDefinition> pins,
                                     PlatformPowerSpec power,
                                     PlatformThermalSpec thermal,
                                     Set<PlatformCapability> capabilities) {
    public static final int MAX_INTEGRATED_COMPONENTS = 32;
    public static final int MAX_PORTS = 64;
    public static final int MAX_PINS = 256;

    public DevicePlatformMetadata {
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(integratedComponents, "integratedComponents");
        Objects.requireNonNull(ports, "ports");
        Objects.requireNonNull(pins, "pins");
        Objects.requireNonNull(power, "power");
        Objects.requireNonNull(thermal, "thermal");
        Objects.requireNonNull(capabilities, "capabilities");
        if (integratedComponents.size() > MAX_INTEGRATED_COMPONENTS || ports.size() > MAX_PORTS
                || pins.size() > MAX_PINS) {
            throw new IllegalArgumentException("Device platform metadata exceeds its bounds");
        }
        List<IntegratedComponentDefinition> integrated = new ArrayList<>(integratedComponents);
        integrated.sort(Comparator.comparing((IntegratedComponentDefinition value) -> value.slot().id())
                .thenComparingInt(IntegratedComponentDefinition::position)
                .thenComparing(value -> value.modelKey().modelId()));
        Set<String> integratedPositions = new HashSet<>();
        for (IntegratedComponentDefinition component : integrated) {
            if (!integratedPositions.add(component.slot().id() + ":" + component.position())) {
                throw new IllegalArgumentException("Duplicate integrated component position");
            }
        }
        List<PlatformPortDefinition> sortedPorts = new ArrayList<>(ports);
        sortedPorts.sort(Comparator.comparing((PlatformPortDefinition value) -> value.slot().id())
                .thenComparingInt(PlatformPortDefinition::position)
                .thenComparing(value -> value.profile().id()));
        Set<String> portIds = new HashSet<>();
        for (PlatformPortDefinition port : sortedPorts) {
            if (!portIds.add(port.slot().id() + ":" + port.position() + ":" + port.profile().id())) {
                throw new IllegalArgumentException("Duplicate platform port identifier");
            }
        }
        List<DevicePinDefinition> sortedPins = new ArrayList<>(pins);
        sortedPins.sort(Comparator.comparing(pin -> pin.key().id()));
        Set<DevicePinKey> pinKeys = new HashSet<>();
        for (DevicePinDefinition pin : sortedPins) {
            if (!pinKeys.add(pin.key())) {
                throw new IllegalArgumentException("Duplicate device pin identifier");
            }
        }
        for (PlatformPortDefinition port : sortedPorts) {
            if (port.pin().isPresent() && !pinKeys.contains(port.pin().orElseThrow())) {
                throw new IllegalArgumentException("Platform port references an unknown pin");
            }
        }
        integratedComponents = List.copyOf(integrated);
        ports = List.copyOf(sortedPorts);
        pins = List.copyOf(sortedPins);
        capabilities = DevicePlatformSupport.enumSet(capabilities);
    }

    public static DevicePlatformMetadata unknown(PlatformFamily family) {
        return new DevicePlatformMetadata(family, List.of(), List.of(), List.of(), PlatformPowerSpec.unknown(),
                PlatformThermalSpec.unknown(), Set.of());
    }
}
