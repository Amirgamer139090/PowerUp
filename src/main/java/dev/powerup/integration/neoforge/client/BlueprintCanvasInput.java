package dev.powerup.integration.neoforge.client;

import dev.powerup.blueprint.BlueprintConnection;
import dev.powerup.blueprint.BlueprintNode;
import dev.powerup.blueprint.BlueprintPinDirection;
import dev.powerup.blueprint.BlueprintPosition;
import dev.powerup.blueprint.editor.BlueprintCanvasTransform;
import dev.powerup.blueprint.editor.BlueprintEditor;
import dev.powerup.blueprint.editor.BlueprintEditorLayout;
import dev.powerup.blueprint.editor.BlueprintEditorOperationResult;
import dev.powerup.blueprint.editor.BlueprintViewport;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.input.MouseButtonEvent;

public final class BlueprintCanvasInput {
    private enum Mode {
        NONE,
        PAN,
        NODES,
        CONNECTION
    }

    public interface Listener {
        BlueprintEditor editor();

        BlueprintEditorLayout layout();

        boolean writable();

        void perform(BlueprintEditorOperationResult result);

        void selectionChanged();

        void readOnly();

        void showContextMenu(ContextTarget target, double x, double y);

        void closeContextMenu();
    }

    public record ContextTarget(BlueprintCanvasRenderer.NodeHit node, BlueprintConnection connection) {
        public static ContextTarget node(BlueprintCanvasRenderer.NodeHit node) {
            return new ContextTarget(node, null);
        }

        public static ContextTarget connection(BlueprintConnection connection) {
            return new ContextTarget(null, connection);
        }

        public static ContextTarget canvas() {
            return new ContextTarget(null, null);
        }
    }

    private final Listener listener;
    private final BlueprintCanvasRenderer renderer;
    private final Map<String, BlueprintPosition> dragPositions = new LinkedHashMap<>();
    private final Map<String, BlueprintPosition> dragStartPositions = new LinkedHashMap<>();
    private Mode mode = Mode.NONE;
    private Set<String> dragNodeIds = Set.of();
    private double dragStartMouseX;
    private double dragStartMouseY;
    private double panLastX;
    private double panLastY;
    private boolean connectionDragged;
    private boolean gridVisible = true;

    public BlueprintCanvasInput(Listener listener) {
        this.listener = listener;
        this.renderer = new BlueprintCanvasRenderer();
    }

    public BlueprintCanvasView view() {
        BlueprintEditorLayout layout = listener.layout();
        return new BlueprintCanvasView(listener.editor(), layout,
                new BlueprintCanvasTransform(layout.canvasLeft(), layout.canvasTop(), listener.editor().state().viewport()),
                dragPositions, gridVisible);
    }

    public BlueprintCanvasRenderer renderer() {
        return renderer;
    }

    public void render(GuiGraphics graphics, double mouseX, double mouseY) {
        renderer.render(graphics, view(), mouseX, mouseY);
    }

    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (!listener.layout().inCanvas(event.x(), event.y())) {
            return false;
        }
        if (event.button() == 1) {
            showContextMenu(event);
            return true;
        }
        if (event.button() == 2) {
            mode = Mode.PAN;
            panLastX = event.x();
            panLastY = event.y();
            return true;
        }
        if (event.button() != 0) {
            return false;
        }
        listener.closeContextMenu();
        BlueprintCanvasView view = view();
        BlueprintCanvasRenderer.PinHit pin = renderer.pinAt(view, event.x(), event.y());
        if (pin != null) {
            if (!listener.writable()) {
                listener.readOnly();
                selectNode(pin.node().id().value(), event.hasControlDown());
                return true;
            }
            if (pin.pin().direction() == BlueprintPinDirection.OUTPUT) {
                listener.perform(listener.editor().beginConnection(pin.node().id().value(), pin.pin().id().value()));
                mode = Mode.CONNECTION;
                connectionDragged = false;
                dragStartMouseX = event.x();
                dragStartMouseY = event.y();
            } else if (listener.editor().state().pendingConnection() != null) {
                listener.perform(listener.editor().completeConnection(pin.node().id().value(), pin.pin().id().value()));
                mode = Mode.NONE;
                listener.selectionChanged();
            } else {
                selectNode(pin.node().id().value(), event.hasControlDown());
            }
            return true;
        }
        BlueprintCanvasRenderer.NodeHit node = renderer.nodeAt(view, event.x(), event.y());
        if (node != null) {
            if (event.hasControlDown()) {
                selectNode(node.node().id().value(), true);
            } else if (!listener.editor().state().selectedNodeIds().contains(node.node().id().value())) {
                selectNode(node.node().id().value(), false);
            }
            if (!listener.writable()) {
                listener.readOnly();
                mode = Mode.NONE;
                return true;
            }
            if (listener.editor().state().selectedNodeIds().contains(node.node().id().value())) {
                beginNodeDrag(event.x(), event.y());
            }
            return true;
        }
        BlueprintConnection connection = renderer.connectionAt(view, event.x(), event.y());
        if (connection != null) {
            listener.perform(listener.editor().selectConnection(connection.id().value()));
            listener.selectionChanged();
            mode = Mode.NONE;
            return true;
        }
        listener.perform(listener.editor().clearSelection());
        listener.selectionChanged();
        mode = Mode.PAN;
        panLastX = event.x();
        panLastY = event.y();
        return true;
    }

    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        if (mode == Mode.PAN) {
            double zoom = listener.editor().state().viewport().zoom();
            listener.perform(listener.editor().pan(-(event.x() - panLastX) / zoom, -(event.y() - panLastY) / zoom));
            panLastX = event.x();
            panLastY = event.y();
            return true;
        }
        if (mode == Mode.CONNECTION) {
            if (Math.hypot(event.x() - dragStartMouseX, event.y() - dragStartMouseY) > 4) {
                connectionDragged = true;
            }
            return true;
        }
        if (mode != Mode.NODES || !listener.writable()) {
            return false;
        }
        double zoom = listener.editor().state().viewport().zoom();
        double dx = (event.x() - dragStartMouseX) / zoom;
        double dy = (event.y() - dragStartMouseY) / zoom;
        double maximum = listener.editor().limits().maxPositionCoordinate();
        dragPositions.clear();
        for (Map.Entry<String, BlueprintPosition> entry : dragStartPositions.entrySet()) {
            double x = entry.getValue().x() + dx;
            double y = entry.getValue().y() + dy;
            if (!Double.isFinite(x) || !Double.isFinite(y)) {
                dragPositions.clear();
                return true;
            }
            dragPositions.put(entry.getKey(), BlueprintPosition.of(Math.max(-maximum, Math.min(maximum, x)),
                    Math.max(-maximum, Math.min(maximum, y))));
        }
        return true;
    }

    public boolean mouseReleased(MouseButtonEvent event) {
        if (mode == Mode.NODES) {
            commitNodeDrag();
            return true;
        }
        if (mode == Mode.CONNECTION) {
            BlueprintCanvasView view = view();
            BlueprintCanvasRenderer.PinHit target = renderer.pinAt(view, event.x(), event.y());
            if (target != null && target.pin().direction() == BlueprintPinDirection.INPUT
                    && listener.editor().state().pendingConnection() != null) {
                listener.perform(listener.editor().completeConnection(target.node().id().value(), target.pin().id().value()));
                listener.selectionChanged();
            } else if (connectionDragged) {
                listener.perform(listener.editor().cancelPendingConnection());
            }
            mode = Mode.NONE;
            connectionDragged = false;
            return true;
        }
        if (mode == Mode.PAN) {
            mode = Mode.NONE;
            return true;
        }
        return false;
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (!listener.layout().inCanvas(mouseX, mouseY) || vertical == 0) {
            return false;
        }
        BlueprintCanvasView view = view();
        listener.perform(listener.editor().zoomAt(vertical > 0 ? 1.1 : 1 / 1.1, mouseX, mouseY,
                view.layout().canvasLeft(), view.layout().canvasTop()));
        return true;
    }

    public void deleteSelection() {
        if (!listener.writable()) {
            listener.readOnly();
            return;
        }
        if (!listener.editor().state().selectedNodeIds().isEmpty()) {
            listener.perform(listener.editor().removeNodes(listener.editor().state().selectedNodeIds()));
        } else if (!listener.editor().state().selectedConnectionIds().isEmpty()) {
            String id = listener.editor().state().selectedConnectionIds().iterator().next();
            listener.perform(listener.editor().disconnect(id));
        }
        listener.selectionChanged();
    }

    public void cancelPendingConnection() {
        if (listener.editor().state().pendingConnection() != null) {
            listener.perform(listener.editor().cancelPendingConnection());
        }
        mode = Mode.NONE;
    }

    public void fit() {
        BlueprintEditor editor = listener.editor();
        if (editor.graph().nodes().isEmpty()) {
            resetView();
            return;
        }
        double minimumX = Double.POSITIVE_INFINITY;
        double minimumY = Double.POSITIVE_INFINITY;
        double maximumX = Double.NEGATIVE_INFINITY;
        double maximumY = Double.NEGATIVE_INFINITY;
        for (BlueprintNode node : editor.graph().nodes()) {
            minimumX = Math.min(minimumX, node.position().x());
            minimumY = Math.min(minimumY, node.position().y());
            maximumX = Math.max(maximumX, node.position().x() + BlueprintCanvasRenderer.WORLD_NODE_WIDTH);
            maximumY = Math.max(maximumY, node.position().y() + renderer.baseNodeHeight(node));
        }
        BlueprintEditorLayout layout = listener.layout();
        BlueprintCanvasTransform transform = new BlueprintCanvasTransform(layout.canvasLeft(), layout.canvasTop(),
                editor.state().viewport());
        BlueprintViewport fitted = transform.fit(minimumX, minimumY, maximumX, maximumY,
                layout.canvasRight() - layout.canvasLeft(), layout.canvasBottom() - layout.canvasTop(), 24,
                editor.limits().minZoom(), editor.limits().maxZoom());
        listener.perform(editor.setViewport(fitted));
    }

    public void resetView() {
        listener.perform(listener.editor().setViewport(BlueprintViewport.defaults()));
    }

    public void toggleGrid() {
        gridVisible = !gridVisible;
    }

    public boolean gridVisible() {
        return gridVisible;
    }

    public void cancelInteraction() {
        if (mode == Mode.NODES) {
            dragPositions.clear();
            dragStartPositions.clear();
            dragNodeIds = Set.of();
        }
        mode = Mode.NONE;
        connectionDragged = false;
    }

    private void showContextMenu(MouseButtonEvent event) {
        BlueprintCanvasView view = view();
        BlueprintCanvasRenderer.NodeHit node = renderer.nodeAt(view, event.x(), event.y());
        ContextTarget target;
        if (node != null) {
            if (!listener.editor().state().selectedNodeIds().contains(node.node().id().value())) {
                selectNode(node.node().id().value(), event.hasControlDown());
            }
            target = ContextTarget.node(node);
        } else {
            BlueprintConnection connection = renderer.connectionAt(view, event.x(), event.y());
            if (connection != null) {
                listener.perform(listener.editor().selectConnection(connection.id().value()));
                listener.selectionChanged();
                target = ContextTarget.connection(connection);
            } else {
                listener.perform(listener.editor().clearSelection());
                listener.selectionChanged();
                target = ContextTarget.canvas();
            }
        }
        listener.showContextMenu(target, event.x(), event.y());
    }

    private void selectNode(String nodeId, boolean toggle) {
        listener.perform(toggle ? listener.editor().toggleNodeSelection(nodeId) : listener.editor().selectNode(nodeId));
        listener.selectionChanged();
    }

    private void beginNodeDrag(double mouseX, double mouseY) {
        mode = Mode.NODES;
        dragNodeIds = Set.copyOf(listener.editor().state().selectedNodeIds());
        dragStartPositions.clear();
        dragPositions.clear();
        for (BlueprintNode node : listener.editor().graph().nodes()) {
            if (dragNodeIds.contains(node.id().value())) {
                dragStartPositions.put(node.id().value(), node.position());
            }
        }
        dragStartMouseX = mouseX;
        dragStartMouseY = mouseY;
    }

    private void commitNodeDrag() {
        if (!dragPositions.isEmpty() && !dragPositions.equals(dragStartPositions) && listener.writable()) {
            listener.perform(listener.editor().moveNodes(dragPositions));
        }
        mode = Mode.NONE;
        dragNodeIds = Set.of();
        dragPositions.clear();
        dragStartPositions.clear();
        listener.selectionChanged();
    }
}
