package dev.powerup.hardware.peripheral;

import dev.powerup.hardware.HardwareComponentInstance;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public record PeripheralConnectionState(List<HardwareComponentInstance> peripherals,
                                        List<PeripheralConnection> connections) {
    public static final int MAX_PERIPHERALS = 128;
    public static final int MAX_CONNECTIONS = 256;
    private static final Comparator<HardwareComponentInstance> PERIPHERAL_ORDER = Comparator
            .comparing(instance -> instance.id().toString());
    private static final Comparator<PeripheralConnection> CONNECTION_ORDER = Comparator
            .comparing(PeripheralConnection::id);

    public PeripheralConnectionState {
        Objects.requireNonNull(peripherals, "peripherals");
        Objects.requireNonNull(connections, "connections");
        if (peripherals.size() > MAX_PERIPHERALS || connections.size() > MAX_CONNECTIONS) {
            throw new IllegalArgumentException("Peripheral connection state exceeds its bounds");
        }
        List<HardwareComponentInstance> sortedPeripherals = new ArrayList<>(peripherals);
        sortedPeripherals.sort(PERIPHERAL_ORDER);
        Set<UUID> peripheralIds = new HashSet<>();
        for (HardwareComponentInstance instance : sortedPeripherals) {
            Objects.requireNonNull(instance, "peripheral");
            if (!peripheralIds.add(instance.id())) {
                throw new IllegalArgumentException("Duplicate peripheral instance identity");
            }
        }
        List<PeripheralConnection> sortedConnections = new ArrayList<>(connections);
        sortedConnections.sort(CONNECTION_ORDER);
        Set<String> connectionIds = new HashSet<>();
        Set<PeripheralEndpoint> peripheralEndpoints = new HashSet<>();
        Set<UUID> connectedPeripherals = new HashSet<>();
        for (PeripheralConnection connection : sortedConnections) {
            Objects.requireNonNull(connection, "connection");
            if (!connectionIds.add(connection.id()) || !peripheralEndpoints.add(connection.peripheral())
                    || !connectedPeripherals.add(connection.peripheral().peripheralInstanceId())) {
                throw new IllegalArgumentException("Duplicate peripheral connection identity or endpoint");
            }
        }
        peripherals = List.copyOf(sortedPeripherals);
        connections = List.copyOf(sortedConnections);
    }

    public static PeripheralConnectionState empty() {
        return new PeripheralConnectionState(List.of(), List.of());
    }

    public Optional<HardwareComponentInstance> peripheral(UUID instanceId) {
        Objects.requireNonNull(instanceId, "instanceId");
        return peripherals.stream().filter(instance -> instance.id().equals(instanceId)).findFirst();
    }

    public Optional<PeripheralConnection> connection(String id) {
        Objects.requireNonNull(id, "id");
        return connections.stream().filter(connection -> connection.id().equals(id)).findFirst();
    }

    public List<PeripheralConnection> connections(UUID peripheralInstanceId) {
        Objects.requireNonNull(peripheralInstanceId, "peripheralInstanceId");
        return connections.stream().filter(connection -> connection.peripheral().peripheralInstanceId()
                .equals(peripheralInstanceId)).toList();
    }

    public PeripheralConnectionState withPeripherals(List<HardwareComponentInstance> value) {
        return new PeripheralConnectionState(value, connections);
    }

    public PeripheralConnectionState withConnections(List<PeripheralConnection> value) {
        return new PeripheralConnectionState(peripherals, value);
    }
}
