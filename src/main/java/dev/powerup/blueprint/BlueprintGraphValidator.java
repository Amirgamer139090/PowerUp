package dev.powerup.blueprint;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class BlueprintGraphValidator {
    private BlueprintGraphValidator() {
    }

    public static BlueprintValidationResult validate(BlueprintGraph graph) {
        return validate(graph, BlueprintValidationLimits.defaults());
    }

    public static BlueprintValidationResult validate(BlueprintGraph graph, BlueprintValidationLimits limits) {
        return validateGraphs(graph == null ? Collections.<BlueprintGraph>singletonList(null) : List.of(graph), limits,
                false);
    }

    static BlueprintValidationResult validateForRegistry(BlueprintGraph graph) {
        return validateForRegistry(graph, BlueprintValidationLimits.defaults());
    }

    static BlueprintValidationResult validateForRegistry(BlueprintGraph graph, BlueprintValidationLimits limits) {
        return validateGraphs(graph == null ? Collections.<BlueprintGraph>singletonList(null) : List.of(graph), limits,
                true);
    }

    public static BlueprintValidationResult validateGraphs(List<BlueprintGraph> graphs) {
        return validateGraphs(graphs, BlueprintValidationLimits.defaults());
    }

    public static BlueprintValidationResult validateGraphs(List<BlueprintGraph> graphs,
                                                            BlueprintValidationLimits limits) {
        return validateGraphs(graphs, limits, false);
    }

    private static BlueprintValidationResult validateGraphs(List<BlueprintGraph> graphs,
                                                            BlueprintValidationLimits limits,
                                                            boolean deferRegistrySemantics) {
        Objects.requireNonNull(graphs, "graphs");
        Objects.requireNonNull(limits, "limits");
        List<BlueprintDiagnostic> diagnostics = new ArrayList<>();
        if (graphs.size() > limits.maxGraphs()) {
            limit(diagnostics, "graphs", graphs.size(), limits.maxGraphs());
            return new BlueprintValidationResult(diagnostics);
        }
        List<BlueprintGraph> ordered = new ArrayList<>(graphs);
        ordered.sort(Comparator.comparing((BlueprintGraph graph) -> graph == null || graph.id() == null
                ? null : graph.id().value(), Comparator.nullsFirst(String::compareTo)));
        Set<String> graphIds = new HashSet<>();
        for (BlueprintGraph graph : ordered) {
            if (graph == null) {
                add(diagnostics, BlueprintDiagnosticCodes.INVALID_GRAPH, "Graph must not be null", "graph=null");
                continue;
            }
            validateGraphIdentity(graph, limits, diagnostics);
            if (graph.id() != null && graph.id().value() != null && !graphIds.add(graph.id().value())) {
                add(diagnostics, BlueprintDiagnosticCodes.DUPLICATE_GRAPH_IDENTIFIER,
                        "Duplicate graph identifier", context("graph", graph.id()));
            }
            validateGraph(graph, limits, diagnostics, deferRegistrySemantics);
        }
        return new BlueprintValidationResult(diagnostics);
    }

    private static void validateGraphIdentity(BlueprintGraph graph, BlueprintValidationLimits limits,
                                               List<BlueprintDiagnostic> diagnostics) {
        String graphContext = context("graph", graph.id());
        if (graph.id() == null || !BlueprintIdentifier.isValid(graph.id().value(), limits.maxIdentifierBytes())) {
            add(diagnostics, BlueprintDiagnosticCodes.INVALID_GRAPH_IDENTIFIER, "Invalid graph identifier",
                    graphContext);
        }
        if (graph.version() == null || !graph.version().isValid()) {
            add(diagnostics, BlueprintDiagnosticCodes.INVALID_VERSION, "Invalid graph version", graphContext);
        }
        validateMetadata(graph.metadata(), graphContext, limits, diagnostics);
    }

    private static void validateGraph(BlueprintGraph graph, BlueprintValidationLimits limits,
                                      List<BlueprintDiagnostic> diagnostics, boolean deferRegistrySemantics) {
        boolean nodesWithinLimit = graph.nodes().size() <= limits.maxNodes();
        boolean connectionsWithinLimit = graph.connections().size() <= limits.maxConnections();
        if (!nodesWithinLimit) {
            limit(diagnostics, "nodes", graph.nodes().size(), limits.maxNodes());
        }
        if (!connectionsWithinLimit) {
            limit(diagnostics, "connections", graph.connections().size(), limits.maxConnections());
        }
        if (!nodesWithinLimit || !connectionsWithinLimit) {
            return;
        }
        long pinCount = 0;
        for (BlueprintNode node : graph.nodes()) {
            if (node.pins().size() > limits.maxPinsPerNode()) {
                limit(diagnostics, "pinsPerNode", node.pins().size(), limits.maxPinsPerNode());
                return;
            }
            pinCount += node.pins().size();
            if (pinCount > limits.maxPins()) {
                limit(diagnostics, "pins", pinCount, limits.maxPins());
                return;
            }
        }

        Map<String, BlueprintNode> nodesById = new HashMap<>();
        Map<String, Map<String, BlueprintPin>> pinsByNode = new HashMap<>();
        Map<String, BlueprintPin> pinsById = new HashMap<>();
        Set<String> nodeIds = new HashSet<>();
        Set<PinKey> pinIds = new HashSet<>();
        for (BlueprintNode node : graph.nodes()) {
            String nodeContext = context("node", node.id());
            boolean validNodeId = validateIdentifier(node.id(), BlueprintDiagnosticCodes.INVALID_NODE_IDENTIFIER,
                    nodeContext, limits, diagnostics);
            if (validNodeId) {
                if (!nodeIds.add(node.id().value())) {
                    add(diagnostics, BlueprintDiagnosticCodes.DUPLICATE_NODE_IDENTIFIER,
                            "Duplicate node identifier", nodeContext);
                } else {
                    nodesById.put(node.id().value(), node);
                }
            }
            if (node.nodeType() == null
                    || !BlueprintTypeIdentifier.isValid(node.nodeType(), limits.maxTypeIdentifierBytes())) {
                add(diagnostics, BlueprintDiagnosticCodes.INVALID_NODE_TYPE, "Invalid node type identifier",
                        nodeContext);
            }
            if (node.nodeTypeVersion() == null || !node.nodeTypeVersion().isValid()) {
                add(diagnostics, BlueprintDiagnosticCodes.INVALID_VERSION, "Invalid node type version", nodeContext);
            }
            validatePosition(node.position(), nodeContext, limits, diagnostics);
            validateMetadata(node.metadata(), nodeContext, limits, diagnostics);
            for (BlueprintPin pin : node.pins()) {
                String pinContext = nodeContext + ";" + context("pin", pin.id());
                boolean validPinId = validateIdentifier(pin.id(), BlueprintDiagnosticCodes.INVALID_PIN_IDENTIFIER,
                        pinContext, limits, diagnostics);
                if (validPinId && validNodeId) {
                    PinKey key = new PinKey(node.id().value(), pin.id().value());
                    if (!pinIds.add(key)) {
                        add(diagnostics, BlueprintDiagnosticCodes.DUPLICATE_PIN_IDENTIFIER,
                                "Duplicate pin identifier", pinContext);
                    } else {
                        pinsByNode.computeIfAbsent(node.id().value(), ignored -> new HashMap<>())
                                .put(pin.id().value(), pin);
                        pinsById.putIfAbsent(pin.id().value(), pin);
                    }
                }
                if (pin.direction() == null) {
                    add(diagnostics, BlueprintDiagnosticCodes.INVALID_DIRECTION, "Pin direction is missing",
                            pinContext);
                }
                if (pin.cardinality() == null) {
                    add(diagnostics, BlueprintDiagnosticCodes.INVALID_CARDINALITY,
                            "Pin cardinality is missing", pinContext);
                }
                if (pin.dataType() == null
                        || !BlueprintTypeIdentifier.isValid(pin.dataType(), limits.maxTypeIdentifierBytes())) {
                    add(diagnostics, BlueprintDiagnosticCodes.INVALID_DATA_TYPE, "Invalid pin data type",
                            pinContext);
                }
            }
        }
        validateConnections(graph, nodesById, pinsByNode, pinsById, limits, diagnostics,
                deferRegistrySemantics);
    }

    private static void validateConnections(BlueprintGraph graph, Map<String, BlueprintNode> nodesById,
                                            Map<String, Map<String, BlueprintPin>> pinsByNode,
                                            Map<String, BlueprintPin> pinsById, BlueprintValidationLimits limits,
                                            List<BlueprintDiagnostic> diagnostics,
                                            boolean deferRegistrySemantics) {
        Set<String> connectionIds = new HashSet<>();
        Set<EdgeKey> edges = new HashSet<>();
        Map<PinKey, Long> incoming = new HashMap<>();
        Map<PinKey, Long> outgoing = new HashMap<>();
        for (BlueprintConnection connection : graph.connections()) {
            String connectionContext = context("connection", connection.id());
            boolean validConnectionId = validateIdentifier(connection.id(),
                    BlueprintDiagnosticCodes.INVALID_CONNECTION_IDENTIFIER, connectionContext, limits, diagnostics);
            if (validConnectionId && !connectionIds.add(connection.id().value())) {
                add(diagnostics, BlueprintDiagnosticCodes.DUPLICATE_CONNECTION_IDENTIFIER,
                        "Duplicate connection identifier", connectionContext);
            }
            boolean sourceNodeValid = validateReference(connection.sourceNodeId(), "sourceNode", connectionContext,
                    limits, diagnostics);
            boolean sourcePinValid = validateReference(connection.sourcePinId(), "sourcePin", connectionContext,
                    limits, diagnostics);
            boolean destinationNodeValid = validateReference(connection.destinationNodeId(), "destinationNode",
                    connectionContext, limits, diagnostics);
            boolean destinationPinValid = validateReference(connection.destinationPinId(), "destinationPin",
                    connectionContext, limits, diagnostics);

            BlueprintNode sourceNode = sourceNodeValid ? nodesById.get(connection.sourceNodeId().value()) : null;
            BlueprintNode destinationNode = destinationNodeValid
                    ? nodesById.get(connection.destinationNodeId().value()) : null;
            BlueprintPin sourcePin = sourcePinValid ? resolvePin(pinsByNode, pinsById, connection.sourceNodeId(),
                    connection.sourcePinId()) : null;
            BlueprintPin destinationPin = destinationPinValid ? resolvePin(pinsByNode, pinsById,
                    connection.destinationNodeId(), connection.destinationPinId()) : null;
            if (sourceNodeValid && sourceNode == null) {
                add(diagnostics, BlueprintDiagnosticCodes.MISSING_NODE_REFERENCE, "Source node does not exist",
                        connectionContext + ";" + endpoint("source", connection.sourceNodeId(),
                                connection.sourcePinId()));
            }
            if (destinationNodeValid && destinationNode == null) {
                add(diagnostics, BlueprintDiagnosticCodes.MISSING_NODE_REFERENCE,
                        "Destination node does not exist", connectionContext + ";"
                                + endpoint("destination", connection.destinationNodeId(),
                                connection.destinationPinId()));
            }
            if (sourcePinValid && sourcePin == null) {
                add(diagnostics, BlueprintDiagnosticCodes.MISSING_PIN_REFERENCE, "Source pin does not exist",
                        connectionContext + ";" + endpoint("source", connection.sourceNodeId(),
                                connection.sourcePinId()));
            }
            if (destinationPinValid && destinationPin == null) {
                add(diagnostics, BlueprintDiagnosticCodes.MISSING_PIN_REFERENCE, "Destination pin does not exist",
                        connectionContext + ";" + endpoint("destination", connection.destinationNodeId(),
                                connection.destinationPinId()));
            }

            boolean sourceOwnership = sourcePin != null && sourceNode != null && isPinOwnedBy(pinsByNode,
                    connection.sourceNodeId(), connection.sourcePinId());
            boolean destinationOwnership = destinationPin != null && destinationNode != null && isPinOwnedBy(pinsByNode,
                    connection.destinationNodeId(), connection.destinationPinId());
            if (sourcePin != null && sourceNode != null && !sourceOwnership) {
                add(diagnostics, BlueprintDiagnosticCodes.PIN_OWNERSHIP_MISMATCH,
                        "Source pin belongs to another node", connectionContext + ";"
                                + endpoint("source", connection.sourceNodeId(), connection.sourcePinId()));
            }
            if (destinationPin != null && destinationNode != null && !destinationOwnership) {
                add(diagnostics, BlueprintDiagnosticCodes.PIN_OWNERSHIP_MISMATCH,
                        "Destination pin belongs to another node", connectionContext + ";"
                                + endpoint("destination", connection.destinationNodeId(),
                                connection.destinationPinId()));
            }

            if (sourcePin != null && sourcePin.direction() != null && sourcePin.direction() != BlueprintPinDirection.OUTPUT) {
                add(diagnostics, BlueprintDiagnosticCodes.INVALID_CONNECTION_DIRECTION,
                        "Connection source pin must be an output", connectionContext + ";sourcePin="
                                + value(connection.sourcePinId()));
            }
            if (destinationPin != null && destinationPin.direction() != null
                    && destinationPin.direction() != BlueprintPinDirection.INPUT) {
                add(diagnostics, BlueprintDiagnosticCodes.INVALID_CONNECTION_DIRECTION,
                        "Connection destination pin must be an input", connectionContext + ";destinationPin="
                                + value(connection.destinationPinId()));
            }
            if (!deferRegistrySemantics && sourcePin != null && destinationPin != null
                    && isValidType(sourcePin.dataType(), limits) && isValidType(destinationPin.dataType(), limits)
                    && !Objects.equals(sourcePin.dataType(), destinationPin.dataType())) {
                add(diagnostics, BlueprintDiagnosticCodes.INCOMPATIBLE_DATA_TYPES,
                        "Connection pin data types do not match", connectionContext);
            }

            if (sourceNodeValid && sourcePinValid && destinationNodeValid && destinationPinValid) {
                EdgeKey edge = new EdgeKey(connection.sourceNodeId().value(), connection.sourcePinId().value(),
                        connection.destinationNodeId().value(), connection.destinationPinId().value());
                if (!edges.add(edge)) {
                    add(diagnostics, BlueprintDiagnosticCodes.DUPLICATE_CONNECTION, "Duplicate connection edge",
                            connectionContext);
                }
            }
            if (sourceOwnership && sourcePin.direction() == BlueprintPinDirection.OUTPUT) {
                outgoing.merge(new PinKey(connection.sourceNodeId().value(), connection.sourcePinId().value()), 1L,
                        Long::sum);
            }
            if (destinationOwnership && destinationPin.direction() == BlueprintPinDirection.INPUT) {
                incoming.merge(new PinKey(connection.destinationNodeId().value(), connection.destinationPinId().value()),
                        1L, Long::sum);
            }
        }

        for (BlueprintNode node : graph.nodes()) {
            for (BlueprintPin pin : node.pins()) {
                if (pin.id() == null || !BlueprintIdentifier.isValid(pin.id().value(), limits.maxIdentifierBytes())
                        || pin.direction() == null || pin.cardinality() == null) {
                    continue;
                }
                PinKey key = new PinKey(node.id().value(), pin.id().value());
                long count = pin.direction() == BlueprintPinDirection.INPUT ? incoming.getOrDefault(key, 0L)
                        : outgoing.getOrDefault(key, 0L);
                if (!deferRegistrySemantics && (count < pin.cardinality().minimum()
                        || count > pin.cardinality().maximum())) {
                    add(diagnostics, BlueprintDiagnosticCodes.CARDINALITY_VIOLATION,
                            "Pin connection cardinality is violated", context("pin", pin.id()) + ";direction="
                                    + pin.direction() + ";connections=" + count + ";minimum="
                                    + pin.cardinality().minimum() + ";maximum=" + pin.cardinality().maximum());
                }
            }
        }
    }

    private static BlueprintPin resolvePin(Map<String, Map<String, BlueprintPin>> pinsByNode,
                                            Map<String, BlueprintPin> pinsById, BlueprintIdentifier nodeId,
                                            BlueprintIdentifier pinId) {
        if (pinId == null) {
            return null;
        }
        if (nodeId != null) {
            Map<String, BlueprintPin> nodePins = pinsByNode.get(nodeId.value());
            if (nodePins != null) {
                BlueprintPin pin = nodePins.get(pinId.value());
                if (pin != null) {
                    return pin;
                }
            }
        }
        return pinsById.get(pinId.value());
    }

    private static boolean isPinOwnedBy(Map<String, Map<String, BlueprintPin>> pinsByNode,
                                        BlueprintIdentifier nodeId, BlueprintIdentifier pinId) {
        if (nodeId == null || pinId == null) {
            return false;
        }
        Map<String, BlueprintPin> nodePins = pinsByNode.get(nodeId.value());
        return nodePins != null && nodePins.containsKey(pinId.value());
    }

    private static boolean validateIdentifier(BlueprintIdentifier id, String code, String context,
                                               BlueprintValidationLimits limits,
                                               List<BlueprintDiagnostic> diagnostics) {
        boolean valid = id != null && BlueprintIdentifier.isValid(id.value(), limits.maxIdentifierBytes());
        if (!valid) {
            add(diagnostics, code, "Invalid identifier", context);
        }
        return valid;
    }

    private static boolean validateReference(BlueprintIdentifier id, String endpoint, String connectionContext,
                                              BlueprintValidationLimits limits,
                                              List<BlueprintDiagnostic> diagnostics) {
        boolean valid = id != null && BlueprintIdentifier.isValid(id.value(), limits.maxIdentifierBytes());
        if (!valid) {
            add(diagnostics, BlueprintDiagnosticCodes.INVALID_REFERENCE_IDENTIFIER,
                    "Invalid " + endpoint + " reference identifier", connectionContext + ";" + endpoint + "="
                            + value(id));
        }
        return valid;
    }

    private static boolean isValidType(String value, BlueprintValidationLimits limits) {
        return value != null && BlueprintTypeIdentifier.isValid(value, limits.maxTypeIdentifierBytes());
    }

    private static void validatePosition(BlueprintPosition position, String context,
                                         BlueprintValidationLimits limits,
                                         List<BlueprintDiagnostic> diagnostics) {
        if (position == null || !position.isFinite()) {
            add(diagnostics, BlueprintDiagnosticCodes.INVALID_POSITION, "Position must contain finite coordinates",
                    context);
            return;
        }
        if (Math.abs(position.x()) > limits.maxPositionCoordinate()
                || Math.abs(position.y()) > limits.maxPositionCoordinate()) {
            limit(diagnostics, "positionCoordinate", Math.max(Math.abs(position.x()), Math.abs(position.y())),
                    limits.maxPositionCoordinate());
        }
    }

    private static void validateMetadata(BlueprintMetadata metadata, String ownerContext,
                                         BlueprintValidationLimits limits,
                                         List<BlueprintDiagnostic> diagnostics) {
        if (metadata == null) {
            add(diagnostics, BlueprintDiagnosticCodes.INVALID_METADATA, "Metadata is missing", ownerContext);
            return;
        }
        if (metadata.entries().size() > limits.maxMetadataEntries()) {
            limit(diagnostics, "metadataEntries", metadata.entries().size(), limits.maxMetadataEntries());
        }
        for (Map.Entry<String, String> entry : metadata.entries().entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            long keyLength = key == null ? -1 : utf8Length(key);
            long valueLength = value == null ? -1 : utf8Length(value);
            if (key == null || key.isBlank() || keyLength < 0 || value == null || valueLength < 0
                    || containsControl(key) || containsControl(value)) {
                add(diagnostics, BlueprintDiagnosticCodes.INVALID_METADATA, "Invalid metadata entry", ownerContext);
            }
            if (keyLength > limits.maxMetadataKeyBytes()) {
                limit(diagnostics, "metadataKeyBytes", keyLength, limits.maxMetadataKeyBytes());
            }
            if (valueLength > limits.maxMetadataValueBytes()) {
                limit(diagnostics, "metadataValueBytes", valueLength, limits.maxMetadataValueBytes());
            }
        }
    }

    private static long utf8Length(String value) {
        long length = 0;
        for (int offset = 0; offset < value.length();) {
            char character = value.charAt(offset);
            if (Character.isHighSurrogate(character)) {
                if (offset + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(offset + 1))) {
                    return -1;
                }
                length += 4;
                offset += 2;
            } else if (Character.isLowSurrogate(character)) {
                return -1;
            } else if (character <= 0x7f) {
                length += 1;
                offset++;
            } else if (character <= 0x7ff) {
                length += 2;
                offset++;
            } else {
                length += 3;
                offset++;
            }
        }
        return length;
    }

    private static boolean containsControl(String value) {
        if (value == null) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }

    private static String context(String entity, BlueprintIdentifier id) {
        return entity + "=" + value(id);
    }

    private static String endpoint(String endpoint, BlueprintIdentifier node, BlueprintIdentifier pin) {
        return endpoint + "Node=" + value(node) + ";" + endpoint + "Pin=" + value(pin);
    }

    private static String value(BlueprintIdentifier id) {
        return id == null ? "null" : String.valueOf(id.value());
    }

    private static void limit(List<BlueprintDiagnostic> diagnostics, String resource, long actual, long maximum) {
        add(diagnostics, BlueprintDiagnosticCodes.LIMIT_EXCEEDED, "Blueprint resource limit exceeded",
                "resource=" + resource + ";actual=" + actual + ";limit=" + maximum);
    }

    private static void limit(List<BlueprintDiagnostic> diagnostics, String resource, double actual, double maximum) {
        add(diagnostics, BlueprintDiagnosticCodes.LIMIT_EXCEEDED, "Blueprint resource limit exceeded",
                "resource=" + resource + ";actual=" + actual + ";limit=" + maximum);
    }

    private static void add(List<BlueprintDiagnostic> diagnostics, String code, String message, String context) {
        diagnostics.add(new BlueprintDiagnostic(code, message, context));
    }

    private record PinKey(String nodeId, String pinId) {
    }

    private record EdgeKey(String sourceNode, String sourcePin, String destinationNode, String destinationPin) {
    }
}
