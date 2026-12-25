package dev.powerup.hardware.peripheral;

import dev.powerup.hardware.HardwareCompatibilityDiagnostic;
import dev.powerup.hardware.HardwareCompatibilityDimension;
import dev.powerup.hardware.HardwareCompatibilityStatus;
import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareElectricalSpec;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelReferenceStatus;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.HardwarePortProfile;
import dev.powerup.hardware.HardwareProtocolCompatibility;
import dev.powerup.hardware.desktop.DesktopComponentAssignment;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.platform.DevicePlatformHostPorts;
import dev.powerup.hardware.platform.PlatformFamily;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;

public final class PeripheralConnectionService {
    private final HardwareModelRegistry registry;

    public PeripheralConnectionService(HardwareModelRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    public HardwareModelRegistry registry() {
        return registry;
    }

    public PeripheralConnectionState register(PeripheralConnectionState state, HardwareComponentInstance instance) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(instance, "instance");
        Optional<HardwareComponentInstance> existing = state.peripheral(instance.id());
        if (existing.isPresent()) {
            if (!existing.orElseThrow().equals(instance)) {
                throw new PeripheralException("DUPLICATE_PERIPHERAL_IDENTITY",
                        "A different peripheral instance already uses this identity");
            }
            return state;
        }
        List<HardwareComponentInstance> peripherals = new ArrayList<>(state.peripherals());
        peripherals.add(instance);
        return state.withPeripherals(peripherals);
    }

    public PeripheralConnectionState unregister(PeripheralConnectionState state, UUID peripheralInstanceId) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(peripheralInstanceId, "peripheralInstanceId");
        if (state.peripheral(peripheralInstanceId).isEmpty()) {
            throw new PeripheralException("PERIPHERAL_NOT_REGISTERED", "The peripheral is not registered");
        }
        List<HardwareComponentInstance> peripherals = state.peripherals().stream()
                .filter(instance -> !instance.id().equals(peripheralInstanceId)).toList();
        List<PeripheralConnection> connections = state.connections().stream()
                .filter(connection -> !connection.peripheral().peripheralInstanceId().equals(peripheralInstanceId)).toList();
        return new PeripheralConnectionState(peripherals, connections);
    }

    public List<HostPort> hostPorts(DesktopComputer desktop) {
        return DevicePlatformHostPorts.fromPlatform(desktop);
    }

    public List<HostPort> hostPorts(DesktopComputer desktop, Map<UUID, HostCapabilities> capabilities) {
        return DevicePlatformHostPorts.fromPlatform(desktop, capabilities);
    }

    public List<PeripheralEndpoint> endpoints(PeripheralConnectionState state, UUID peripheralInstanceId) {
        Objects.requireNonNull(state, "state");
        HardwareComponentInstance instance = state.peripheral(peripheralInstanceId)
                .orElseThrow(() -> new PeripheralException("PERIPHERAL_NOT_REGISTERED", "The peripheral is not registered"));
        return PeripheralPorts.endpoints(instance);
    }

    public PeripheralConnectionEvaluation evaluate(PeripheralConnectionState state, DesktopComputer desktop,
                                                    UUID peripheralInstanceId, HostEndpoint host) {
        return evaluate(state, desktop, peripheralInstanceId, host, PeripheralConnectionKind.WIRED, Map.of(),
                OptionalDouble.empty());
    }

    public PeripheralConnectionEvaluation evaluate(PeripheralConnectionState state, DesktopComputer desktop,
                                                    UUID peripheralInstanceId, HostEndpoint host,
                                                    PeripheralConnectionKind kind) {
        return evaluate(state, desktop, peripheralInstanceId, host, kind, Map.of(), OptionalDouble.empty());
    }

    public PeripheralConnectionEvaluation evaluate(PeripheralConnectionState state, DesktopComputer desktop,
                                                    UUID peripheralInstanceId, HostEndpoint host,
                                                    PeripheralConnectionKind kind, Map<UUID, HostCapabilities> capabilities,
                                                    OptionalDouble availablePowerWatts) {
        Objects.requireNonNull(state, "state");
        HardwareComponentInstance instance = state.peripheral(peripheralInstanceId).orElse(null);
        PeripheralEndpoint peripheral = instance == null ? new PeripheralEndpoint(peripheralInstanceId, "unknown")
                : PeripheralPorts.endpoints(instance).stream().findFirst()
                .orElse(new PeripheralEndpoint(peripheralInstanceId, "unknown"));
        return evaluateInternal(state, desktop, peripheral, host, kind, capabilities, availablePowerWatts);
    }

    public PeripheralConnectionEvaluation evaluate(PeripheralConnectionState state, DesktopComputer desktop,
                                                    PeripheralEndpoint peripheral, HostEndpoint host,
                                                    PeripheralConnectionKind kind) {
        return evaluateInternal(state, desktop, peripheral, host, kind, Map.of(), OptionalDouble.empty());
    }

    public PeripheralConnectionEvaluation evaluate(PeripheralConnectionState state, DesktopComputer desktop,
                                                    PeripheralEndpoint peripheral, HostEndpoint host,
                                                    PeripheralConnectionKind kind, Map<UUID, HostCapabilities> capabilities,
                                                    OptionalDouble availablePowerWatts) {
        return evaluateInternal(state, desktop, peripheral, host, kind, capabilities, availablePowerWatts);
    }

    public PeripheralConnectionState connect(PeripheralConnectionState state, DesktopComputer desktop, String connectionId,
                                              UUID peripheralInstanceId, HostEndpoint host,
                                              PeripheralConnectionKind kind) {
        return connect(state, desktop, connectionId, peripheralInstanceId, host, kind, Map.of(), OptionalDouble.empty());
    }

    public PeripheralConnectionState connect(PeripheralConnectionState state, DesktopComputer desktop, String connectionId,
                                              UUID peripheralInstanceId, HostEndpoint host,
                                              PeripheralConnectionKind kind, Map<UUID, HostCapabilities> capabilities,
                                              OptionalDouble availablePowerWatts) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(desktop, "desktop");
        HardwareComponentInstance instance = state.peripheral(peripheralInstanceId)
                .orElseThrow(() -> new PeripheralException("PERIPHERAL_NOT_REGISTERED", "The peripheral is not registered"));
        if (!state.connections(peripheralInstanceId).isEmpty()) {
            throw new PeripheralException("DUPLICATE_PERIPHERAL_CONNECTION",
                    "The peripheral already has an exclusive host connection");
        }
        List<PeripheralEndpoint> endpoints = PeripheralPorts.endpoints(instance);
        if (endpoints.isEmpty()) {
            throw new PeripheralException("PERIPHERAL_PORT_UNKNOWN", "The peripheral has no resolvable ports");
        }
        PeripheralEndpoint peripheral = endpoints.stream().findFirst().orElseThrow();
        return connect(state, desktop, connectionId, peripheral, host, kind, capabilities, availablePowerWatts);
    }

    public PeripheralConnectionState connect(PeripheralConnectionState state, DesktopComputer desktop, String connectionId,
                                              PeripheralEndpoint peripheral, HostEndpoint host,
                                              PeripheralConnectionKind kind) {
        return connect(state, desktop, connectionId, peripheral, host, kind, Map.of(), OptionalDouble.empty());
    }

    public PeripheralConnectionState connect(PeripheralConnectionState state, DesktopComputer desktop, String connectionId,
                                              PeripheralEndpoint peripheral, HostEndpoint host,
                                              PeripheralConnectionKind kind, Map<UUID, HostCapabilities> capabilities,
                                              OptionalDouble availablePowerWatts) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(desktop, "desktop");
        Objects.requireNonNull(connectionId, "connectionId");
        if (state.connection(connectionId).isPresent()) {
            throw new PeripheralException("DUPLICATE_CONNECTION_IDENTIFIER", "The connection identifier is already used");
        }
        if (state.connections().stream().anyMatch(connection -> connection.peripheral().equals(peripheral))) {
            throw new PeripheralException("DUPLICATE_PERIPHERAL_ENDPOINT", "The peripheral endpoint is already connected");
        }
        if (state.connections(peripheral.peripheralInstanceId()).size() > 0) {
            throw new PeripheralException("DUPLICATE_PERIPHERAL_CONNECTION",
                    "The peripheral already has an exclusive host connection");
        }
        HardwareComponentInstance registered = state.peripheral(peripheral.peripheralInstanceId())
                .orElseThrow(() -> new PeripheralException("PERIPHERAL_NOT_REGISTERED", "The peripheral is not registered"));
        if (registered.referenceStatus() != HardwareModelReferenceStatus.RESOLVED || registered.model().isEmpty()) {
            throw new PeripheralException("PERIPHERAL_MODEL_UNRESOLVED", "The peripheral model is not resolved");
        }
        if (!registered.isOperational()) {
            throw new PeripheralException("PERIPHERAL_NOT_OPERATIONAL", "The peripheral is not operational");
        }
        if (PeripheralPorts.port(registered.model().orElseThrow(), peripheral.portId()).isEmpty()) {
            throw new PeripheralException("PERIPHERAL_PORT_UNKNOWN", "The peripheral port is not resolvable");
        }
        PeripheralConnectionEvaluation evaluation = evaluateInternal(state, desktop, peripheral, host, kind, capabilities,
                availablePowerWatts);
        requireCommitted(evaluation);
        PeripheralConnection connection = new PeripheralConnection(connectionId, peripheral, host, kind);
        PeripheralConnectionState candidate = state.withConnections(streamConcat(state.connections(), connection));
        validateTopology(candidate, desktop, capabilities);
        return candidate;
    }

    public PeripheralConnectionState replace(PeripheralConnectionState state, DesktopComputer desktop, String connectionId,
                                              PeripheralEndpoint peripheral, HostEndpoint host,
                                              PeripheralConnectionKind kind) {
        return replace(state, desktop, connectionId, peripheral, host, kind, Map.of(), OptionalDouble.empty());
    }

    public PeripheralConnectionState replace(PeripheralConnectionState state, DesktopComputer desktop, String connectionId,
                                              PeripheralEndpoint peripheral, HostEndpoint host,
                                              PeripheralConnectionKind kind, Map<UUID, HostCapabilities> capabilities,
                                              OptionalDouble availablePowerWatts) {
        Objects.requireNonNull(state, "state");
        PeripheralConnection previous = state.connection(connectionId)
                .orElseThrow(() -> new PeripheralException("CONNECTION_NOT_FOUND", "The connection does not exist"));
        PeripheralConnectionState withoutPrevious = state.withConnections(state.connections().stream()
                .filter(connection -> !connection.id().equals(connectionId)).toList());
        return connect(withoutPrevious, desktop, previous.id(), peripheral, host, kind, capabilities, availablePowerWatts);
    }

    public PeripheralConnectionState disconnect(PeripheralConnectionState state, String connectionId) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(connectionId, "connectionId");
        if (state.connection(connectionId).isEmpty()) {
            throw new PeripheralException("CONNECTION_NOT_FOUND", "The connection does not exist");
        }
        return state.withConnections(state.connections().stream().filter(connection -> !connection.id().equals(connectionId))
                .toList());
    }

    public PeripheralConnectionStatus status(PeripheralConnectionState state, DesktopComputer desktop,
                                              UUID peripheralInstanceId) {
        Objects.requireNonNull(state, "state");
        PeripheralConnection connection = state.connections(peripheralInstanceId).stream().findFirst().orElse(null);
        if (connection == null) {
            return PeripheralConnectionStatus.DISCONNECTED;
        }
        PeripheralConnectionEvaluation evaluation = evaluateInternal(state, desktop, connection.peripheral(), connection.host(),
                connection.kind(), Map.of(), OptionalDouble.empty());
        return switch (evaluation.status()) {
            case COMPATIBLE -> PeripheralConnectionStatus.CONNECTED;
            case COMPATIBLE_WITH_LIMITATIONS -> PeripheralConnectionStatus.CONNECTED_WITH_LIMITATIONS;
            default -> evaluation.status();
        };
    }

    public boolean isConnected(PeripheralConnectionState state, UUID peripheralInstanceId) {
        return !state.connections(peripheralInstanceId).isEmpty();
    }

    public void requireOwner(PeripheralConnectionState state, DesktopComputer desktop, UUID caller) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(desktop, "desktop");
        Objects.requireNonNull(caller, "caller");
        if (desktop.ownerId().isEmpty() || !desktop.ownerId().orElseThrow().equals(caller)) {
            throw new PeripheralException("OWNERSHIP_REQUIRED", "The caller does not own this desktop computer");
        }
        for (PeripheralConnection connection : state.connections()) {
            if (!connection.host().desktopId().equals(desktop.id())) {
                continue;
            }
            HardwareComponentInstance peripheral = state.peripheral(connection.peripheral().peripheralInstanceId())
                    .orElse(null);
            if (peripheral != null && peripheral.owner().isPresent()
                    && !peripheral.owner().orElseThrow().equals(caller)) {
                throw new PeripheralException("PERIPHERAL_OWNERSHIP_MISMATCH",
                        "A connected peripheral belongs to a different player");
            }
        }
    }

    private PeripheralConnectionEvaluation evaluateInternal(PeripheralConnectionState state, DesktopComputer desktop,
                                                             PeripheralEndpoint peripheralEndpoint, HostEndpoint hostEndpoint,
                                                             PeripheralConnectionKind kind,
                                                             Map<UUID, HostCapabilities> explicitCapabilities,
                                                             OptionalDouble availablePowerOverride) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(desktop, "desktop");
        Objects.requireNonNull(peripheralEndpoint, "peripheral");
        Objects.requireNonNull(hostEndpoint, "host");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(explicitCapabilities, "capabilities");
        Objects.requireNonNull(availablePowerOverride, "availablePowerWatts");
        Evaluation evaluation = new Evaluation();
        HardwareComponentInstance peripheral = state.peripheral(peripheralEndpoint.peripheralInstanceId()).orElse(null);
        HardwareComponentInstance host = hostComponent(desktop, hostEndpoint);
        if (peripheral == null) {
            evaluation.unknown(HardwareCompatibilityDimension.CONFIGURATION, "PERIPHERAL_NOT_REGISTERED",
                    "The peripheral instance is not registered", null, host, List.of());
            return evaluation.result();
        }
        if (peripheral.referenceStatus() != HardwareModelReferenceStatus.RESOLVED || peripheral.model().isEmpty()) {
            evaluation.unknown(HardwareCompatibilityDimension.CONFIGURATION, "PERIPHERAL_MODEL_UNRESOLVED",
                    "The peripheral model cannot be resolved", peripheral, host, List.of());
            return evaluation.result();
        }
        HardwareModel peripheralModel = peripheral.model().orElseThrow();
        if (peripheralModel.category() != dev.powerup.hardware.HardwareCategory.PERIPHERAL) {
            evaluation.incompatible(HardwareCompatibilityDimension.CONFIGURATION, "NOT_A_PERIPHERAL",
                    "The component is not a peripheral model", peripheral, host, List.of());
            return evaluation.result();
        }
        if (!peripheral.isOperational()) {
            evaluation.operationalBlocked(HardwareCompatibilityDimension.CONFIGURATION, "PERIPHERAL_NOT_OPERATIONAL",
                    "The peripheral has no remaining condition", peripheral, host, List.of());
        }
        if (hostEndpoint.desktopId().equals(desktop.id()) && host == null) {
            evaluation.hostUnavailable(HardwareCompatibilityDimension.CONFIGURATION, "HOST_COMPONENT_UNKNOWN",
                    "The host component is not installed on this desktop", peripheral, null, List.of());
            return evaluation.result();
        }
        if (!hostEndpoint.desktopId().equals(desktop.id())) {
            evaluation.hostUnavailable(HardwareCompatibilityDimension.CONFIGURATION, "HOST_DESKTOP_MISMATCH",
                    "The host endpoint belongs to a different desktop", peripheral, host, List.of());
            return evaluation.result();
        }
        HostPort hostPort = DevicePlatformHostPorts.fromPlatform(desktop, explicitCapabilities).stream()
                .filter(port -> port.endpoint().equals(hostEndpoint)).findFirst().orElse(null);
        if (hostPort == null) {
            evaluation.hostUnavailable(HardwareCompatibilityDimension.CONFIGURATION, "HOST_CAPABILITY_UNAVAILABLE",
                    "The desktop does not expose the requested host port", peripheral, host, List.of());
            return evaluation.result();
        }
        if (host != null && (host.referenceStatus() != HardwareModelReferenceStatus.RESOLVED || host.model().isEmpty())) {
            evaluation.unknown(HardwareCompatibilityDimension.CONFIGURATION, "HOST_MODEL_UNRESOLVED",
                    "The host component model cannot be resolved", peripheral, host, List.of());
            return evaluation.result();
        }
        HardwarePortProfile peripheralPort = PeripheralPorts.port(peripheralModel, peripheralEndpoint.portId()).orElse(null);
        if (peripheralPort == null) {
            evaluation.unknown(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "PERIPHERAL_PORT_UNKNOWN",
                    "The peripheral port cannot be resolved", peripheral, host, List.of());
            return evaluation.result();
        }
        HardwareInterfaceSpec peripheralInterface = peripheralPort.specification();
        HardwareInterfaceSpec hostInterface = hostPort.profile().specification();
        evaluateConnectionKind(evaluation, peripheralInterface, hostInterface, kind, peripheral, host);
        evaluateConnector(evaluation, peripheralInterface, hostInterface, peripheral, host);
        evaluateProtocol(evaluation, peripheralInterface, hostInterface, peripheral, host);
        evaluateDirection(evaluation, peripheralInterface, hostInterface, peripheral, host);
        evaluateCapabilities(evaluation, hostPort, peripheralInterface, hostInterface, peripheral, host);
        evaluateBandwidth(evaluation, peripheralInterface, hostInterface, peripheral, host);
        evaluateLanes(evaluation, hostPort, peripheral, host);
        evaluateDisplay(evaluation, peripheralModel, hostInterface, hostPort.capabilities(), peripheral, host);
        evaluateAudio(evaluation, peripheralModel, hostInterface, hostPort.capabilities(), peripheral, host);
        evaluateWebcam(evaluation, peripheralModel, hostInterface, hostPort.capabilities(), peripheral, host);
        evaluatePower(evaluation, peripheralModel, peripheralInterface, hostInterface, peripheral, host,
                availablePowerOverride.isPresent() ? availablePowerOverride : availablePowerWatts(desktop));
        return evaluation.result();
    }

    private static HardwareComponentInstance hostComponent(DesktopComputer desktop, HostEndpoint endpoint) {
        if (!endpoint.desktopId().equals(desktop.id())) {
            return null;
        }
        return desktop.components().stream().filter(assignment -> assignment.instance().id().equals(endpoint.componentInstanceId()))
                .map(DesktopComponentAssignment::instance).findFirst().orElse(null);
    }

    private static void evaluateConnectionKind(Evaluation evaluation, HardwareInterfaceSpec peripheral,
                                                HardwareInterfaceSpec host, PeripheralConnectionKind kind,
                                                HardwareComponentInstance peripheralInstance, HardwareComponentInstance hostInstance) {
        boolean wireless = isWireless(peripheral) || isWireless(host);
        PeripheralConnectionKind actual = wireless ? PeripheralConnectionKind.WIRELESS : PeripheralConnectionKind.WIRED;
        if (actual != kind || isWireless(peripheral) != isWireless(host)) {
            evaluation.incompatible(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "CONNECTION_KIND_MISMATCH",
                    "The requested wired or wireless connection does not match the interfaces", peripheralInstance,
                    hostInstance, List.of());
        }
    }

    private static void evaluateConnector(Evaluation evaluation, HardwareInterfaceSpec peripheral,
                                          HardwareInterfaceSpec host, HardwareComponentInstance peripheralInstance,
                                          HardwareComponentInstance hostInstance) {
        if (isWireless(peripheral) || isWireless(host)) {
            if (!isWireless(peripheral) || !isWireless(host)
                    || peripheral.connectorType() != HardwareInterfaceSpec.ConnectorType.WIRELESS
                    || host.connectorType() != HardwareInterfaceSpec.ConnectorType.WIRELESS) {
                evaluation.incompatible(HardwareCompatibilityDimension.PHYSICAL, "WIRELESS_CONNECTOR_MISMATCH",
                        "Wireless associations require wireless interfaces on both endpoints", peripheralInstance, hostInstance,
                        List.of());
            }
            return;
        }
        if (peripheral.connectorType() == HardwareInterfaceSpec.ConnectorType.NONE
                || host.connectorType() == HardwareInterfaceSpec.ConnectorType.NONE) {
            evaluation.unknown(HardwareCompatibilityDimension.PHYSICAL, "CONNECTOR_METADATA_UNKNOWN",
                    "A connector is not declared", peripheralInstance, hostInstance, List.of());
        } else if (peripheral.connectorType() != host.connectorType()) {
            evaluation.incompatible(HardwareCompatibilityDimension.PHYSICAL, "CONNECTOR_MISMATCH",
                    "The physical connectors do not match", peripheralInstance, hostInstance, List.of(
                            HardwareCompatibilityDiagnostic.Value.text("peripheralConnector", peripheral.connectorType().name()),
                            HardwareCompatibilityDiagnostic.Value.text("hostConnector", host.connectorType().name())));
        }
        if (peripheral.type() == HardwareInterfaceSpec.Type.NONE || host.type() == HardwareInterfaceSpec.Type.NONE) {
            evaluation.unknown(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "INTERFACE_TYPE_UNKNOWN",
                    "An interface type is not declared", peripheralInstance, hostInstance, List.of());
        } else if (peripheral.type() != host.type()) {
            evaluation.incompatible(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "INTERFACE_TYPE_MISMATCH",
                    "The interface types do not match", peripheralInstance, hostInstance, List.of());
        }
    }

    private static void evaluateProtocol(Evaluation evaluation, HardwareInterfaceSpec peripheral,
                                         HardwareInterfaceSpec host, HardwareComponentInstance peripheralInstance,
                                         HardwareComponentInstance hostInstance) {
        if (peripheral.protocol() == HardwareInterfaceSpec.Protocol.NONE
                || host.protocol() == HardwareInterfaceSpec.Protocol.NONE
                || peripheral.type() == HardwareInterfaceSpec.Type.NONE
                || host.type() == HardwareInterfaceSpec.Type.NONE) {
            evaluation.unknown(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "PROTOCOL_METADATA_UNKNOWN",
                    "A protocol or interface type is not declared", peripheralInstance, hostInstance, List.of());
            return;
        }
        Optional<HardwareProtocolCompatibility.Mode> mode = HardwareProtocolCompatibility.negotiate(peripheral, host);
        if (mode.isEmpty()) {
            evaluation.incompatible(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "PROTOCOL_MISMATCH",
                    "The interface protocols cannot negotiate", peripheralInstance, hostInstance, List.of(
                            HardwareCompatibilityDiagnostic.Value.text("peripheralProtocol", peripheral.protocol().name()),
                            HardwareCompatibilityDiagnostic.Value.text("hostProtocol", host.protocol().name())));
        } else if (mode.orElseThrow().reduced()) {
            evaluation.limitation(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "PROTOCOL_GENERATION_REDUCED",
                    "The link negotiates a reduced protocol generation", peripheralInstance, hostInstance, List.of());
            evaluation.negotiated = mode;
        } else {
            evaluation.negotiated = mode;
        }
    }

    private static void evaluateDirection(Evaluation evaluation, HardwareInterfaceSpec peripheral,
                                          HardwareInterfaceSpec host, HardwareComponentInstance peripheralInstance,
                                          HardwareComponentInstance hostInstance) {
        HardwareInterfaceSpec.Direction first = peripheral.direction();
        HardwareInterfaceSpec.Direction second = host.direction();
        boolean compatible;
        if (first == HardwareInterfaceSpec.Direction.BIDIRECTIONAL || second == HardwareInterfaceSpec.Direction.BIDIRECTIONAL) {
            compatible = true;
        } else if (switch (peripheral.type()) {
            case DISPLAY, AUDIO, GPIO, UART, I2C, SPI, CAN, ADC, PWM -> true;
            default -> false;
        }) {
            compatible = first != second;
        } else {
            compatible = first == second;
        }
        if (!compatible) {
            evaluation.incompatible(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "DIRECTION_MISMATCH",
                    "The endpoint directions cannot carry the requested signal", peripheralInstance, hostInstance, List.of());
        }
    }

    private static void evaluateCapabilities(Evaluation evaluation, HostPort hostPort, HardwareInterfaceSpec peripheral,
                                             HardwareInterfaceSpec host, HardwareComponentInstance peripheralInstance,
                                             HardwareComponentInstance hostInstance) {
        HardwareInterfaceSpec.Capability required = requiredCapability(host.type());
        if (required != null) {
            if (peripheral.capabilities().isEmpty() || host.capabilities().isEmpty()) {
                evaluation.unknown(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "CAPABILITY_METADATA_UNKNOWN",
                        "Interface capability metadata is incomplete", peripheralInstance, hostInstance, List.of());
            } else if (!peripheral.capabilities().contains(required) || !host.capabilities().contains(required)) {
                evaluation.incompatible(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "CAPABILITY_MISSING",
                        "An endpoint does not provide the required interface capability", peripheralInstance, hostInstance,
                        List.of(HardwareCompatibilityDiagnostic.Value.text("requiredCapability", required.name())));
            }
        }
        for (HardwareInterfaceSpec.Capability capability : hostPort.profile().requiredCapabilities()) {
            if (host.capabilities().isEmpty() || peripheral.capabilities().isEmpty()) {
                evaluation.unknown(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "CAPABILITY_METADATA_UNKNOWN",
                        "Interface capability metadata is incomplete", peripheralInstance, hostInstance, List.of());
            } else if (!host.capabilities().contains(capability) || !peripheral.capabilities().contains(capability)) {
                evaluation.incompatible(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "HOST_CAPABILITY_MISSING",
                        "The host port requires a capability that an endpoint does not provide", peripheralInstance,
                        hostInstance, List.of(HardwareCompatibilityDiagnostic.Value.text("requiredCapability", capability.name())));
            }
        }
    }

    private static void evaluateBandwidth(Evaluation evaluation, HardwareInterfaceSpec peripheral,
                                          HardwareInterfaceSpec host, HardwareComponentInstance peripheralInstance,
                                          HardwareComponentInstance hostInstance) {
        if (peripheral.bandwidthMegabitsPerSecond().isEmpty() || host.bandwidthMegabitsPerSecond().isEmpty()) {
            evaluation.unknown(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "BANDWIDTH_UNKNOWN",
                    "Bandwidth is not declared by both endpoints", peripheralInstance, hostInstance, List.of());
            return;
        }
        BigDecimal first = BigDecimal.valueOf(peripheral.bandwidthMegabitsPerSecond().getAsDouble());
        BigDecimal second = BigDecimal.valueOf(host.bandwidthMegabitsPerSecond().getAsDouble());
        evaluation.bandwidth = OptionalDouble.of(first.min(second).doubleValue());
    }

    private static void evaluateLanes(Evaluation evaluation, HostPort hostPort,
                                      HardwareComponentInstance peripheralInstance, HardwareComponentInstance hostInstance) {
        if (hostPort.profile().requiredLanes().isEmpty()) {
            return;
        }
        int required = hostPort.profile().requiredLanes().getAsInt();
        if (hostPort.profile().lanes().isEmpty()) {
            evaluation.unknown(HardwareCompatibilityDimension.PHYSICAL, "LANE_METADATA_UNKNOWN",
                    "The host lane count is not declared", peripheralInstance, hostInstance, List.of());
        } else if (hostPort.profile().lanes().getAsInt() < required) {
            evaluation.incompatible(HardwareCompatibilityDimension.PHYSICAL, "LANE_COUNT_INSUFFICIENT",
                    "The host port has fewer lanes than required", peripheralInstance, hostInstance, List.of(
                            HardwareCompatibilityDiagnostic.Value.number("required", required, "lanes"),
                            HardwareCompatibilityDiagnostic.Value.number("available", hostPort.profile().lanes().getAsInt(), "lanes")));
        }
    }

    private static void evaluateDisplay(Evaluation evaluation, HardwareModel peripheralModel,
                                        HardwareInterfaceSpec hostInterface, HostCapabilities capabilities,
                                        HardwareComponentInstance peripheralInstance, HardwareComponentInstance hostInstance) {
        if (!(peripheralModel.performance() instanceof PeripheralPerformance performance)
                || !(performance.specification() instanceof DisplaySpecification display)) {
            if (hostInterface.type() == HardwareInterfaceSpec.Type.DISPLAY) {
                evaluation.incompatible(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "DISPLAY_DEVICE_REQUIRED",
                        "A display output requires a display peripheral", peripheralInstance, hostInstance, List.of());
            }
            return;
        }
        if (hostInterface.type() != HardwareInterfaceSpec.Type.DISPLAY) {
            return;
        }
        if (capabilities.displayModes().isEmpty()) {
            evaluation.unknown(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "DISPLAY_CAPABILITY_UNKNOWN",
                    "The host display modes are not declared", peripheralInstance, hostInstance, List.of());
            return;
        }
        Set<DisplayMode> supported = capabilities.displayModes().orElseThrow();
        if (supported.isEmpty()) {
            evaluation.incompatible(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "DISPLAY_MODE_UNSUPPORTED",
                    "The host declares no display modes", peripheralInstance, hostInstance, List.of());
            return;
        }
        Optional<DisplayMode> nativeMode = display.nativeMode();
        if (nativeMode.isEmpty()) {
            evaluation.unknown(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "DISPLAY_MODE_UNKNOWN",
                    "The display native mode is not declared", peripheralInstance, hostInstance, List.of());
            return;
        }
        DisplayMode requested = nativeMode.orElseThrow();
        Optional<DisplayMode> match = supported.stream().filter(mode -> mode.widthPixels() == requested.widthPixels()
                && mode.heightPixels() == requested.heightPixels()).findFirst();
        if (match.isEmpty()) {
            evaluation.incompatible(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "DISPLAY_MODE_UNSUPPORTED",
                    "The host does not support the display native resolution", peripheralInstance, hostInstance, List.of());
        } else if (requested.refreshRateHertz().isPresent() && match.orElseThrow().refreshRateHertz().isPresent()
                && Double.compare(requested.refreshRateHertz().getAsDouble(), match.orElseThrow().refreshRateHertz().getAsDouble()) != 0) {
            evaluation.incompatible(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "DISPLAY_REFRESH_UNSUPPORTED",
                    "The host does not support the display native refresh rate", peripheralInstance, hostInstance, List.of());
        } else if (requested.refreshRateHertz().isEmpty() || match.orElseThrow().refreshRateHertz().isEmpty()) {
            evaluation.unknown(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "DISPLAY_REFRESH_UNKNOWN",
                    "A display refresh rate is not declared", peripheralInstance, hostInstance, List.of());
        }
    }

    private static void evaluateAudio(Evaluation evaluation, HardwareModel peripheralModel,
                                      HardwareInterfaceSpec hostInterface, HostCapabilities capabilities,
                                      HardwareComponentInstance peripheralInstance, HardwareComponentInstance hostInstance) {
        if (!(peripheralModel.performance() instanceof PeripheralPerformance performance)
                || !(performance.specification() instanceof AudioSpecification audio)) {
            if (hostInterface.type() == HardwareInterfaceSpec.Type.AUDIO) {
                evaluation.incompatible(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "AUDIO_DEVICE_REQUIRED",
                        "An audio port requires an audio peripheral", peripheralInstance, hostInstance, List.of());
            }
            return;
        }
        if (hostInterface.type() != HardwareInterfaceSpec.Type.AUDIO) {
            return;
        }
        if (capabilities.audioSampleRatesHertz().isEmpty() || capabilities.audioFormats().isEmpty()) {
            evaluation.unknown(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "AUDIO_CAPABILITY_UNKNOWN",
                    "The host audio capabilities are not declared", peripheralInstance, hostInstance, List.of());
            return;
        }
        Set<Integer> hostRates = capabilities.audioSampleRatesHertz().orElseThrow();
        if (hostRates.isEmpty() || java.util.Collections.disjoint(hostRates, audio.sampleRatesHertz())) {
            evaluation.incompatible(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "AUDIO_SAMPLE_RATE_UNSUPPORTED",
                    "The host and peripheral have no common audio sample rate", peripheralInstance, hostInstance, List.of());
        }
        Set<AudioFormat> hostFormats = capabilities.audioFormats().orElseThrow();
        if (hostFormats.isEmpty() || java.util.Collections.disjoint(hostFormats, audio.formats())) {
            evaluation.incompatible(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "AUDIO_FORMAT_UNSUPPORTED",
                    "The host and peripheral have no common audio format", peripheralInstance, hostInstance, List.of());
        }
    }

    private static void evaluateWebcam(Evaluation evaluation, HardwareModel peripheralModel,
                                       HardwareInterfaceSpec hostInterface, HostCapabilities capabilities,
                                       HardwareComponentInstance peripheralInstance, HardwareComponentInstance hostInstance) {
        if (!(peripheralModel.performance() instanceof PeripheralPerformance performance)
                || !(performance.specification() instanceof WebcamSpecification webcam)) {
            return;
        }
        if (hostInterface.type() != HardwareInterfaceSpec.Type.USB) {
            return;
        }
        if (capabilities.captureModes().isEmpty() || capabilities.captureFormats().isEmpty()) {
            evaluation.unknown(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "CAPTURE_CAPABILITY_UNKNOWN",
                    "The host capture modes or formats are not declared", peripheralInstance, hostInstance, List.of());
            return;
        }
        Set<WebcamFormat> hostFormats = capabilities.captureFormats().orElseThrow();
        if (hostFormats.isEmpty() || java.util.Collections.disjoint(hostFormats, webcam.formats())) {
            evaluation.incompatible(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "CAPTURE_FORMAT_UNSUPPORTED",
                    "The host and webcam have no common capture format", peripheralInstance, hostInstance, List.of());
        }
        if (webcam.frameRatesHertz().isEmpty()) {
            evaluation.unknown(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "CAPTURE_RATE_UNKNOWN",
                    "The webcam frame rates are not declared", peripheralInstance, hostInstance, List.of());
        }
        Set<DisplayMode> supported = capabilities.captureModes().orElseThrow();
        Optional<DisplayMode> nativeMode = webcam.nativeMode();
        if (nativeMode.isEmpty()) {
            evaluation.unknown(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "CAPTURE_MODE_UNKNOWN",
                    "The webcam native mode is not declared", peripheralInstance, hostInstance, List.of());
            return;
        }
        DisplayMode requested = nativeMode.orElseThrow();
        Optional<DisplayMode> match = supported.stream().filter(mode -> mode.widthPixels() == requested.widthPixels()
                && mode.heightPixels() == requested.heightPixels()).findFirst();
        if (match.isEmpty()) {
            evaluation.incompatible(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "CAPTURE_MODE_UNSUPPORTED",
                    "The host does not support the webcam native resolution", peripheralInstance, hostInstance, List.of());
        } else if (requested.refreshRateHertz().isEmpty() || match.orElseThrow().refreshRateHertz().isEmpty()) {
            evaluation.unknown(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "CAPTURE_RATE_UNKNOWN",
                    "A webcam or host frame rate is not declared", peripheralInstance, hostInstance, List.of());
        } else if (Double.compare(requested.refreshRateHertz().getAsDouble(), match.orElseThrow().refreshRateHertz()
                .getAsDouble()) != 0 || !webcam.frameRatesHertz().contains((int) requested.refreshRateHertz().getAsDouble())) {
            evaluation.incompatible(HardwareCompatibilityDimension.INTERFACE_PROTOCOL, "CAPTURE_RATE_UNSUPPORTED",
                    "The webcam frame rate is not supported", peripheralInstance, hostInstance, List.of());
        }
    }

    private static void evaluatePower(Evaluation evaluation, HardwareModel peripheralModel,
                                      HardwareInterfaceSpec peripheralInterface, HardwareInterfaceSpec hostInterface,
                                      HardwareComponentInstance peripheralInstance, HardwareComponentInstance hostInstance,
                                      OptionalDouble availablePower) {
        OptionalDouble demand = OptionalDouble.empty();
        if (peripheralModel.electrical().powerConsumptionWatts() > 0) {
            demand = OptionalDouble.of(peripheralModel.electrical().powerConsumptionWatts());
        } else if (peripheralModel.electrical().maximumPowerWatts().isPresent()
                && peripheralModel.electrical().maximumPowerWatts().getAsDouble() > 0) {
            demand = peripheralModel.electrical().maximumPowerWatts();
        }
        evaluation.powerDemand = demand;
        evaluation.availablePower = availablePower;
        if (demand.isEmpty()) {
            evaluation.unknown(HardwareCompatibilityDimension.ELECTRICAL, "POWER_REQUIREMENT_UNKNOWN",
                    "The peripheral power demand is not declared", peripheralInstance, hostInstance, List.of());
        } else if (availablePower.isEmpty()) {
            evaluation.unknown(HardwareCompatibilityDimension.ELECTRICAL, "POWER_AVAILABILITY_UNKNOWN",
                    "The host power capacity is not declared", peripheralInstance, hostInstance, List.of());
        } else if (BigDecimal.valueOf(demand.getAsDouble()).compareTo(BigDecimal.valueOf(availablePower.getAsDouble())) > 0) {
            evaluation.powerUnavailable(HardwareCompatibilityDimension.ELECTRICAL, "INSUFFICIENT_POWER_CAPACITY",
                    "The host power capacity is below the peripheral demand", peripheralInstance, hostInstance, List.of(
                            HardwareCompatibilityDiagnostic.Value.number("required", demand.getAsDouble(), "W"),
                            HardwareCompatibilityDiagnostic.Value.number("available", availablePower.getAsDouble(), "W")));
        }
        Set<HardwareElectricalSpec.PowerConnectorType> peripheralConnectors = powerConnectors(peripheralModel);
        Set<HardwareElectricalSpec.PowerConnectorType> hostConnectors = powerConnectors(hostInstance.model().orElse(null));
        boolean powerCapable = hostInterface.capabilities().contains(HardwareInterfaceSpec.Capability.POWER)
                && peripheralInterface.capabilities().contains(HardwareInterfaceSpec.Capability.POWER);
        if (powerCapable) {
            if (peripheralConnectors.isEmpty() || hostConnectors.isEmpty()) {
                evaluation.unknown(HardwareCompatibilityDimension.ELECTRICAL, "POWER_CONNECTOR_METADATA_UNKNOWN",
                        "A power connector is not declared", peripheralInstance, hostInstance, List.of());
            } else if (java.util.Collections.disjoint(peripheralConnectors, hostConnectors)) {
                evaluation.incompatible(HardwareCompatibilityDimension.ELECTRICAL, "POWER_CONNECTOR_MISMATCH",
                        "The power connectors do not match", peripheralInstance, hostInstance, List.of());
            }
        }
    }

    private static Set<HardwareElectricalSpec.PowerConnectorType> powerConnectors(HardwareModel model) {
        if (model == null) {
            return Set.of();
        }
        if (model.electrical().powerConnectors().isEmpty()) {
            return Set.of();
        }
        Set<HardwareElectricalSpec.PowerConnectorType> result = EnumSet.copyOf(model.electrical().powerConnectors());
        result.remove(HardwareElectricalSpec.PowerConnectorType.NONE);
        return result;
    }

    private static HardwareInterfaceSpec.Capability requiredCapability(HardwareInterfaceSpec.Type type) {
        return switch (type) {
            case DISPLAY -> HardwareInterfaceSpec.Capability.VIDEO;
            case AUDIO -> HardwareInterfaceSpec.Capability.AUDIO;
            case ETHERNET, WIRELESS -> HardwareInterfaceSpec.Capability.NETWORK;
            case USB, UART, I2C, SPI, CAN -> HardwareInterfaceSpec.Capability.DATA;
            case GPIO, ADC -> HardwareInterfaceSpec.Capability.DATA;
            case PWM -> HardwareInterfaceSpec.Capability.CONTROL;
            default -> null;
        };
    }

    private static boolean isWireless(HardwareInterfaceSpec specification) {
        return specification.type() == HardwareInterfaceSpec.Type.WIRELESS
                || specification.connectorType() == HardwareInterfaceSpec.ConnectorType.WIRELESS
                || specification.protocol() == HardwareInterfaceSpec.Protocol.WIFI
                || specification.protocol() == HardwareInterfaceSpec.Protocol.BLUETOOTH;
    }

    private static void requireCommitted(PeripheralConnectionEvaluation evaluation) {
        Set<String> unresolved = Set.of("PERIPHERAL_NOT_REGISTERED", "PERIPHERAL_MODEL_UNRESOLVED",
                "HOST_MODEL_UNRESOLVED", "PERIPHERAL_PORT_UNKNOWN", "HOST_COMPONENT_UNKNOWN", "HOST_DESKTOP_MISMATCH");
        boolean hasUnresolvedReference = evaluation.diagnostics().stream()
                .anyMatch(diagnostic -> unresolved.contains(diagnostic.code()));
        if (hasUnresolvedReference || evaluation.status() == PeripheralConnectionStatus.INCOMPATIBLE
                || evaluation.status() == PeripheralConnectionStatus.HOST_CAPABILITY_UNAVAILABLE
                || evaluation.status() == PeripheralConnectionStatus.POWER_UNAVAILABLE
                || evaluation.status() == PeripheralConnectionStatus.OPERATIONALLY_BLOCKED) {
            String code = evaluation.diagnostics().isEmpty() ? "INCOMPATIBLE_CONNECTION"
                    : evaluation.diagnostics().getFirst().code();
            throw new PeripheralException(code, "The peripheral connection was rejected: " + code);
        }
    }

    private static OptionalDouble availablePowerWatts(DesktopComputer desktop) {
        if (desktop.platform().isPresent()) {
            var platform = desktop.platform().orElseThrow();
            if ((platform.family() == PlatformFamily.MICROCONTROLLER || platform.family() == PlatformFamily.EMBEDDED)
                    && platform.power().maximumInputWatts().isPresent()) {
                return platform.power().maximumInputWatts();
            }
        }
        return DesktopHostPorts.availablePowerWatts(desktop);
    }

    private void validateTopology(PeripheralConnectionState state, DesktopComputer desktop,
                                  Map<UUID, HostCapabilities> capabilities) {
        Map<HostEndpoint, Integer> hostUse = new HashMap<>();
        List<HostPort> hostPorts = DevicePlatformHostPorts.fromPlatform(desktop, capabilities);
        BigDecimal totalDemand = BigDecimal.ZERO;
        boolean hasKnownDemand = false;
        for (DesktopComponentAssignment assignment : desktop.components()) {
            if (assignment.component().powerDemandWatts().isPresent()) {
                totalDemand = totalDemand.add(BigDecimal.valueOf(assignment.component().powerDemandWatts().getAsDouble()));
                hasKnownDemand = true;
            }
        }
        for (PeripheralConnection connection : state.connections()) {
            if (!connection.host().desktopId().equals(desktop.id())) {
                continue;
            }
            HostPort port = hostPorts.stream().filter(candidate -> candidate.endpoint().equals(connection.host()))
                    .findFirst().orElse(null);
            if (port == null) {
                throw new PeripheralException("HOST_CAPABILITY_UNAVAILABLE", "A connected host port no longer exists");
            }
            int count = hostUse.merge(connection.host(), 1, Integer::sum);
            if (count > port.capacity() || port.exclusive() && count > 1) {
                throw new PeripheralException("HOST_PORT_OVERCOMMITTED", "A host port exceeds its connection capacity");
            }
            PeripheralConnectionEvaluation existing = evaluateInternal(state, desktop, connection.peripheral(), connection.host(),
                    connection.kind(), capabilities, OptionalDouble.empty());
            if (existing.status() == PeripheralConnectionStatus.INCOMPATIBLE
                    || existing.status() == PeripheralConnectionStatus.HOST_CAPABILITY_UNAVAILABLE
                    || existing.status() == PeripheralConnectionStatus.POWER_UNAVAILABLE
                    || existing.status() == PeripheralConnectionStatus.OPERATIONALLY_BLOCKED) {
                throw new PeripheralException("INCOMPATIBLE_EXISTING_CONNECTION",
                        "The proposed topology contains an incompatible connection");
            }
            HardwareComponentInstance instance = state.peripheral(connection.peripheral().peripheralInstanceId()).orElse(null);
            if (instance != null && instance.model().isPresent()) {
                HardwareModel model = instance.model().orElseThrow();
                double demand = model.electrical().powerConsumptionWatts() > 0
                        ? model.electrical().powerConsumptionWatts()
                        : model.electrical().maximumPowerWatts().orElse(0);
                if (demand > 0) {
                    totalDemand = totalDemand.add(BigDecimal.valueOf(demand));
                    hasKnownDemand = true;
                }
            }
        }
        OptionalDouble available = availablePowerWatts(desktop);
        if (available.isPresent() && hasKnownDemand
                && totalDemand.compareTo(BigDecimal.valueOf(available.getAsDouble())) > 0) {
            throw new PeripheralException("INSUFFICIENT_TOTAL_POWER",
                    "The desktop and connected peripherals exceed the available power capacity");
        }
    }

    private static List<PeripheralConnection> streamConcat(List<PeripheralConnection> values, PeripheralConnection value) {
        List<PeripheralConnection> result = new ArrayList<>(values);
        result.add(value);
        return result;
    }

    private static final class Evaluation {
        private HardwareCompatibilityStatus compatibility = HardwareCompatibilityStatus.COMPATIBLE;
        private final List<HardwareCompatibilityDiagnostic> diagnostics = new ArrayList<>();
        private Optional<HardwareProtocolCompatibility.Mode> negotiated = Optional.empty();
        private OptionalDouble bandwidth = OptionalDouble.empty();
        private OptionalDouble powerDemand = OptionalDouble.empty();
        private OptionalDouble availablePower = OptionalDouble.empty();
        private boolean hostUnavailable;
        private boolean powerUnavailable;
        private boolean operationalBlocked;

        private void unknown(HardwareCompatibilityDimension dimension, String code, String message,
                             HardwareComponentInstance peripheral, HardwareComponentInstance host,
                             List<HardwareCompatibilityDiagnostic.Value> values) {
            compatibility = HardwareCompatibilityStatus.stronger(compatibility, HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION);
            diagnostics.add(diagnostic(dimension, code, message, peripheral, host, values));
        }

        private void limitation(HardwareCompatibilityDimension dimension, String code, String message,
                                HardwareComponentInstance peripheral, HardwareComponentInstance host,
                                List<HardwareCompatibilityDiagnostic.Value> values) {
            compatibility = HardwareCompatibilityStatus.stronger(compatibility,
                    HardwareCompatibilityStatus.COMPATIBLE_WITH_LIMITATIONS);
            diagnostics.add(diagnostic(dimension, code, message, peripheral, host, values));
        }

        private void incompatible(HardwareCompatibilityDimension dimension, String code, String message,
                                  HardwareComponentInstance peripheral, HardwareComponentInstance host,
                                  List<HardwareCompatibilityDiagnostic.Value> values) {
            compatibility = HardwareCompatibilityStatus.INCOMPATIBLE;
            diagnostics.add(diagnostic(dimension, code, message, peripheral, host, values));
        }

        private void hostUnavailable(HardwareCompatibilityDimension dimension, String code, String message,
                                     HardwareComponentInstance peripheral, HardwareComponentInstance host,
                                     List<HardwareCompatibilityDiagnostic.Value> values) {
            hostUnavailable = true;
            incompatible(dimension, code, message, peripheral, host, values);
        }

        private void powerUnavailable(HardwareCompatibilityDimension dimension, String code, String message,
                                      HardwareComponentInstance peripheral, HardwareComponentInstance host,
                                      List<HardwareCompatibilityDiagnostic.Value> values) {
            powerUnavailable = true;
            incompatible(dimension, code, message, peripheral, host, values);
        }

        private void operationalBlocked(HardwareCompatibilityDimension dimension, String code, String message,
                                        HardwareComponentInstance peripheral, HardwareComponentInstance host,
                                        List<HardwareCompatibilityDiagnostic.Value> values) {
            operationalBlocked = true;
            incompatible(dimension, code, message, peripheral, host, values);
        }

        private PeripheralConnectionEvaluation result() {
            PeripheralConnectionStatus status;
            if (hostUnavailable) {
                status = PeripheralConnectionStatus.HOST_CAPABILITY_UNAVAILABLE;
            } else if (powerUnavailable) {
                status = PeripheralConnectionStatus.POWER_UNAVAILABLE;
            } else if (operationalBlocked) {
                status = PeripheralConnectionStatus.OPERATIONALLY_BLOCKED;
            } else {
                status = switch (compatibility) {
                    case COMPATIBLE -> PeripheralConnectionStatus.COMPATIBLE;
                    case COMPATIBLE_WITH_LIMITATIONS -> PeripheralConnectionStatus.COMPATIBLE_WITH_LIMITATIONS;
                    case INSUFFICIENT_INFORMATION -> PeripheralConnectionStatus.INSUFFICIENT_INFORMATION;
                    case REQUIRES_FIRMWARE_OR_CONFIGURATION -> PeripheralConnectionStatus.OPERATIONALLY_BLOCKED;
                    case INCOMPATIBLE -> PeripheralConnectionStatus.INCOMPATIBLE;
                };
            }
            return new PeripheralConnectionEvaluation(status, compatibility, diagnostics, negotiated, bandwidth, powerDemand,
                    availablePower);
        }

        private static HardwareCompatibilityDiagnostic diagnostic(HardwareCompatibilityDimension dimension, String code,
                                                                   String message, HardwareComponentInstance peripheral,
                                                                   HardwareComponentInstance host,
                                                                   List<HardwareCompatibilityDiagnostic.Value> values) {
            List<HardwareComponentInstance> instances = new ArrayList<>();
            if (peripheral != null) {
                instances.add(peripheral);
            }
            if (host != null && (peripheral == null || !host.id().equals(peripheral.id()))) {
                instances.add(host);
            }
            return HardwareCompatibilityDiagnostic.of(dimension, code, message, instances, values);
        }
    }
}
