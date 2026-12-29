package dev.powerup.blueprint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BlueprintGraphValidatorTest {
    @Test
    void validGraphAndCyclesPassStructuralValidation() {
        assertTrue(BlueprintGraphValidator.validate(validGraph()).isValid());

        BlueprintNode first = node("node-a", List.of(
                pin("a-out", BlueprintPinDirection.OUTPUT, "int", BlueprintPinCardinality.MANY),
                pin("a-in", BlueprintPinDirection.INPUT, "int", BlueprintPinCardinality.ZERO_OR_ONE)));
        BlueprintNode second = node("node-b", List.of(
                pin("b-out", BlueprintPinDirection.OUTPUT, "int", BlueprintPinCardinality.MANY),
                pin("b-in", BlueprintPinDirection.INPUT, "int", BlueprintPinCardinality.ZERO_OR_ONE)));
        BlueprintGraph cycle = graph(List.of(first, second), List.of(
                connection("connection-1", "node-a", "a-out", "node-b", "b-in"),
                connection("connection-2", "node-b", "b-out", "node-a", "a-in")));

        assertTrue(BlueprintGraphValidator.validate(cycle).isValid());
    }

    @Test
    void missingReferencesAndOwnershipMismatchesAreDiagnosed() {
        BlueprintNode first = node("node-a", List.of(
                pin("a-out", BlueprintPinDirection.OUTPUT, "int", BlueprintPinCardinality.MANY)));
        BlueprintNode second = node("node-b", List.of(
                pin("b-in", BlueprintPinDirection.INPUT, "int", BlueprintPinCardinality.ZERO_OR_ONE)));
        BlueprintGraph graph = graph(List.of(first, second), List.of(
                connection("connection-1", "node-a", "a-out", "missing-node", "missing-pin"),
                connection("connection-2", "node-a", "b-in", "node-b", "b-in"),
                connection("connection-3", "node-a", "missing-source", "node-b", "b-in")));

        List<String> codes = codes(BlueprintGraphValidator.validate(graph));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.MISSING_NODE_REFERENCE));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.MISSING_PIN_REFERENCE));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.PIN_OWNERSHIP_MISMATCH));
    }

    @Test
    void directionAndDataTypeIncompatibilitiesAreDiagnosed() {
        BlueprintNode first = node("node-a", List.of(
                pin("a-in", BlueprintPinDirection.INPUT, "int", BlueprintPinCardinality.ZERO_OR_ONE)));
        BlueprintNode second = node("node-b", List.of(
                pin("b-out", BlueprintPinDirection.OUTPUT, "string", BlueprintPinCardinality.MANY)));
        BlueprintGraph graph = graph(List.of(first, second), List.of(
                connection("connection-1", "node-a", "a-in", "node-b", "b-out")));

        List<String> codes = codes(BlueprintGraphValidator.validate(graph));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.INVALID_CONNECTION_DIRECTION));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.INCOMPATIBLE_DATA_TYPES));
    }

    @Test
    void connectionCardinalityViolationsAreDiagnosed() {
        BlueprintNode source = node("node-a", List.of(
                pin("a-out", BlueprintPinDirection.OUTPUT, "int", BlueprintPinCardinality.ONE)));
        BlueprintNode destination = node("node-b", List.of(
                pin("b-in-1", BlueprintPinDirection.INPUT, "int", BlueprintPinCardinality.ONE),
                pin("b-in-2", BlueprintPinDirection.INPUT, "int", BlueprintPinCardinality.ONE),
                pin("b-in-unused", BlueprintPinDirection.INPUT, "int", BlueprintPinCardinality.ONE)));
        BlueprintGraph graph = graph(List.of(source, destination), List.of(
                connection("connection-1", "node-a", "a-out", "node-b", "b-in-1"),
                connection("connection-2", "node-a", "a-out", "node-b", "b-in-2")));

        BlueprintValidationResult result = BlueprintGraphValidator.validate(graph);
        assertTrue(codes(result).contains(BlueprintDiagnosticCodes.CARDINALITY_VIOLATION));
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.code().equals(BlueprintDiagnosticCodes.CARDINALITY_VIOLATION)
                        && diagnostic.context().contains("pin=a-out")));
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.code().equals(BlueprintDiagnosticCodes.CARDINALITY_VIOLATION)
                        && diagnostic.context().contains("pin=b-in-unused")));
    }

    @Test
    void duplicateIdentifiersAndDuplicateEdgesAreDiagnosed() {
        BlueprintNode first = node("node-a", List.of(
                pin("shared-pin", BlueprintPinDirection.OUTPUT, "int", BlueprintPinCardinality.MANY)));
        BlueprintNode duplicate = node("node-a", List.of(
                pin("shared-pin", BlueprintPinDirection.OUTPUT, "int", BlueprintPinCardinality.MANY)));
        BlueprintNode destination = node("node-b", List.of(
                pin("other-in", BlueprintPinDirection.INPUT, "int", BlueprintPinCardinality.ZERO_OR_ONE)));
        BlueprintGraph graph = graph(List.of(first, duplicate, destination), List.of(
                connection("connection-1", "node-a", "shared-pin", "node-b", "other-in"),
                connection("connection-1", "node-a", "shared-pin", "node-b", "other-in"),
                connection("connection-2", "node-a", "shared-pin", "node-b", "other-in")));

        List<String> codes = codes(BlueprintGraphValidator.validate(graph));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.DUPLICATE_NODE_IDENTIFIER));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.DUPLICATE_PIN_IDENTIFIER));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.DUPLICATE_CONNECTION_IDENTIFIER));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.DUPLICATE_CONNECTION));
    }

    @Test
    void invalidIdentifiersTypesVersionsMetadataAndPositionsAreDiagnosed() {
        Map<String, String> badMetadata = new HashMap<>();
        badMetadata.put("", "value");
        badMetadata.put("null-value", null);
        BlueprintMetadata metadata = new BlueprintMetadata(badMetadata);
        BlueprintGraph graph = new BlueprintGraph(BlueprintIdentifier.of(""), new BlueprintVersion(0, 0), metadata,
                List.of(new BlueprintNode(BlueprintIdentifier.of("bad id"), "", new BlueprintVersion(0, 0),
                        BlueprintPosition.of(Double.NaN, 0), metadata,
                        List.of(new BlueprintPin(BlueprintIdentifier.of(""), null, "bad type", null)))), List.of());

        List<String> codes = codes(BlueprintGraphValidator.validate(graph));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.INVALID_GRAPH_IDENTIFIER));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.INVALID_NODE_IDENTIFIER));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.INVALID_PIN_IDENTIFIER));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.INVALID_NODE_TYPE));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.INVALID_DATA_TYPE));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.INVALID_VERSION));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.INVALID_DIRECTION));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.INVALID_CARDINALITY));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.INVALID_METADATA));
        assertTrue(codes.contains(BlueprintDiagnosticCodes.INVALID_POSITION));
    }

    @Test
    void resourceLimitsAndExactBoundariesAreEnforced() {
        assertTrue(BlueprintGraphValidator.validate(validGraph(), limits(2, 3, 2, 1)).isValid());
        assertTrue(codes(BlueprintGraphValidator.validate(validGraph(), limits(1, 3, 2, 1)))
                .contains(BlueprintDiagnosticCodes.LIMIT_EXCEEDED));
        assertTrue(codes(BlueprintGraphValidator.validate(validGraph(), limits(2, 2, 2, 1)))
                .contains(BlueprintDiagnosticCodes.LIMIT_EXCEEDED));
        assertTrue(codes(BlueprintGraphValidator.validate(validGraph(), limits(2, 3, 1, 1)))
                .contains(BlueprintDiagnosticCodes.LIMIT_EXCEEDED));
        assertTrue(codes(BlueprintGraphValidator.validate(validGraph(), limits(2, 3, 2, 0)))
                .contains(BlueprintDiagnosticCodes.LIMIT_EXCEEDED));
    }

    @Test
    void metadataAndPositionLimitsAreEnforced() {
        BlueprintValidationLimits tight = new BlueprintValidationLimits(10, 4, 4, 4, 4, 0, 1, 1, 64, 64, 1);
        BlueprintNode node = new BlueprintNode(BlueprintIdentifier.of("node-a"), "math.add", BlueprintVersion.V1_0,
                BlueprintPosition.of(2, 0), new BlueprintMetadata(Map.of("key", "value")), List.of());
        BlueprintGraph graph = new BlueprintGraph(BlueprintIdentifier.of("graph-1"), BlueprintVersion.V1_0,
                BlueprintMetadata.empty(), List.of(node), List.of());

        BlueprintValidationResult result = BlueprintGraphValidator.validate(graph, tight);
        assertTrue(codes(result).contains(BlueprintDiagnosticCodes.LIMIT_EXCEEDED));
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.context().contains("resource=metadataEntries")));
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.context().contains("resource=metadataKeyBytes")));
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.context().contains("resource=metadataValueBytes")));
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.context().contains("resource=positionCoordinate")));
    }

    @Test
    void duplicateGraphIdentifiersAndGraphLimitsAreDiagnosed() {
        BlueprintValidationResult duplicate = BlueprintGraphValidator.validateGraphs(
                List.of(validGraph(), validGraph()));
        assertTrue(codes(duplicate).contains(BlueprintDiagnosticCodes.DUPLICATE_GRAPH_IDENTIFIER));

        BlueprintValidationLimits oneGraph = new BlueprintValidationLimits(1, 10, 10, 10, 10, 16, 256, 256, 64,
                256, 1_000);
        assertTrue(codes(BlueprintGraphValidator.validateGraphs(List.of(validGraph(), validGraph()), oneGraph))
                .contains(BlueprintDiagnosticCodes.LIMIT_EXCEEDED));
    }

    @Test
    void validationResultsAreDeterministicAndImmutable() {
        BlueprintNode first = node("node-a", List.of());
        BlueprintNode second = node("node-b", List.of());
        BlueprintConnection firstConnection = connection("connection-1", "node-a", "missing-a", "node-b", "missing-b");
        BlueprintConnection secondConnection = connection("connection-2", "node-b", "missing-c", "node-a", "missing-d");
        BlueprintGraph firstGraph = graph(List.of(second, first), List.of(secondConnection, firstConnection));
        BlueprintGraph secondGraph = graph(List.of(first, second), List.of(firstConnection, secondConnection));

        BlueprintValidationResult firstResult = BlueprintGraphValidator.validate(firstGraph);
        BlueprintValidationResult secondResult = BlueprintGraphValidator.validate(secondGraph);
        assertEquals(firstResult.diagnostics(), secondResult.diagnostics());
        assertThrows(UnsupportedOperationException.class,
                () -> firstResult.diagnostics().add(firstResult.diagnostics().get(0)));
    }

    private static BlueprintGraph validGraph() {
        BlueprintNode source = node("node-a", List.of(
                pin("source-out", BlueprintPinDirection.OUTPUT, "int", BlueprintPinCardinality.MANY)));
        BlueprintNode destination = node("node-b", List.of(
                pin("destination-in", BlueprintPinDirection.INPUT, "int", BlueprintPinCardinality.ZERO_OR_ONE),
                pin("destination-out", BlueprintPinDirection.OUTPUT, "int", BlueprintPinCardinality.MANY)));
        return graph(List.of(destination, source), List.of(
                connection("connection-1", "node-a", "source-out", "node-b", "destination-in")));
    }

    private static BlueprintGraph graph(List<BlueprintNode> nodes, List<BlueprintConnection> connections) {
        return new BlueprintGraph(BlueprintIdentifier.of("graph-1"), BlueprintVersion.V1_0,
                BlueprintMetadata.empty(), nodes, connections);
    }

    private static BlueprintNode node(String id, List<BlueprintPin> pins) {
        return new BlueprintNode(BlueprintIdentifier.of(id), "math.add", BlueprintVersion.V1_0,
                BlueprintPosition.of(0, 0), BlueprintMetadata.empty(), pins);
    }

    private static BlueprintPin pin(String id, BlueprintPinDirection direction, String dataType,
                                    BlueprintPinCardinality cardinality) {
        return new BlueprintPin(BlueprintIdentifier.of(id), direction, dataType, cardinality);
    }

    private static BlueprintConnection connection(String id, String sourceNode, String sourcePin,
                                                   String destinationNode, String destinationPin) {
        return new BlueprintConnection(BlueprintIdentifier.of(id), BlueprintIdentifier.of(sourceNode),
                BlueprintIdentifier.of(sourcePin), BlueprintIdentifier.of(destinationNode),
                BlueprintIdentifier.of(destinationPin));
    }

    private static BlueprintValidationLimits limits(int maxNodes, int maxPins, int maxPinsPerNode,
                                                     int maxConnections) {
        return new BlueprintValidationLimits(10, maxNodes, maxPins, maxPinsPerNode, maxConnections, 16, 256, 256,
                64, 256, 1_000);
    }

    private static List<String> codes(BlueprintValidationResult result) {
        return result.diagnostics().stream().map(BlueprintDiagnostic::code).toList();
    }
}
