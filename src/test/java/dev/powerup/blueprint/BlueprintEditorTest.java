package dev.powerup.blueprint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.blueprint.editor.BlueprintEditor;
import dev.powerup.blueprint.editor.BlueprintEditorOperationResult;
import dev.powerup.blueprint.editor.BlueprintEditorState;
import dev.powerup.blueprint.editor.BlueprintGraphCodec;
import dev.powerup.blueprint.editor.BlueprintGraphCodecException;
import dev.powerup.blueprint.editor.BlueprintGraphCodecLimits;
import dev.powerup.blueprint.editor.BlueprintGraphDecodeResult;
import dev.powerup.blueprint.editor.BlueprintPinRef;
import dev.powerup.blueprint.editor.BlueprintViewport;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BlueprintEditorTest {
    @Test
    void editingConnectionsConfigurationAndUndoRedoPreserveSnapshots() {
        BlueprintEditor editor = BlueprintEditor.createDefault("graph-editor", BlueprintNodeRegistry.withBuiltins());
        BlueprintEditorOperationResult added = editor.addNode("powerup:constant/integer", BlueprintPosition.of(20, 80), null);
        assertTrue(added.isSuccess(), () -> added.diagnostics().toString());
        String constantId = added.graphOrThrow().nodes().stream().filter(node -> node.nodeType().equals("powerup:constant/integer"))
                .findFirst().orElseThrow().id().value();
        assertTrue(editor.updateConstantValue(constantId, "42").isSuccess());
        assertTrue(editor.moveNode(constantId, 30, 90).isSuccess());
        assertEquals(30, editor.graph().nodes().stream().filter(node -> node.id().value().equals(constantId))
                .findFirst().orElseThrow().position().x());
        assertTrue(editor.state().dirty());
        assertTrue(editor.undo().isSuccess());
        assertEquals(20, editor.graph().nodes().stream().filter(node -> node.id().value().equals(constantId))
                .findFirst().orElseThrow().position().x());
        assertTrue(editor.redo().isSuccess());
        assertEquals(30, editor.graph().nodes().stream().filter(node -> node.id().value().equals(constantId))
                .findFirst().orElseThrow().position().x());
        assertTrue(editor.markSaved().isSuccess());
        assertFalse(editor.state().dirty());
        assertTrue(editor.selectNode(constantId).isSuccess());
        assertEquals(Set.of(constantId), editor.state().selectedNodeIds());
        assertThrows(UnsupportedOperationException.class, () -> editor.state().selectedNodeIds().add("other"));
        assertTrue(editor.beginConnection(constantId, "value").isSuccess());
        assertEquals(new BlueprintPinRef(constantId, "value"), editor.state().pendingConnection());
        assertTrue(editor.cancelPendingConnection().isSuccess());
    }

    @Test
    void connectionValidationAndNodeDeletionAreSafe() {
        BlueprintEditor editor = BlueprintEditor.createDefault("graph-connections", BlueprintNodeRegistry.withBuiltins());
        BlueprintNodeRegistry registry = BlueprintNodeRegistry.withBuiltins();
        BlueprintNode first = node("first", registry.lookup("powerup:constant/integer").orElseThrow(), "1");
        BlueprintNode second = node("second", registry.lookup("powerup:constant/integer").orElseThrow(), "2");
        BlueprintNode addition = node("addition", registry.lookup("powerup:math/add").orElseThrow(), null);
        BlueprintGraph graph = new BlueprintGraph(BlueprintIdentifier.of("graph-connections"), BlueprintVersion.V1_0,
                BlueprintMetadata.empty(), List.of(first, second, addition), List.of());
        editor = new BlueprintEditor(graph, registry);
        assertTrue(editor.connect("first", "value", "addition", "a").isSuccess());
        assertTrue(editor.connect("second", "value", "addition", "b").isSuccess());
        assertFalse(editor.connect("first", "value", "addition", "a").isSuccess());
        assertFalse(editor.connect("first", "value", "addition", "b").isSuccess());
        assertTrue(editor.disconnectPins("first", "value", "addition", "a").isSuccess());
        assertTrue(editor.connect("first", "value", "addition", "a").isSuccess());
        assertTrue(editor.removeNode("addition").isSuccess());
        assertTrue(editor.graph().connections().isEmpty());
        assertFalse(editor.connect("first", "value", "addition", "a").isSuccess());
    }

    @Test
    void invalidOperationsReturnDiagnosticsWithoutPublishingGraph() {
        BlueprintEditor editor = BlueprintEditor.empty("graph-invalid", BlueprintNodeRegistry.withBuiltins());
        BlueprintEditorOperationResult unknown = editor.addNode("powerup:unknown/node", BlueprintPosition.of(0, 0), null);
        assertFalse(unknown.isSuccess());
        assertTrue(unknown.graph().isEmpty());
        assertFalse(unknown.diagnostics().isEmpty());
        assertTrue(editor.graph().nodes().isEmpty());
        assertFalse(editor.addNode("bad id", "powerup:constant/integer", BlueprintPosition.of(0, 0), null).isSuccess());
        assertFalse(editor.zoom(-1).isSuccess());
        assertEquals(new BlueprintViewport(0, 0, 1), editor.state().viewport());
        assertFalse(editor.undo().isSuccess());
        assertFalse(editor.redo().isSuccess());
    }

    @Test
    void codecRoundTripsDeterministicallyAndRejectsCorruption() {
        BlueprintGraph graph = BlueprintEditor.createDefault("graph-codec", BlueprintNodeRegistry.withBuiltins()).graph();
        byte[] first = BlueprintGraphCodec.encode(graph);
        byte[] second = BlueprintGraphCodec.encode(graph);
        assertEquals(java.util.Arrays.toString(first), java.util.Arrays.toString(second));
        BlueprintGraph decoded = BlueprintGraphCodec.decode(first, BlueprintNodeRegistry.withBuiltins());
        assertEquals(graph, decoded);
        byte[] corrupted = first.clone();
        corrupted[corrupted.length - 1] ^= 1;
        BlueprintGraphDecodeResult result = BlueprintGraphCodec.tryDecode(corrupted);
        assertFalse(result.isSuccess());
        assertThrows(BlueprintGraphCodecException.class, () -> BlueprintGraphCodec.decode(corrupted));
        byte[] truncated = java.util.Arrays.copyOf(first, first.length - 1);
        assertFalse(BlueprintGraphCodec.tryDecode(truncated).isSuccess());
        assertFalse(BlueprintGraphCodec.tryDecode(new byte[3]).isSuccess());
    }

    @Test
    void codecValidatesIdentifiersAndUnknownTypesAfterLoading() {
        BlueprintGraph graph = BlueprintEditor.createDefault("graph-codec-validation", BlueprintNodeRegistry.withBuiltins()).graph();
        byte[] encoded = BlueprintGraphCodec.encode(graph);
        BlueprintGraph unknown = new BlueprintGraph(graph.id(), graph.version(), graph.metadata(), List.of(
                new BlueprintNode(BlueprintIdentifier.of("unknown"), "powerup:unknown/node", BlueprintVersion.V1_0,
                        BlueprintPosition.of(0, 0), BlueprintMetadata.empty(), List.of())), List.of());
        byte[] unknownEncoded = BlueprintGraphCodec.encode(unknown);
        assertFalse(BlueprintGraphCodec.tryDecode(unknownEncoded, BlueprintNodeRegistry.withBuiltins()).isSuccess());
        assertTrue(BlueprintGraphCodec.tryDecode(unknownEncoded).isSuccess());
        assertTrue(BlueprintGraphCodec.tryDecode(encoded, BlueprintNodeRegistry.withBuiltins()).isSuccess());
    }

    @Test
    void maliciousNodeCountIsRejectedBeforeAllocation() {
        BlueprintGraph graph = BlueprintEditor.empty("graph-codec-count", BlueprintNodeRegistry.withBuiltins()).graph();
        byte[] malformed = BlueprintGraphCodec.encode(graph);
        int idLength = (malformed[24] & 0xFF) << 8 | malformed[25] & 0xFF;
        int nodeCountOffset = 24 + 2 + idLength + 4 + 2;
        putInt(malformed, nodeCountOffset, Integer.MAX_VALUE);
        repairGraphCrcs(malformed);
        BlueprintGraphCodecLimits limits = new BlueprintGraphCodecLimits(malformed.length, Integer.MAX_VALUE,
                512, 2_048, 64, 4_096, 1_000_000);
        BlueprintGraphDecodeResult result = BlueprintGraphCodec.tryDecode(malformed, limits, null);
        assertFalse(result.isSuccess());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("GRAPH_CODEC_LIMIT")));
    }

    private static void repairGraphCrcs(byte[] record) {
        java.util.zip.CRC32 payload = new java.util.zip.CRC32();
        payload.update(record, 24, record.length - 28);
        putInt(record, 16, (int) payload.getValue());
        java.util.zip.CRC32 footer = new java.util.zip.CRC32();
        footer.update(record, 0, record.length - 4);
        putInt(record, record.length - 4, (int) footer.getValue());
    }

    private static void putInt(byte[] target, int offset, int value) {
        target[offset] = (byte) (value >>> 24);
        target[offset + 1] = (byte) (value >>> 16);
        target[offset + 2] = (byte) (value >>> 8);
        target[offset + 3] = (byte) value;
    }

    private static BlueprintNode node(String id, BlueprintNodeTypeDefinition definition, String value) {
        BlueprintMetadata metadata = value == null ? BlueprintMetadata.empty()
                : new BlueprintMetadata(java.util.Map.of("value", value));
        List<BlueprintPin> pins = definition.pins().stream().map(pin -> new BlueprintPin(pin.id(), pin.direction(),
                pin.dataType(), pin.graphCardinality())).toList();
        return new BlueprintNode(BlueprintIdentifier.of(id), definition.typeId().value(), definition.version(),
                BlueprintPosition.of(0, 0), metadata, pins);
    }
}
