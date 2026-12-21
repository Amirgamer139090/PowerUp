package dev.powerup.blueprint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class BlueprintRegistryGraphValidatorTest {
    @Test
    void validBuiltInDataAndFlowGraphsAreAccepted() {
        BlueprintNodeRegistry registry = BlueprintNodeRegistry.withBuiltins();
        BlueprintNodeTypeDefinition constant = registry.lookup("powerup:constant/integer").orElseThrow();
        BlueprintNodeTypeDefinition addition = registry.lookup("powerup:math/add").orElseThrow();
        BlueprintGraph dataGraph = graph(List.of(instance("constant-a", constant), instance("constant-b", constant),
                instance("add", addition)), List.of(
                connection("connection-1", "constant-a", "value", "add", "a"),
                connection("connection-2", "constant-b", "value", "add", "b")));
        assertTrue(BlueprintGraphValidator.validate(dataGraph).isValid());
        BlueprintValidationResult registryResult = BlueprintRegistryGraphValidator.validate(dataGraph, registry);
        assertTrue(registryResult.isValid(), () -> registryResult.diagnostics().toString());

        BlueprintNodeTypeDefinition entry = registry.lookup("powerup:control/entry").orElseThrow();
        BlueprintNodeTypeDefinition end = registry.lookup("powerup:control/end").orElseThrow();
        BlueprintGraph flowGraph = graph(List.of(instance("entry", entry), instance("end", end)),
                List.of(connection("connection-1", "entry", "exec-out", "end", "exec-in")));
        assertTrue(BlueprintGraphValidator.validate(flowGraph).isValid());
        assertTrue(BlueprintRegistryGraphValidator.validate(flowGraph, registry).isValid());
    }

    @Test
    void unknownNodeTypesAndVersionMismatchesAreDiagnosed() {
        BlueprintNodeRegistry registry = BlueprintNodeRegistry.withBuiltins();
        BlueprintNode unknown = new BlueprintNode(BlueprintIdentifier.of("unknown"), "powerup:unknown/node",
                BlueprintVersion.V1_0, BlueprintPosition.of(0, 0), BlueprintMetadata.empty(), List.of());
        assertTrue(codes(BlueprintRegistryGraphValidator.validate(graph(List.of(unknown), List.of()), registry))
                .contains(BlueprintDiagnosticCodes.UNKNOWN_NODE_TYPE));

        BlueprintNodeTypeDefinition constant = registry.lookup("powerup:constant/integer").orElseThrow();
        BlueprintNode instance = instance("constant", constant);
        BlueprintNode wrongVersion = new BlueprintNode(instance.id(), instance.nodeType(), new BlueprintVersion(2, 0),
                instance.position(), instance.metadata(), instance.pins());
        assertTrue(codes(BlueprintRegistryGraphValidator.validate(graph(List.of(wrongVersion), List.of()), registry))
                .contains(BlueprintDiagnosticCodes.UNSUPPORTED_NODE_TYPE_VERSION));
    }

    @Test
    void instancePinMismatchesAreDiagnosed() {
        BlueprintNodeRegistry registry = BlueprintNodeRegistry.withBuiltins();
        BlueprintNodeTypeDefinition constant = registry.lookup("powerup:constant/integer").orElseThrow();
        BlueprintNode base = instance("constant", constant);
        BlueprintNode unknownPin = new BlueprintNode(base.id(), base.nodeType(), base.nodeTypeVersion(), base.position(),
                base.metadata(), List.of(base.pins().get(0),
                new BlueprintPin(BlueprintIdentifier.of("extra"), BlueprintPinDirection.OUTPUT, "int",
                        BlueprintPinCardinality.ZERO_OR_ONE)));
        assertTrue(codes(BlueprintRegistryGraphValidator.validate(graph(List.of(unknownPin), List.of()), registry))
                .contains(BlueprintDiagnosticCodes.UNKNOWN_INSTANCE_PIN));

        BlueprintNode wrongDirection = new BlueprintNode(base.id(), base.nodeType(), base.nodeTypeVersion(),
                base.position(), base.metadata(), List.of(new BlueprintPin(base.pins().get(0).id(),
                        BlueprintPinDirection.INPUT, "int", BlueprintPinCardinality.ZERO_OR_ONE)));
        assertTrue(codes(BlueprintRegistryGraphValidator.validate(graph(List.of(wrongDirection), List.of()), registry))
                .contains(BlueprintDiagnosticCodes.INSTANCE_PIN_DIRECTION_MISMATCH));

        BlueprintNode wrongType = new BlueprintNode(base.id(), base.nodeType(), base.nodeTypeVersion(), base.position(),
                base.metadata(), List.of(new BlueprintPin(base.pins().get(0).id(), BlueprintPinDirection.OUTPUT, "str",
                        BlueprintPinCardinality.ZERO_OR_ONE)));
        assertTrue(codes(BlueprintRegistryGraphValidator.validate(graph(List.of(wrongType), List.of()), registry))
                .contains(BlueprintDiagnosticCodes.INSTANCE_PIN_TYPE_MISMATCH));

        BlueprintNode wrongCardinality = new BlueprintNode(base.id(), base.nodeType(), base.nodeTypeVersion(),
                base.position(), base.metadata(), List.of(new BlueprintPin(base.pins().get(0).id(),
                        BlueprintPinDirection.OUTPUT, "int", BlueprintPinCardinality.ONE)));
        assertTrue(codes(BlueprintRegistryGraphValidator.validate(graph(List.of(wrongCardinality), List.of()), registry))
                .contains(BlueprintDiagnosticCodes.INSTANCE_PIN_CARDINALITY_MISMATCH));
    }

    @Test
    void requiredInputsAndDefinitionCardinalityAreEnforced() {
        BlueprintNodeRegistry registry = BlueprintNodeRegistry.withBuiltins();
        BlueprintNodeTypeDefinition addition = registry.lookup("powerup:math/add").orElseThrow();
        BlueprintNode missingInputs = instance("add", addition);
        BlueprintValidationResult required = BlueprintRegistryGraphValidator.validate(
                graph(List.of(missingInputs), List.of()), registry);
        assertTrue(codes(required).contains(BlueprintDiagnosticCodes.REQUIRED_INPUT_MISSING));

        BlueprintNodeRegistry cardinalityRegistry = new BlueprintNodeRegistry();
        cardinalityRegistry.register(definition("powerup:test/single-source", List.of(), List.of(
                pinDefinition("result", BlueprintPinDirection.OUTPUT, "int",
                        BlueprintPinDefinitionCardinality.SINGLE, false, null, BlueprintPinKind.DATA))));
        cardinalityRegistry.register(definition("powerup:test/single-destination", List.of(
                pinDefinition("a", BlueprintPinDirection.INPUT, "int",
                        BlueprintPinDefinitionCardinality.SINGLE, true, null, BlueprintPinKind.DATA)), List.of()));
        BlueprintNode source = instance("source", cardinalityRegistry.lookup("powerup:test/single-source").orElseThrow());
        BlueprintNode firstDestination = instance("destination-a",
                cardinalityRegistry.lookup("powerup:test/single-destination").orElseThrow());
        BlueprintNode secondDestination = instance("destination-b",
                cardinalityRegistry.lookup("powerup:test/single-destination").orElseThrow());
        BlueprintGraph multipleOutputs = graph(List.of(source, firstDestination, secondDestination), List.of(
                connection("connection-1", "source", "result", "destination-a", "a"),
                connection("connection-2", "source", "result", "destination-b", "a")));
        assertTrue(codes(BlueprintRegistryGraphValidator.validate(multipleOutputs, cardinalityRegistry))
                .contains(BlueprintDiagnosticCodes.CARDINALITY_VIOLATION));
    }

    @Test
    void conversionsAreExplicitAndM17RemainsStrict() {
        BlueprintNodeRegistry registry = new BlueprintNodeRegistry();
        BlueprintNodeTypeDefinition sourceDefinition = definition("powerup:test/source", List.of(),
                List.of(pinDefinition("out", BlueprintPinDirection.OUTPUT, "int",
                        BlueprintPinDefinitionCardinality.SINGLE, false, null, BlueprintPinKind.DATA)));
        BlueprintNodeTypeDefinition destinationDefinition = definition("powerup:test/destination",
                List.of(pinDefinition("in", BlueprintPinDirection.INPUT, "long",
                        BlueprintPinDefinitionCardinality.SINGLE, true, null, BlueprintPinKind.DATA)), List.of());
        registry.register(sourceDefinition);
        registry.register(destinationDefinition);
        BlueprintGraph graph = graph(List.of(instance("source", sourceDefinition), instance("destination",
                destinationDefinition)), List.of(connection("connection-1", "source", "out", "destination", "in")));

        assertTrue(codes(BlueprintGraphValidator.validate(graph)).contains(BlueprintDiagnosticCodes.INCOMPATIBLE_DATA_TYPES));
        assertTrue(codes(BlueprintRegistryGraphValidator.validate(graph, registry))
                .contains(BlueprintDiagnosticCodes.INCOMPATIBLE_DATA_TYPES));
        BlueprintPinTypeSystem converted = BlueprintPinTypeSystem.exact().withConversion("int", "long");
        assertTrue(BlueprintRegistryGraphValidator.validate(graph, registry, converted).isValid());
    }

    @Test
    void dataAndExecutionFlowConnectionsAreRejected() {
        BlueprintNodeRegistry registry = new BlueprintNodeRegistry();
        BlueprintNodeTypeDefinition sourceDefinition = definition("powerup:test/data-source", List.of(),
                List.of(pinDefinition("out", BlueprintPinDirection.OUTPUT, "int",
                        BlueprintPinDefinitionCardinality.SINGLE, false, null, BlueprintPinKind.DATA)));
        BlueprintNodeTypeDefinition destinationDefinition = definition("powerup:test/flow-destination",
                List.of(pinDefinition("exec-in", BlueprintPinDirection.INPUT, BlueprintPinTypeSystem.EXECUTION_FLOW_TYPE,
                        BlueprintPinDefinitionCardinality.SINGLE, true, null, BlueprintPinKind.EXECUTION_FLOW)), List.of());
        registry.register(sourceDefinition);
        registry.register(destinationDefinition);
        BlueprintGraph graph = graph(List.of(instance("source", sourceDefinition), instance("destination",
                destinationDefinition)), List.of(connection("connection-1", "source", "out", "destination", "exec-in")));

        assertTrue(codes(BlueprintRegistryGraphValidator.validate(graph, registry))
                .contains(BlueprintDiagnosticCodes.INCOMPATIBLE_PIN_KINDS));
    }

    @Test
    void semanticValidationIsDeterministicAndImmutable() {
        BlueprintNodeRegistry registry = BlueprintNodeRegistry.withBuiltins();
        BlueprintNode first = new BlueprintNode(BlueprintIdentifier.of("node-a"), "powerup:unknown/a",
                BlueprintVersion.V1_0, BlueprintPosition.of(0, 0), BlueprintMetadata.empty(), List.of());
        BlueprintNode second = new BlueprintNode(BlueprintIdentifier.of("node-b"), "powerup:unknown/b",
                BlueprintVersion.V1_0, BlueprintPosition.of(0, 0), BlueprintMetadata.empty(), List.of());
        BlueprintValidationResult firstResult = BlueprintRegistryGraphValidator.validate(
                graph(List.of(second, first), List.of()), registry);
        BlueprintValidationResult secondResult = BlueprintRegistryGraphValidator.validate(
                graph(List.of(first, second), List.of()), registry);
        assertEquals(firstResult.diagnostics(), secondResult.diagnostics());
        assertThrows(UnsupportedOperationException.class,
                () -> firstResult.diagnostics().add(firstResult.diagnostics().get(0)));
    }

    private static BlueprintGraph graph(List<BlueprintNode> nodes, List<BlueprintConnection> connections) {
        return new BlueprintGraph(BlueprintIdentifier.of("graph-1"), BlueprintVersion.V1_0, BlueprintMetadata.empty(),
                nodes, connections);
    }

    private static BlueprintNode instance(String nodeId, BlueprintNodeTypeDefinition definition) {
        List<BlueprintPin> pins = definition.pins().stream().map(pin -> new BlueprintPin(pin.id(), pin.direction(),
                pin.dataType(), pin.graphCardinality())).toList();
        return new BlueprintNode(BlueprintIdentifier.of(nodeId), definition.typeId().value(), definition.version(),
                BlueprintPosition.of(0, 0), BlueprintMetadata.empty(), pins);
    }

    private static BlueprintNodeTypeDefinition definition(String typeId, List<BlueprintPinDefinition> inputs,
                                                           List<BlueprintPinDefinition> outputs) {
        return new BlueprintNodeTypeDefinition(BlueprintTypeIdentifier.of(typeId), BlueprintVersion.V1_0, "Test node",
                "Test definition", BlueprintNodeCategory.MATH, BlueprintNodeBehavior.PURE, inputs, outputs,
                BlueprintMetadata.empty(), BlueprintMetadata.empty());
    }

    private static BlueprintPinDefinition pinDefinition(String id, BlueprintPinDirection direction, String dataType,
                                                         BlueprintPinDefinitionCardinality cardinality, boolean required,
                                                         String defaultValue, BlueprintPinKind kind) {
        return new BlueprintPinDefinition(BlueprintIdentifier.of(id), id, direction, dataType, cardinality, required,
                defaultValue, kind);
    }

    private static BlueprintConnection connection(String id, String sourceNode, String sourcePin,
                                                   String destinationNode, String destinationPin) {
        return new BlueprintConnection(BlueprintIdentifier.of(id), BlueprintIdentifier.of(sourceNode),
                BlueprintIdentifier.of(sourcePin), BlueprintIdentifier.of(destinationNode),
                BlueprintIdentifier.of(destinationPin));
    }

    private static List<String> codes(BlueprintValidationResult result) {
        return result.diagnostics().stream().map(BlueprintDiagnostic::code).toList();
    }
}
