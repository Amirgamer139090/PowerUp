package dev.powerup.blueprint;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public record BlueprintGraph(BlueprintIdentifier id, BlueprintVersion version, BlueprintMetadata metadata,
                             List<BlueprintNode> nodes, List<BlueprintConnection> connections) {
    public BlueprintGraph {
        Objects.requireNonNull(nodes, "nodes");
        Objects.requireNonNull(connections, "connections");
        List<BlueprintNode> nodeCopy = new ArrayList<>(nodes.size());
        for (BlueprintNode node : nodes) {
            nodeCopy.add(Objects.requireNonNull(node, "nodes"));
        }
        nodeCopy.sort(Comparator.comparing((BlueprintNode node) -> node.id() == null ? null : node.id().value(),
                Comparator.nullsFirst(String::compareTo)));
        nodes = List.copyOf(nodeCopy);
        List<BlueprintConnection> connectionCopy = new ArrayList<>(connections.size());
        for (BlueprintConnection connection : connections) {
            connectionCopy.add(Objects.requireNonNull(connection, "connections"));
        }
        connectionCopy.sort(Comparator.comparing(
                (BlueprintConnection connection) -> connection.id() == null ? null : connection.id().value(),
                Comparator.nullsFirst(String::compareTo)));
        connections = List.copyOf(connectionCopy);
    }
}
