package dev.powerup.integration.neoforge.client;

import dev.powerup.blueprint.BlueprintConnection;
import dev.powerup.blueprint.BlueprintNode;
import dev.powerup.blueprint.BlueprintNodeCategory;
import dev.powerup.blueprint.BlueprintNodeTypeDefinition;
import dev.powerup.blueprint.BlueprintPin;
import dev.powerup.blueprint.BlueprintPinDirection;
import dev.powerup.blueprint.editor.BlueprintPinRef;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphics;

public final class BlueprintCanvasRenderer {
    public static final double WORLD_NODE_WIDTH = 164;
    public static final double WORLD_HEADER_HEIGHT = 26;
    public static final double WORLD_PIN_ROW = 16;

    public void render(GuiGraphics graphics, BlueprintCanvasView view, double mouseX, double mouseY) {
        int left = view.layout().canvasLeft();
        int top = view.layout().canvasTop();
        int right = view.layout().canvasRight();
        int bottom = view.layout().canvasBottom();
        RenderCache cache = new RenderCache(view);
        graphics.enableScissor(left, top, right, bottom);
        try {
            graphics.fill(left, top, right, bottom, 0xFF11161D);
            if (view.gridVisible()) {
                renderGrid(graphics, view, left, top, right, bottom);
            }
            renderConnections(graphics, view, mouseX, mouseY, cache);
            renderPendingConnection(graphics, view, mouseX, mouseY, cache);
            List<BlueprintNode> nodes = view.editor().graph().nodes();
            for (int index = 0; index < nodes.size(); index++) {
                BlueprintNode node = nodes.get(index);
                if (visible(view, node)) {
                    renderNode(graphics, view, node, mouseX, mouseY);
                }
            }
        } finally {
            graphics.disableScissor();
        }
        graphics.renderOutline(left, top, right - left, bottom - top, 0xFF35404D);
    }

    public NodeHit nodeAt(BlueprintCanvasView view, double x, double y) {
        if (!view.layout().inCanvas(x, y)) {
            return null;
        }
        List<BlueprintNode> nodes = view.editor().graph().nodes();
        for (int index = nodes.size() - 1; index >= 0; index--) {
            BlueprintNode node = nodes.get(index);
            NodeBounds bounds = bounds(view, node);
            if (visible(view, node) && bounds.contains(x, y)) {
                return new NodeHit(node, bounds);
            }
        }
        return null;
    }

    public PinHit pinAt(BlueprintCanvasView view, double x, double y) {
        return pinAt(view, x, y, new RenderCache(view));
    }

    private PinHit pinAt(BlueprintCanvasView view, double x, double y, RenderCache cache) {
        if (!view.layout().inCanvas(x, y)) {
            return null;
        }
        List<BlueprintNode> nodes = view.editor().graph().nodes();
        double radius = Math.max(5, 7 * view.transform().viewport().zoom());
        for (int index = nodes.size() - 1; index >= 0; index--) {
            BlueprintNode node = nodes.get(index);
            for (BlueprintPin pin : node.pins()) {
                PinHit hit = cache.get(node.id().value(), pin.id().value());
                if (hit != null && Math.abs(x - hit.screenX()) <= radius && Math.abs(y - hit.screenY()) <= radius) {
                    return hit;
                }
            }
        }
        return null;
    }

    public PinHit pinHit(BlueprintCanvasView view, String nodeId, String pinId) {
        return new RenderCache(view).get(nodeId, pinId);
    }

    public BlueprintConnection connectionAt(BlueprintCanvasView view, double x, double y) {
        return connectionAt(view, x, y, new RenderCache(view));
    }

    private BlueprintConnection connectionAt(BlueprintCanvasView view, double x, double y, RenderCache cache) {
        if (!view.layout().inCanvas(x, y)) {
            return null;
        }
        double tolerance = Math.max(4, 6 * view.transform().viewport().zoom());
        for (BlueprintConnection connection : view.editor().graph().connections()) {
            PinHit source = cache.get(connection.sourceNodeId().value(), connection.sourcePinId().value());
            PinHit destination = cache.get(connection.destinationNodeId().value(), connection.destinationPinId().value());
            if (source == null || destination == null) {
                continue;
            }
            double middle = (source.screenX() + destination.screenX()) / 2;
            if (distanceToSegment(x, y, source.screenX(), source.screenY(), middle, source.screenY()) <= tolerance
                    || distanceToSegment(x, y, middle, source.screenY(), middle, destination.screenY()) <= tolerance
                    || distanceToSegment(x, y, middle, destination.screenY(), destination.screenX(),
                    destination.screenY()) <= tolerance) {
                return connection;
            }
        }
        return null;
    }

    public NodeBounds bounds(BlueprintCanvasView view, BlueprintNode node) {
        double zoom = view.transform().viewport().zoom();
        double x = view.transform().screenX(view.position(node).x());
        double y = view.transform().screenY(view.position(node).y());
        double width = Math.max(48, Math.round(WORLD_NODE_WIDTH * zoom));
        double height = Math.max(36, Math.round(baseNodeHeight(node) * zoom));
        return new NodeBounds(x, y, width, height);
    }

    public boolean visible(BlueprintCanvasView view, BlueprintNode node) {
        NodeBounds bounds = bounds(view, node);
        return bounds.right() >= view.layout().canvasLeft() && bounds.x() <= view.layout().canvasRight()
                && bounds.bottom() >= view.layout().canvasTop() && bounds.y() <= view.layout().canvasBottom();
    }

    public int baseNodeHeight(BlueprintNode node) {
        int inputs = 0;
        int outputs = 0;
        for (BlueprintPin pin : node.pins()) {
            if (pin.direction() == BlueprintPinDirection.INPUT) {
                inputs++;
            } else {
                outputs++;
            }
        }
        return (int) Math.max(52, WORLD_HEADER_HEIGHT + Math.max(inputs, outputs) * WORLD_PIN_ROW + 10);
    }

    private void renderGrid(GuiGraphics graphics, BlueprintCanvasView view, int left, int top, int right, int bottom) {
        double zoom = view.transform().viewport().zoom();
        double spacing = 24 * zoom;
        if (spacing < 5) {
            spacing *= 4;
        }
        double worldLeft = view.transform().worldX(left);
        double worldTop = view.transform().worldY(top);
        double firstX = Math.floor(worldLeft / 24) * 24;
        double firstY = Math.floor(worldTop / 24) * 24;
        double rawX = view.transform().screenX(firstX);
        double rawY = view.transform().screenY(firstY);
        double offsetX = positiveModulo(rawX - left, spacing);
        double offsetY = positiveModulo(rawY - top, spacing);
        for (double x = left + offsetX; x < right; x += spacing) {
            graphics.fill((int) Math.floor(x), top, (int) Math.floor(x) + 1, bottom, 0xFF202832);
        }
        for (double y = top + offsetY; y < bottom; y += spacing) {
            graphics.fill(left, (int) Math.floor(y), right, (int) Math.floor(y) + 1, 0xFF202832);
        }
    }

    private void renderConnections(GuiGraphics graphics, BlueprintCanvasView view, double mouseX, double mouseY,
                                   RenderCache cache) {
        BlueprintConnection hoveredConnection = connectionAt(view, mouseX, mouseY, cache);
        for (BlueprintConnection connection : view.editor().graph().connections()) {
            PinHit source = cache.get(connection.sourceNodeId().value(), connection.sourcePinId().value());
            PinHit destination = cache.get(connection.destinationNodeId().value(), connection.destinationPinId().value());
            if (source == null || destination == null) {
                continue;
            }
            boolean selected = view.editor().state().selectedConnectionIds().contains(connection.id().value());
            boolean hovered = hoveredConnection != null && hoveredConnection.id().equals(connection.id());
            int color = selected ? 0xFFFFD37A : hovered ? 0xFFB9E4FF : 0xFF75C7A5;
            drawWire(graphics, source.screenX(), source.screenY(), destination.screenX(), destination.screenY(), color);
        }
    }

    private void renderPendingConnection(GuiGraphics graphics, BlueprintCanvasView view, double mouseX, double mouseY,
                                         RenderCache cache) {
        BlueprintPinRef pending = view.editor().state().pendingConnection();
        if (pending == null) {
            return;
        }
        PinHit source = cache.get(pending.nodeId(), pending.pinId());
        if (source == null) {
            return;
        }
        PinHit target = pinAt(view, mouseX, mouseY, cache);
        boolean valid = target != null && target.pin().direction() == BlueprintPinDirection.INPUT
                && view.editor().canConnect(pending.nodeId(), pending.pinId(), target.node().id().value(),
                target.pin().id().value());
        int color = target == null ? 0xFF70B7FF : valid ? 0xFF80E0B0 : 0xFFFF7070;
        double endX = target == null ? mouseX : target.screenX();
        double endY = target == null ? mouseY : target.screenY();
        drawWire(graphics, source.screenX(), source.screenY(), endX, endY, color);
    }

    private void renderNode(GuiGraphics graphics, BlueprintCanvasView view, BlueprintNode node, double mouseX,
                            double mouseY) {
        NodeBounds bounds = bounds(view, node);
        BlueprintNodeCategory category = view.editor().registry().lookup(node.nodeType())
                .map(BlueprintNodeTypeDefinition::category).orElse(BlueprintNodeCategory.LOGIC);
        int color = switch (category) {
            case CONSTANT -> 0xFF294B3A;
            case MATH -> 0xFF303E5C;
            case CONTROL_FLOW -> 0xFF50334E;
            case SEQUENCE -> 0xFF504526;
            case LOGIC -> 0xFF3B4650;
            case DEVICE -> 0xFF2E4A5E;
        };
        boolean selected = view.editor().state().selectedNodeIds().contains(node.id().value());
        boolean hovered = bounds.contains(mouseX, mouseY);
        graphics.fill((int) bounds.x(), (int) bounds.y(), (int) Math.ceil(bounds.right()),
                (int) Math.ceil(bounds.bottom()), color);
        graphics.renderOutline((int) bounds.x(), (int) bounds.y(), (int) bounds.width(), (int) bounds.height(),
                selected ? 0xFFFFD37A : hovered ? 0xFFD5E5F5 : 0xFF7E8D9E);
        double zoom = view.transform().viewport().zoom();
        int titleY = (int) bounds.y() + 5;
        drawFit(graphics, node.id().value(), (int) bounds.x() + 6, titleY, (int) bounds.width() - 12,
                0xFFFFFFFF);
        if (zoom >= 0.55) {
            drawFit(graphics, node.nodeType(), (int) bounds.x() + 6, titleY + 11, (int) bounds.width() - 12,
                    0xFFB7C5D4);
        }
        int pinSize = Math.max(4, (int) Math.round(6 * zoom));
        for (BlueprintPin pin : node.pins()) {
            double[] center = pinCenter(view, node, pin);
            int pinX = (int) Math.round(center[0] - pinSize / 2.0);
            int pinY = (int) Math.round(center[1] - pinSize / 2.0);
            graphics.fill(pinX, pinY, pinX + pinSize, pinY + pinSize,
                    pin.direction() == BlueprintPinDirection.INPUT ? 0xFF80BFFF : 0xFF80E0B0);
            if (zoom >= 0.45) {
                int labelX = pin.direction() == BlueprintPinDirection.INPUT
                        ? (int) bounds.x() + pinSize + 7 : (int) bounds.x() + 7;
                int labelY = (int) Math.round(center[1]) - 4;
                int labelWidth = Math.max(8, (int) bounds.width() - pinSize * 2 - 18);
                drawFit(graphics, pin.id().value() + " " + pin.dataType(), labelX, labelY, labelWidth,
                        0xFFD5DDE8);
            }
        }
    }

    private double[] pinCenter(BlueprintCanvasView view, BlueprintNode node, BlueprintPin wanted) {
        NodeBounds bounds = bounds(view, node);
        double zoom = view.transform().viewport().zoom();
        double header = Math.max(14, WORLD_HEADER_HEIGHT * zoom);
        double row = Math.max(8, WORLD_PIN_ROW * zoom);
        int inputIndex = 0;
        int outputIndex = 0;
        for (BlueprintPin pin : node.pins()) {
            int index;
            double x;
            if (pin.direction() == BlueprintPinDirection.INPUT) {
                index = inputIndex++;
                x = bounds.x();
            } else {
                index = outputIndex++;
                x = bounds.right();
            }
            if (pin.id().equals(wanted.id())) {
                return new double[]{x, bounds.y() + header + index * row + row / 2};
            }
        }
        return new double[]{bounds.x(), bounds.y()};
    }

    private static void drawWire(GuiGraphics graphics, double startX, double startY, double endX, double endY,
                                 int color) {
        int middle = (int) Math.round((startX + endX) / 2);
        int startXInt = (int) Math.round(startX);
        int startYInt = (int) Math.round(startY);
        int endXInt = (int) Math.round(endX);
        int endYInt = (int) Math.round(endY);
        fillHorizontal(graphics, Math.min(startXInt, middle), Math.max(startXInt, middle) + 1, startYInt, color);
        fillVertical(graphics, middle, Math.min(startYInt, endYInt), Math.max(startYInt, endYInt) + 1, color);
        fillHorizontal(graphics, Math.min(middle, endXInt), Math.max(middle, endXInt) + 1, endYInt, color);
    }

    private static void fillHorizontal(GuiGraphics graphics, int startX, int endX, int y, int color) {
        graphics.fill(startX, y, Math.max(startX + 1, endX), y + 2, color);
    }

    private static void fillVertical(GuiGraphics graphics, int x, int startY, int endY, int color) {
        graphics.fill(x, startY, x + 2, Math.max(startY + 1, endY), color);
    }

    private static double distanceToSegment(double x, double y, double x1, double y1, double x2, double y2) {
        double dx = x2 - x1;
        double dy = y2 - y1;
        if (dx == 0 && dy == 0) {
            return Math.hypot(x - x1, y - y1);
        }
        double t = Math.max(0, Math.min(1, ((x - x1) * dx + (y - y1) * dy) / (dx * dx + dy * dy)));
        return Math.hypot(x - (x1 + t * dx), y - (y1 + t * dy));
    }

    private static double positiveModulo(double value, double modulus) {
        return ((value % modulus) + modulus) % modulus;
    }

    private static void drawFit(GuiGraphics graphics, String text, int x, int y, int maximumWidth, int color) {
        if (maximumWidth <= 0) {
            return;
        }
        var font = net.minecraft.client.Minecraft.getInstance().font;
        String value = text == null ? "" : text;
        if (font.width(value) > maximumWidth) {
            while (!value.isEmpty() && font.width(value + "...") > maximumWidth) {
                value = value.substring(0, value.length() - 1);
            }
            value += "...";
        }
        graphics.drawString(font, value, x, y, color);
    }

    private final class RenderCache {
        private final Map<PinKey, PinHit> pins = new HashMap<>();

        private RenderCache(BlueprintCanvasView view) {
            for (BlueprintNode node : view.editor().graph().nodes()) {
                if (!visible(view, node)) {
                    continue;
                }
                for (BlueprintPin pin : node.pins()) {
                    double[] center = pinCenter(view, node, pin);
                    pins.put(new PinKey(node.id().value(), pin.id().value()),
                            new PinHit(node, pin, center[0], center[1]));
                }
            }
        }

        private PinHit get(String nodeId, String pinId) {
            return pins.get(new PinKey(nodeId, pinId));
        }
    }

    private record PinKey(String nodeId, String pinId) {
    }

    public record NodeBounds(double x, double y, double width, double height) {
        public double right() {
            return x + width;
        }

        public double bottom() {
            return y + height;
        }

        public boolean contains(double mouseX, double mouseY) {
            return mouseX >= x && mouseX <= right() && mouseY >= y && mouseY <= bottom();
        }
    }

    public record NodeHit(BlueprintNode node, NodeBounds bounds) {
    }

    public record PinHit(BlueprintNode node, BlueprintPin pin, double screenX, double screenY) {
    }
}
