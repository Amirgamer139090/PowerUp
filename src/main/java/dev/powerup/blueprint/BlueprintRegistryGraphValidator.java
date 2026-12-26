package dev.powerup.blueprint;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class BlueprintRegistryGraphValidator {
    private BlueprintRegistryGraphValidator() {
    }

    public static BlueprintValidationResult validate(BlueprintGraph graph, BlueprintNodeRegistry registry) {
        return validate(graph, registry, BlueprintPinTypeSystem.exact());
    }

    public static BlueprintValidationResult validate(BlueprintGraph graph, BlueprintNodeRegistry registry,
                                                      BlueprintPinTypeSystem typeSystem) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(typeSystem, "typeSystem");
        BlueprintValidationResult structural = BlueprintGraphValidator.validateForRegistry(graph);
        if (structural.hasErrors()) {
            return structural;
        }
        return validateSemantics(graph, registry, typeSystem);
    }

    private static BlueprintValidationResult validateSemantics(BlueprintGraph graph, BlueprintNodeRegistry registry,
                                                                BlueprintPinTypeSystem typeSystem) {
        List<BlueprintDiagnostic> diagnostics = new ArrayList<>();
        Map<String, NodeContext> contexts = new HashMap<>();
        for (BlueprintNode node : graph.nodes()) {
            Optional<BlueprintNodeTypeDefinition> definition = registry.lookup(node.nodeType());
            if (definition.isEmpty()) {
                add(diagnostics, BlueprintDiagnosticCodes.UNKNOWN_NODE_TYPE, "Node type is not registered",
                        context("node", node.id()) + ";type=" + String.valueOf(node.nodeType()));
                continue;
            }
            if (!definition.orElseThrow().version().matches(node.nodeTypeVersion())) {
                add(diagnostics, BlueprintDiagnosticCodes.UNSUPPORTED_NODE_TYPE_VERSION,
                        "Node definition version is not supported", context("node", node.id()) + ";type="
                                + node.nodeType() + ";version=" + version(node.nodeTypeVersion()));
                continue;
            }
            NodeContext context = context(node, definition.orElseThrow());
            contexts.put(node.id().value(), context);
            validateInstancePins(context, diagnostics);
        }

        Map<PinKey, Long> incoming = new HashMap<>();
        Map<PinKey, Long> outgoing = new HashMap<>();
        validateConnections(graph, contexts, typeSystem, incoming, outgoing, diagnostics);
        for (BlueprintNode node : graph.nodes()) {
            NodeContext context = contexts.get(node.id().value());
            if (context != null) {
                validateDefinitionCardinality(context, incoming, outgoing, diagnostics);
            }
        }
        return new BlueprintValidationResult(diagnostics);
    }

    private static void validateInstancePins(NodeContext context, List<BlueprintDiagnostic> diagnostics) {
        for (BlueprintPinDefinition definitionPin : context.definition.pins()) {
            BlueprintPin instancePin = context.instancePins.get(definitionPin.id().value());
            String pinContext = context("node", context.node.id()) + ";" + context("pin", definitionPin.id());
            if (instancePin == null) {
                if (definitionPin.required()) {
                    add(diagnostics, BlueprintDiagnosticCodes.MISSING_DEFINITION_PIN,
                            "Required definition pin is missing", pinContext);
                }
                continue;
            }
            if (instancePin.direction() != definitionPin.direction()) {
                add(diagnostics, BlueprintDiagnosticCodes.INSTANCE_PIN_DIRECTION_MISMATCH,
                        "Instance pin direction does not match its definition", pinContext);
            }
            if (!Objects.equals(instancePin.dataType(), definitionPin.dataType())) {
                add(diagnostics, BlueprintDiagnosticCodes.INSTANCE_PIN_TYPE_MISMATCH,
                        "Instance pin data type does not match its definition", pinContext);
            }
            if (instancePin.cardinality() != definitionPin.graphCardinality()) {
                add(diagnostics, BlueprintDiagnosticCodes.INSTANCE_PIN_CARDINALITY_MISMATCH,
                        "Instance pin cardinality does not match its definition", pinContext);
            }
        }
        for (BlueprintPin instancePin : context.node.pins()) {
            if (!context.definitionPins.containsKey(instancePin.id().value())) {
                add(diagnostics, BlueprintDiagnosticCodes.UNKNOWN_INSTANCE_PIN,
                        "Instance pin is not defined by the node type",
                        context("node", context.node.id()) + ";" + context("pin", instancePin.id()));
            }
        }
    }

    private static void validateConnections(BlueprintGraph graph, Map<String, NodeContext> contexts,
                                            BlueprintPinTypeSystem typeSystem, Map<PinKey, Long> incoming,
                                            Map<PinKey, Long> outgoing, List<BlueprintDiagnostic> diagnostics) {
        for (BlueprintConnection connection : graph.connections()) {
            NodeContext source = contexts.get(value(connection.sourceNodeId()));
            NodeContext destination = contexts.get(value(connection.destinationNodeId()));
            if (source == null || destination == null) {
                continue;
            }
            BlueprintPin sourceInstance = source.instancePins.get(value(connection.sourcePinId()));
            BlueprintPin destinationInstance = destination.instancePins.get(value(connection.destinationPinId()));
            BlueprintPinDefinition sourceDefinition = source.definitionPins.get(value(connection.sourcePinId()));
            BlueprintPinDefinition destinationDefinition = destination.definitionPins.get(
                    value(connection.destinationPinId()));
            if (!matchesDefinition(sourceInstance, sourceDefinition)
                    || !matchesDefinition(destinationInstance, destinationDefinition)) {
                continue;
            }
            String connectionContext = context("connection", connection.id());
            if (sourceDefinition.direction() != BlueprintPinDirection.OUTPUT
                    || destinationDefinition.direction() != BlueprintPinDirection.INPUT) {
                add(diagnostics, BlueprintDiagnosticCodes.INVALID_CONNECTION_DIRECTION,
                        "Connection directions do not match the node definitions", connectionContext);
                continue;
            }
            BlueprintTypeCompatibility compatibility = typeSystem.compatibility(sourceDefinition, destinationDefinition);
            if (compatibility == BlueprintTypeCompatibility.EXECUTION_FLOW_MISMATCH) {
                add(diagnostics, BlueprintDiagnosticCodes.INCOMPATIBLE_PIN_KINDS,
                        "Data and execution-flow pins cannot be connected", connectionContext);
                continue;
            }
            if (compatibility == BlueprintTypeCompatibility.INCOMPATIBLE) {
                add(diagnostics, BlueprintDiagnosticCodes.INCOMPATIBLE_DATA_TYPES,
                        "No exact or registered non-lossy conversion exists for " + sourceDefinition.dataType()
                                + " -> " + destinationDefinition.dataType(), connectionContext);
                continue;
            }
            outgoing.merge(new PinKey(source.node.id().value(), sourceDefinition.id().value()), 1L, Long::sum);
            incoming.merge(new PinKey(destination.node.id().value(), destinationDefinition.id().value()), 1L,
                    Long::sum);
        }
    }

    private static void validateDefinitionCardinality(NodeContext context, Map<PinKey, Long> incoming,
                                                       Map<PinKey, Long> outgoing,
                                                       List<BlueprintDiagnostic> diagnostics) {
        for (BlueprintPinDefinition definitionPin : context.definition.pins()) {
            if (!context.instancePins.containsKey(definitionPin.id().value())) {
                continue;
            }
            PinKey key = new PinKey(context.node.id().value(), definitionPin.id().value());
            long count = definitionPin.direction() == BlueprintPinDirection.INPUT ? incoming.getOrDefault(key, 0L)
                    : outgoing.getOrDefault(key, 0L);
            String pinContext = context("node", context.node.id()) + ";" + context("pin", definitionPin.id());
            if (definitionPin.cardinality() == BlueprintPinDefinitionCardinality.SINGLE && count > 1) {
                add(diagnostics, BlueprintDiagnosticCodes.CARDINALITY_VIOLATION,
                        "Single connection pin has multiple compatible connections", pinContext + ";connections="
                                + count);
            }
            if (definitionPin.direction() == BlueprintPinDirection.INPUT && definitionPin.required()
                    && definitionPin.defaultValue() == null && count == 0) {
                add(diagnostics, BlueprintDiagnosticCodes.REQUIRED_INPUT_MISSING,
                        "Required input has no compatible connection or default", pinContext);
            }
        }
    }

    private static boolean matchesDefinition(BlueprintPin instance, BlueprintPinDefinition definition) {
        return instance != null && definition != null && instance.direction() == definition.direction()
                && Objects.equals(instance.dataType(), definition.dataType());
    }

    private static NodeContext context(BlueprintNode node, BlueprintNodeTypeDefinition definition) {
        Map<String, BlueprintPin> instancePins = new HashMap<>();
        for (BlueprintPin pin : node.pins()) {
            instancePins.put(pin.id().value(), pin);
        }
        Map<String, BlueprintPinDefinition> definitionPins = new HashMap<>();
        for (BlueprintPinDefinition pin : definition.pins()) {
            definitionPins.put(pin.id().value(), pin);
        }
        return new NodeContext(node, definition, Map.copyOf(instancePins), Map.copyOf(definitionPins));
    }

    private static String context(String entity, BlueprintIdentifier id) {
        return entity + "=" + value(id);
    }

    private static String value(BlueprintIdentifier id) {
        return id == null ? "null" : String.valueOf(id.value());
    }

    private static String version(BlueprintVersion version) {
        return version == null ? "null" : version.major() + "." + version.minor();
    }

    private static void add(List<BlueprintDiagnostic> diagnostics, String code, String message, String context) {
        diagnostics.add(new BlueprintDiagnostic(code, message, context));
    }

    private record PinKey(String nodeId, String pinId) {
    }

    private record NodeContext(BlueprintNode node, BlueprintNodeTypeDefinition definition,
                               Map<String, BlueprintPin> instancePins,
                               Map<String, BlueprintPinDefinition> definitionPins) {
    }
}
