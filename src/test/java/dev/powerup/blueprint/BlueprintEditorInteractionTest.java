package dev.powerup.blueprint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.blueprint.editor.BlueprintEditor;
import dev.powerup.blueprint.editor.BlueprintViewport;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class BlueprintEditorInteractionTest {
    @Test
    void multiSelectionMoveAndDeleteAreAtomicHistoryEntries() {
        BlueprintEditor editor = BlueprintEditor.createDefault("graph-multi", BlueprintNodeRegistry.withBuiltins());
        assertTrue(editor.addNode("powerup:constant/integer", BlueprintPosition.of(20, 80), null).isSuccess());
        assertTrue(editor.addNode("powerup:constant/boolean", BlueprintPosition.of(220, 80), null).isSuccess());
        Set<String> selected = editor.graph().nodes().stream()
                .filter(node -> node.nodeType().startsWith("powerup:constant/"))
                .map(node -> node.id().value()).collect(Collectors.toSet());
        assertEquals(2, selected.size());
        String integerId = id(editor, "powerup:constant/integer");
        String booleanId = id(editor, "powerup:constant/boolean");
        assertTrue(editor.selectNodes(selected).isSuccess());
        assertEquals(selected, editor.state().selectedNodeIds());
        assertTrue(editor.moveNodes(Map.of(integerId, BlueprintPosition.of(40, 100),
                booleanId, BlueprintPosition.of(240, 100))).isSuccess());
        assertTrue(editor.undo().isSuccess());
        assertEquals(20, position(editor, integerId).x(), 0.0001);
        assertEquals(220, position(editor, booleanId).x(), 0.0001);
        assertTrue(editor.redo().isSuccess());
        assertEquals(40, position(editor, integerId).x(), 0.0001);
        assertEquals(240, position(editor, booleanId).x(), 0.0001);
        assertTrue(editor.removeNodes(selected).isSuccess());
        assertEquals(2, editor.graph().nodes().size());
        assertTrue(editor.undo().isSuccess());
        assertEquals(4, editor.graph().nodes().size());
    }

    @Test
    void cursorZoomAndConnectionProbeDoNotMutateGraph() {
        BlueprintEditor editor = BlueprintEditor.empty("graph-view", BlueprintNodeRegistry.withBuiltins());
        BlueprintViewport before = editor.state().viewport();
        assertTrue(editor.zoomAt(1.5, 150, 120, 100, 80).isSuccess());
        BlueprintViewport after = editor.state().viewport();
        double beforeWorldX = before.x() + (150 - 100) / before.zoom();
        double beforeWorldY = before.y() + (120 - 80) / before.zoom();
        double afterWorldX = after.x() + (150 - 100) / after.zoom();
        double afterWorldY = after.y() + (120 - 80) / after.zoom();
        assertEquals(beforeWorldX, afterWorldX, 0.0001);
        assertEquals(beforeWorldY, afterWorldY, 0.0001);
        assertTrue(editor.addNode("entry", "powerup:control/entry", BlueprintPosition.of(0, 0), null).isSuccess());
        assertTrue(editor.addNode("end", "powerup:control/end", BlueprintPosition.of(300, 0), null).isSuccess());
        assertTrue(editor.addNode("constant", "powerup:constant/integer", BlueprintPosition.of(0, 200), null).isSuccess());
        BlueprintGraph beforeProbe = editor.graph();
        assertTrue(editor.canConnect("entry", "exec-out", "end", "exec-in"));
        assertFalse(editor.canConnect("constant", "value", "end", "exec-in"));
        assertEquals(beforeProbe, editor.graph());
        assertTrue(editor.connect("entry", "exec-out", "end", "exec-in").isSuccess());
        assertFalse(editor.canConnect("entry", "exec-out", "end", "exec-in"));
        assertEquals(beforeProbe.connections().size() + 1, editor.graph().connections().size());
    }

    private static String id(BlueprintEditor editor, String type) {
        return editor.graph().nodes().stream().filter(node -> node.nodeType().equals(type)).findFirst().orElseThrow()
                .id().value();
    }

    private static BlueprintPosition position(BlueprintEditor editor, String id) {
        return editor.graph().nodes().stream().filter(node -> node.id().value().equals(id)).findFirst().orElseThrow().position();
    }
}
