package dev.powerup.blueprint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BlueprintGraphModelTest {
    @Test
    void validGraphConstructionUsesStableSortedCopies() {
        Map<String, String> metadataValues = new HashMap<>();
        metadataValues.put("z", "last");
        metadataValues.put("a", "first");
        BlueprintMetadata metadata = new BlueprintMetadata(metadataValues);
        BlueprintNode second = node("node-b", List.of(
                pin("pin-b", BlueprintPinDirection.OUTPUT, "int", BlueprintPinCardinality.MANY),
                pin("pin-a", BlueprintPinDirection.INPUT, "int", BlueprintPinCardinality.ZERO_OR_ONE)));
        BlueprintNode first = node("node-a", List.of(
                pin("pin-c", BlueprintPinDirection.OUTPUT, "int", BlueprintPinCardinality.MANY)));
        BlueprintConnection secondConnection = connection("connection-b", "node-b", "pin-b", "node-a", "pin-c");
        BlueprintConnection firstConnection = connection("connection-a", "node-a", "pin-c", "node-b", "pin-a");
        List<BlueprintNode> nodes = new ArrayList<>(List.of(second, first));
        List<BlueprintConnection> connections = new ArrayList<>(List.of(secondConnection, firstConnection));

        BlueprintGraph graph = new BlueprintGraph(BlueprintIdentifier.of("graph-1"), BlueprintVersion.V1_0,
                metadata, nodes, connections);

        assertEquals(List.of("node-a", "node-b"), graph.nodes().stream().map(node -> node.id().value()).toList());
        assertEquals(List.of("pin-a", "pin-b"),
                graph.nodes().get(1).pins().stream().map(pin -> pin.id().value()).toList());
        assertEquals(List.of("connection-a", "connection-b"),
                graph.connections().stream().map(connection -> connection.id().value()).toList());
        assertEquals(List.of("a", "z"), List.copyOf(graph.metadata().entries().keySet()));
        nodes.clear();
        connections.clear();
        assertEquals(2, graph.nodes().size());
        assertEquals(2, graph.connections().size());
    }

    @Test
    void collectionsAreImmutableAndDefensivelyCopied() {
        Map<String, String> metadataValues = new HashMap<>();
        metadataValues.put("key", "value");
        List<BlueprintPin> pins = new ArrayList<>(List.of(
                pin("pin-a", BlueprintPinDirection.OUTPUT, "int", BlueprintPinCardinality.MANY)));
        BlueprintNode node = new BlueprintNode(BlueprintIdentifier.of("node-a"), "math.add", BlueprintVersion.V1_0,
                BlueprintPosition.of(0, 0), new BlueprintMetadata(metadataValues), pins);
        List<BlueprintNode> nodes = new ArrayList<>(List.of(node));
        BlueprintGraph graph = new BlueprintGraph(BlueprintIdentifier.of("graph-1"), BlueprintVersion.V1_0,
                BlueprintMetadata.empty(), nodes, List.of());

        metadataValues.put("other", "changed");
        pins.clear();
        nodes.clear();

        assertEquals(1, graph.nodes().size());
        assertEquals(1, graph.nodes().get(0).pins().size());
        assertEquals(1, graph.nodes().get(0).metadata().entries().size());
        assertThrows(UnsupportedOperationException.class, () -> graph.nodes().add(node));
        assertThrows(UnsupportedOperationException.class, () -> graph.nodes().get(0).pins().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> graph.nodes().get(0).metadata().entries().put("x", "y"));
    }

    @Test
    void identifiersVersionsAndPositionsRetainStableValues() {
        BlueprintIdentifier identifier = BlueprintIdentifier.of("graph-1");
        assertEquals("graph-1", identifier.value());
        assertEquals("graph-1", identifier.toString());
        assertTrue(identifier.isValid());
        assertFalse(BlueprintIdentifier.of("").isValid());
        assertFalse(BlueprintIdentifier.of("bad identifier").isValid());
        assertTrue(BlueprintVersion.V1_0.isValid());
        assertFalse(new BlueprintVersion(0, 0).isValid());
        assertTrue(BlueprintPosition.of(1.5, -2).isFinite());
        assertFalse(BlueprintPosition.of(Double.NaN, 0).isFinite());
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
}
