package dev.powerup.integration.neoforge.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.blueprint.BlueprintNode;
import dev.powerup.blueprint.BlueprintNodeRegistry;
import dev.powerup.blueprint.BlueprintPosition;
import dev.powerup.blueprint.editor.BlueprintCanvasTransform;
import dev.powerup.blueprint.editor.BlueprintEditor;
import dev.powerup.blueprint.editor.BlueprintEditorLayout;
import dev.powerup.blueprint.editor.BlueprintEditorOperationResult;
import dev.powerup.blueprint.editor.BlueprintViewport;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import org.junit.jupiter.api.Test;

class BlueprintCanvasInputTest {
    @Test
    void selectedNodesDragAsOneAtomicHistoryEntry() {
        BlueprintEditor editor = BlueprintEditor.empty("graph-input-drag", BlueprintNodeRegistry.withBuiltins());
        assertTrue(editor.addNode("a", "powerup:constant/integer", BlueprintPosition.of(20, 80), null).isSuccess());
        assertTrue(editor.addNode("b", "powerup:constant/boolean", BlueprintPosition.of(240, 80), null).isSuccess());
        assertTrue(editor.selectNodes(java.util.Set.of("a", "b")).isSuccess());
        FakeListener listener = new FakeListener(editor, true);
        BlueprintCanvasInput input = new BlueprintCanvasInput(listener);
        double startX = input.view().transform().screenX(20) + 35;
        double startY = input.view().transform().screenY(80) + 10;
        assertTrue(input.mouseClicked(click(startX, startY, 0), false));
        assertTrue(input.mouseDragged(click(startX + 35, startY + 25, 0), 35, 25));
        assertTrue(input.mouseReleased(click(startX + 35, startY + 25, 0)));
        assertEquals(55, position(editor, "a").x(), 0.0001);
        assertEquals(105, position(editor, "a").y(), 0.0001);
        assertEquals(275, position(editor, "b").x(), 0.0001);
        assertEquals(105, position(editor, "b").y(), 0.0001);
        assertTrue(editor.undo().isSuccess());
        assertEquals(20, position(editor, "a").x(), 0.0001);
        assertEquals(240, position(editor, "b").x(), 0.0001);
    }

    @Test
    void cursorZoomAndReadOnlySelectionPreserveTheGraph() {
        BlueprintEditor editor = BlueprintEditor.empty("graph-input-read-only", BlueprintNodeRegistry.withBuiltins());
        assertTrue(editor.addNode("a", "powerup:constant/integer", BlueprintPosition.of(20, 80), null).isSuccess());
        FakeListener listener = new FakeListener(editor, false);
        BlueprintCanvasInput input = new BlueprintCanvasInput(listener);
        dev.powerup.blueprint.BlueprintGraph beforeGraph = editor.graph();
        BlueprintViewport beforeViewport = editor.state().viewport();
        double mouseX = input.view().layout().canvasLeft() + 100;
        double mouseY = input.view().layout().canvasTop() + 80;
        double expectedWorldX = beforeViewport.x()
                + (mouseX - input.view().layout().canvasLeft()) / beforeViewport.zoom();
        double expectedWorldY = beforeViewport.y()
                + (mouseY - input.view().layout().canvasTop()) / beforeViewport.zoom();
        assertTrue(input.mouseScrolled(mouseX, mouseY, 0, 1));
        BlueprintCanvasTransform after = input.view().transform();
        assertEquals(expectedWorldX, after.worldX(mouseX), 0.0001);
        assertEquals(expectedWorldY, after.worldY(mouseY), 0.0001);
        double nodeX = after.screenX(20) + 35;
        double nodeY = after.screenY(80) + 10;
        assertTrue(input.mouseClicked(click(nodeX, nodeY, 0), false));
        assertEquals(beforeGraph, editor.graph());
        assertEquals(java.util.Set.of("a"), editor.state().selectedNodeIds());
        assertEquals(1, listener.readOnlyCount);
    }

    @Test
    void clickClickConnectionKeepsPendingUntilInputPin() {
        BlueprintEditor editor = BlueprintEditor.empty("graph-input-connection", BlueprintNodeRegistry.withBuiltins());
        assertTrue(editor.addNode("entry", "powerup:control/entry", BlueprintPosition.of(0, 0), null).isSuccess());
        assertTrue(editor.addNode("end", "powerup:control/end", BlueprintPosition.of(300, 0), null).isSuccess());
        FakeListener listener = new FakeListener(editor, true);
        BlueprintCanvasInput input = new BlueprintCanvasInput(listener);
        BlueprintCanvasRenderer.PinHit output = input.renderer().pinHit(input.view(), "entry", "exec-out");
        assertNotNull(output);
        assertTrue(input.mouseClicked(click(output.screenX(), output.screenY(), 0), false));
        assertTrue(input.mouseReleased(click(output.screenX(), output.screenY(), 0)));
        assertNotNull(editor.state().pendingConnection());
        BlueprintCanvasRenderer.PinHit inputPin = input.renderer().pinHit(input.view(), "end", "exec-in");
        assertNotNull(inputPin);
        assertTrue(input.mouseClicked(click(inputPin.screenX(), inputPin.screenY(), 0), false));
        assertFalse(input.mouseReleased(click(inputPin.screenX(), inputPin.screenY(), 0)));
        assertNull(editor.state().pendingConnection());
        assertEquals(1, editor.graph().connections().size());
    }

    private static MouseButtonEvent click(double x, double y, int button) {
        return new MouseButtonEvent(x, y, new MouseButtonInfo(button, 0));
    }

    private static BlueprintPosition position(BlueprintEditor editor, String id) {
        return editor.graph().nodes().stream().filter(node -> node.id().value().equals(id)).findFirst().orElseThrow()
                .position();
    }

    private static final class FakeListener implements BlueprintCanvasInput.Listener {
        private final BlueprintEditor editor;
        private final BlueprintEditorLayout layout = BlueprintEditorLayout.create(800, 600);
        private final boolean writable;
        private int readOnlyCount;

        private FakeListener(BlueprintEditor editor, boolean writable) {
            this.editor = editor;
            this.writable = writable;
        }

        @Override
        public BlueprintEditor editor() {
            return editor;
        }

        @Override
        public BlueprintEditorLayout layout() {
            return layout;
        }

        @Override
        public boolean writable() {
            return writable;
        }

        @Override
        public void perform(BlueprintEditorOperationResult result) {
        }

        @Override
        public void selectionChanged() {
        }

        @Override
        public void readOnly() {
            readOnlyCount++;
        }

        @Override
        public void showContextMenu(BlueprintCanvasInput.ContextTarget target, double x, double y) {
        }

        @Override
        public void closeContextMenu() {
        }
    }
}
