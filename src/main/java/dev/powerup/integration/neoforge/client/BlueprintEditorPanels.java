package dev.powerup.integration.neoforge.client;

import dev.powerup.blueprint.BlueprintConnection;
import dev.powerup.blueprint.BlueprintDiagnostic;
import dev.powerup.blueprint.BlueprintNode;
import dev.powerup.blueprint.BlueprintNodeTypeDefinition;
import dev.powerup.blueprint.BlueprintPin;
import dev.powerup.blueprint.editor.BlueprintEditorLayout;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.Font;

public final class BlueprintEditorPanels {
    public static final int DIAGNOSTIC_ROW_HEIGHT = 14;

    public void render(GuiGraphics graphics, Font font, BlueprintCanvasView view, String status, long serverRevision,
                       List<BlueprintDiagnostic> diagnostics) {
        BlueprintEditorLayout layout = view.layout();
        graphics.fill(0, 0, layout.width(), layout.toolbarHeight(), 0xFF1B222B);
        graphics.fill(0, layout.toolbarHeight() - 1, layout.width(), layout.toolbarHeight(), 0xFF35404D);
        graphics.fill(layout.libraryLeft(), layout.canvasTop(), layout.libraryRight(), layout.canvasBottom(),
                0xFF171E26);
        graphics.fill(layout.libraryRight(), layout.canvasTop(), layout.canvasLeft(), layout.canvasBottom(),
                0xFF35404D);
        if (layout.inspectorVisible()) {
            graphics.fill(layout.inspectorLeft(), layout.canvasTop(), layout.inspectorRight(), layout.canvasBottom(),
                    0xFF171E26);
            graphics.fill(layout.inspectorLeft() - 1, layout.canvasTop(), layout.inspectorLeft(), layout.canvasBottom(),
                    0xFF35404D);
        }
        graphics.fill(0, layout.diagnosticsTop(), layout.width(), layout.height(), 0xFF171E26);
        graphics.fill(0, layout.diagnosticsTop(), layout.width(), layout.diagnosticsTop() + 1, 0xFF35404D);

        drawFit(graphics, font, "NODE LIBRARY", layout.libraryLeft() + 8, layout.canvasTop() + 6,
                layout.libraryWidth() - 16, 0xFFD5DDE8);
        if (layout.inspectorVisible()) {
            drawFit(graphics, font, "INSPECTOR", layout.inspectorLeft() + 8, layout.canvasTop() + 6,
                    layout.inspectorWidth() - 16, 0xFFD5DDE8);
        }
        drawFit(graphics, font, "DIAGNOSTICS", 8, layout.diagnosticsTop() + 6, 160, 0xFFD5DDE8);
        String summary = view.editor().graph().nodes().size() + " nodes  |  "
                + view.editor().graph().connections().size() + " connections  |  "
                + (view.editor().state().dirty() ? "unsaved draft" : "saved") + "  |  server r" + serverRevision;
        drawFit(graphics, font, summary, 120, layout.diagnosticsTop() + 6, layout.width() - 128, 0xFF9AAABD);
        if (status != null && !status.isBlank()) {
            drawFit(graphics, font, status, 8, layout.toolbarHeight() - 17, layout.width() - 16, 0xFFD5DDE8);
        }
        renderInspector(graphics, font, view);
        renderDiagnostics(graphics, font, view, diagnostics);
    }

    public int diagnosticAt(BlueprintCanvasView view, double x, double y, int diagnosticCount) {
        BlueprintEditorLayout layout = view.layout();
        if (!layout.inDiagnostics(x, y) || y < layout.diagnosticsTop() + 22) {
            return -1;
        }
        int index = (int) ((y - (layout.diagnosticsTop() + 22)) / DIAGNOSTIC_ROW_HEIGHT);
        int availableRows = Math.max(0, (layout.height() - layout.diagnosticsTop() - 22) / DIAGNOSTIC_ROW_HEIGHT);
        return index >= 0 && index < diagnosticCount && index < Math.min(4, availableRows) ? index : -1;
    }

    private void renderInspector(GuiGraphics graphics, Font font, BlueprintCanvasView view) {
        BlueprintEditorLayout layout = view.layout();
        if (!layout.inspectorVisible()) {
            return;
        }
        int x = layout.inspectorLeft() + 8;
        int width = layout.inspectorWidth() - 16;
        int y = layout.canvasTop() + 23;
        int contentBottom = layout.canvasBottom() - 108;
        BlueprintNode selected = selectedNode(view);
        if (selected != null) {
            BlueprintNodeTypeDefinition definition = view.editor().registry().lookup(selected.nodeType()).orElse(null);
            drawFit(graphics, font, definition == null ? selected.nodeType() : definition.displayName(), x, y, width,
                    0xFFFFFFFF);
            y += 13;
            if (definition != null) {
                drawFit(graphics, font, definition.description(), x, y, width, 0xFF9AAABD);
                y += 24;
            }
            drawFit(graphics, font, selected.id().value() + "  " + selected.nodeType(), x, y, width, 0xFFB7C5D4);
            y += 15;
            for (BlueprintPin pin : selected.pins()) {
                if (y >= contentBottom) {
                    break;
                }
                drawFit(graphics, font, pin.direction() + "  " + pin.id().value() + "  " + pin.dataType(), x, y,
                        width, pin.direction() == dev.powerup.blueprint.BlueprintPinDirection.INPUT
                                ? 0xFF80BFFF : 0xFF80E0B0);
                y += 12;
            }
            return;
        }
        if (!view.editor().state().selectedConnectionIds().isEmpty()) {
            String id = view.editor().state().selectedConnectionIds().iterator().next();
            BlueprintConnection connection = view.editor().graph().connections().stream()
                    .filter(candidate -> candidate.id().value().equals(id)).findFirst().orElse(null);
            drawFit(graphics, font, "Connection " + id, x, y, width, 0xFFFFD37A);
            if (connection != null) {
                drawFit(graphics, font, connection.sourceNodeId() + "." + connection.sourcePinId() + " -> "
                        + connection.destinationNodeId() + "." + connection.destinationPinId(), x, y + 14, width,
                        0xFFB7C5D4);
            }
            return;
        }
        drawFit(graphics, font, "Graph", x, y, width, 0xFFFFFFFF);
        drawFit(graphics, font, view.editor().graph().id().value(), x, y + 14, width, 0xFFB7C5D4);
        drawFit(graphics, font, "Select a node or connection to inspect it.", x, y + 30, width, 0xFF9AAABD);
        drawFit(graphics, font, "Drag empty canvas to pan. Scroll to zoom at the cursor.", x, y + 43, width,
                0xFF9AAABD);
    }

    private void renderDiagnostics(GuiGraphics graphics, Font font, BlueprintCanvasView view,
                                   List<BlueprintDiagnostic> diagnostics) {
        BlueprintEditorLayout layout = view.layout();
        int y = layout.diagnosticsTop() + 22;
        if (diagnostics.isEmpty()) {
            graphics.drawString(font, "No diagnostics", 8, y, 0xFF80C998);
            return;
        }
        int availableRows = Math.max(0, (layout.height() - y) / DIAGNOSTIC_ROW_HEIGHT);
        int count = Math.min(Math.min(4, availableRows), diagnostics.size());
        for (int index = 0; index < count; index++) {
            BlueprintDiagnostic diagnostic = diagnostics.get(index);
            int color = diagnostic.code().contains("ERROR") || diagnostic.code().contains("INVALID")
                    || diagnostic.code().contains("FAILED") ? 0xFFFFB0A0 : 0xFFD5DDE8;
            drawFit(graphics, font, diagnostic.code() + ": " + diagnostic.message(), 8, y + index * DIAGNOSTIC_ROW_HEIGHT,
                    layout.width() - 16, color);
        }
        if (diagnostics.size() > count) {
            drawFit(graphics, font, "+" + (diagnostics.size() - count) + " more", layout.width() - 70,
                    layout.diagnosticsTop() + 6, 62, 0xFF9AAABD);
        }
    }

    private static BlueprintNode selectedNode(BlueprintCanvasView view) {
        if (view.editor().state().selectedNodeIds().size() != 1) {
            return null;
        }
        String id = view.editor().state().selectedNodeIds().iterator().next();
        return view.editor().graph().nodes().stream().filter(node -> node.id().value().equals(id)).findFirst().orElse(null);
    }

    private static void drawFit(GuiGraphics graphics, Font font, String text, int x, int y, int maximumWidth, int color) {
        if (maximumWidth <= 0) {
            return;
        }
        String value = text == null ? "" : text;
        if (font.width(value) > maximumWidth) {
            while (!value.isEmpty() && font.width(value + "...") > maximumWidth) {
                value = value.substring(0, value.length() - 1);
            }
            value += "...";
        }
        graphics.drawString(font, value, x, y, color);
    }
}
