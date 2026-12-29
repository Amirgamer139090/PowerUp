package dev.powerup.blueprint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.blueprint.editor.BlueprintCanvasTransform;
import dev.powerup.blueprint.editor.BlueprintEditorLayout;
import dev.powerup.blueprint.editor.BlueprintViewport;
import org.junit.jupiter.api.Test;

class BlueprintCanvasTransformTest {
    @Test
    void screenWorldRoundTripAndCursorZoomPreserveWorldPoint() {
        BlueprintCanvasTransform transform = new BlueprintCanvasTransform(100, 50, new BlueprintViewport(10, 20, 2));
        assertEquals(140, transform.screenX(30), 0.0001);
        assertEquals(30, transform.worldX(140), 0.0001);
        assertEquals(80, transform.screenY(35), 0.0001);
        assertEquals(35, transform.worldY(80), 0.0001);
        BlueprintViewport zoomed = transform.zoomAt(1.5, 140, 80, 0.25, 4);
        BlueprintCanvasTransform changed = new BlueprintCanvasTransform(100, 50, zoomed);
        assertEquals(30, changed.worldX(140), 0.0001);
        assertEquals(35, changed.worldY(80), 0.0001);
        assertEquals(3, zoomed.zoom(), 0.0001);
    }

    @Test
    void panAndFitUseScreenCoordinatesAndClampZoom() {
        BlueprintCanvasTransform transform = new BlueprintCanvasTransform(0, 0, BlueprintViewport.defaults());
        BlueprintViewport panned = transform.panByScreen(20, -10);
        assertEquals(-20, panned.x(), 0.0001);
        assertEquals(10, panned.y(), 0.0001);
        BlueprintViewport fitted = transform.fit(0, 0, 400, 200, 800, 600, 40, 0.25, 4);
        assertEquals(1.8, fitted.zoom(), 0.0001);
        BlueprintCanvasTransform fittedTransform = new BlueprintCanvasTransform(0, 0, fitted);
        assertEquals(400, fittedTransform.screenX(200), 0.0001);
        assertEquals(300, fittedTransform.screenY(100), 0.0001);
        assertEquals(4, transform.zoomAt(100, 0, 0, 0.25, 4).zoom(), 0.0001);
    }

    @Test
    void layoutKeepsCanvasUsableAtCommonAndSmallSizes() {
        BlueprintEditorLayout layout = BlueprintEditorLayout.create(800, 600);
        assertTrue(layout.canvasRight() > layout.canvasLeft());
        assertTrue(layout.canvasBottom() > layout.canvasTop());
        assertTrue(layout.inCanvas(layout.canvasLeft() + 1, layout.canvasTop() + 1));
        assertTrue(layout.inspectorVisible());
        BlueprintEditorLayout small = BlueprintEditorLayout.create(480, 320);
        assertFalse(small.inspectorVisible());
        assertTrue(small.canvasRight() > small.canvasLeft());
        assertTrue(small.inDiagnostics(10, small.diagnosticsTop() + 1));
        BlueprintEditorLayout shortWindow = BlueprintEditorLayout.create(800, 240);
        assertFalse(shortWindow.inspectorVisible());
        assertTrue(shortWindow.canvasBottom() > shortWindow.canvasTop());
        assertTrue(shortWindow.diagnosticsTop() >= shortWindow.canvasBottom());
    }
}
