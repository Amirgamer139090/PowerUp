package dev.powerup.hardware.platform;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.desktop.DesktopComponentAssignment;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopDiagnostic;
import dev.powerup.hardware.desktop.DesktopValidationStatus;
import dev.powerup.hardware.peripheral.HostEndpoint;
import dev.powerup.hardware.peripheral.HostPort;
import dev.powerup.hardware.peripheral.PeripheralConnection;
import dev.powerup.hardware.peripheral.PeripheralConnectionKind;
import dev.powerup.hardware.peripheral.PeripheralConnectionEvaluation;
import dev.powerup.hardware.peripheral.PeripheralConnectionState;
import dev.powerup.hardware.peripheral.PeripheralConnectionService;
import dev.powerup.hardware.peripheral.PeripheralConnectionStatus;
import dev.powerup.hardware.peripheral.PeripheralEndpoint;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.UUID;

public final class DevicePlatformConnectionService {
    private final DevicePlatformService platforms;
    private final PeripheralConnectionService peripherals;

    public DevicePlatformConnectionService(DevicePlatformService platforms) {
        this(platforms, new PeripheralConnectionService(platforms.registry()));
    }

    public DevicePlatformConnectionService(DevicePlatformService platforms, PeripheralConnectionService peripherals) {
        this.platforms = Objects.requireNonNull(platforms, "platforms");
        this.peripherals = Objects.requireNonNull(peripherals, "peripherals");
    }

    public PeripheralConnectionState register(PeripheralConnectionState state, HardwareComponentInstance instance) {
        return peripherals.register(state, instance);
    }

    public PeripheralConnectionState unregister(PeripheralConnectionState state, UUID peripheralInstanceId) {
        return peripherals.unregister(state, peripheralInstanceId);
    }

    public PeripheralConnectionState connectPin(PeripheralConnectionState state, DesktopComputer computer, String connectionId,
                                                 DevicePinKey pin, HardwareComponentInstance device, String devicePortId) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(computer, "computer");
        Objects.requireNonNull(connectionId, "connectionId");
        Objects.requireNonNull(pin, "pin");
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(devicePortId, "devicePortId");
        List<DesktopDiagnostic> pinDiagnostics = platforms.validator().validatePeripheralConnection(computer, pin, device, devicePortId);
        PlatformPortDefinition port = pinPort(computer, pin);
        if (port.scope() != PlatformPortDefinition.PortScope.EXTERNAL) {
            throw new DevicePlatformException("PIN_NOT_EXTERNAL", "The requested pin is not an external connection");
        }
        DesktopComponentAssignment host = computer.components().stream()
                .filter(assignment -> assignment.slot().equals(port.slot()) && assignment.position() == port.position())
                .findFirst().orElseThrow(() -> new DevicePlatformException("HOST_COMPONENT_MISSING",
                        "The pin's host component is not installed"));
        HostEndpoint hostEndpoint = new HostEndpoint(computer.id(), host.instance().id(), port.profile().id());
        if (DevicePlatformHostPorts.fromPlatform(computer).stream().noneMatch(candidate -> candidate.endpoint().equals(hostEndpoint))) {
            throw new DevicePlatformException("HOST_PORT_UNAVAILABLE", "The pin's external host port is unavailable");
        }
        Optional<DesktopDiagnostic> incompatible = pinDiagnostics.stream()
                .filter(diagnostic -> diagnostic.status() == DesktopValidationStatus.INCOMPATIBLE
                        || diagnostic.status() == DesktopValidationStatus.OPERATIONALLY_BLOCKED).findFirst();
        if (incompatible.isPresent()) {
            throw new DevicePlatformException(incompatible.orElseThrow().code(), "The pin connection was rejected");
        }
        PeripheralConnectionState registered = peripherals.register(state, device);
        PeripheralEndpoint peripheralEndpoint = new PeripheralEndpoint(device.id(), devicePortId);
        return peripherals.connect(registered, computer, connectionId, peripheralEndpoint, hostEndpoint,
                PeripheralConnectionKind.WIRED, Map.of(), availablePower(computer));
    }

    public PeripheralConnectionState replacePin(PeripheralConnectionState state, DesktopComputer computer, String connectionId,
                                                 DevicePinKey pin, HardwareComponentInstance device, String devicePortId) {
        Objects.requireNonNull(state, "state");
        PeripheralConnection previous = state.connection(connectionId)
                .orElseThrow(() -> new DevicePlatformException("CONNECTION_NOT_FOUND", "The connection does not exist"));
        PeripheralConnectionState withoutPrevious = state.withConnections(state.connections().stream()
                .filter(connection -> !connection.id().equals(connectionId)).toList());
        return connectPin(withoutPrevious, computer, previous.id(), pin, device, devicePortId);
    }

    public PeripheralConnectionState disconnect(PeripheralConnectionState state, String connectionId) {
        return peripherals.disconnect(state, connectionId);
    }

    public List<DesktopDiagnostic> validatePin(DesktopComputer computer, DevicePinKey pin,
                                                HardwareComponentInstance device, String devicePortId) {
        return platforms.validator().validatePeripheralConnection(computer, pin, device, devicePortId);
    }

    public PeripheralConnectionEvaluation evaluate(PeripheralConnectionState state, DesktopComputer computer,
                                                    PeripheralEndpoint peripheral, HostEndpoint host) {
        return peripherals.evaluate(state, computer, peripheral, host, PeripheralConnectionKind.WIRED, Map.of(), OptionalDouble.empty());
    }

    public List<HostPort> hostPorts(DesktopComputer computer) {
        return peripherals.hostPorts(computer);
    }

    public PeripheralConnectionStatus status(PeripheralConnectionState state, DesktopComputer computer, UUID peripheralId) {
        return peripherals.status(state, computer, peripheralId);
    }

    public void requireOwner(PeripheralConnectionState state, DesktopComputer computer, UUID caller) {
        peripherals.requireOwner(state, computer, caller);
    }

    private static PlatformPortDefinition pinPort(DesktopComputer computer, DevicePinKey pin) {
        if (computer.platform().isEmpty()) {
            throw new DevicePlatformException("PLATFORM_UNAVAILABLE", "The device platform is not available");
        }
        return computer.platform().orElseThrow().devicePorts().stream()
                .filter(port -> port.pin().equals(Optional.of(pin))).findFirst()
                .orElseThrow(() -> new DevicePlatformException("PIN_NOT_DEFINED", "The requested pin is not defined"));
    }

    private static OptionalDouble availablePower(DesktopComputer computer) {
        if (computer.platform().isPresent()) {
            var platform = computer.platform().orElseThrow();
            if ((platform.family() == PlatformFamily.MICROCONTROLLER || platform.family() == PlatformFamily.EMBEDDED)
                    && platform.power().maximumInputWatts().isPresent()) {
                return platform.power().maximumInputWatts();
            }
        }
        return OptionalDouble.empty();
    }
}
