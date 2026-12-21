package dev.powerup.integration.neoforge.client;

import dev.powerup.blueprint.BlueprintConnection;
import dev.powerup.blueprint.BlueprintDiagnostic;
import dev.powerup.blueprint.BlueprintMetadata;
import dev.powerup.blueprint.BlueprintNode;
import dev.powerup.blueprint.BlueprintNodeCategory;
import dev.powerup.blueprint.BlueprintNodeRegistry;
import dev.powerup.blueprint.BlueprintNodeTypeDefinition;
import dev.powerup.blueprint.BlueprintPin;
import dev.powerup.blueprint.BlueprintPinDirection;
import dev.powerup.blueprint.BlueprintPosition;
import dev.powerup.blueprint.editor.BlueprintEditor;
import dev.powerup.blueprint.editor.BlueprintEditorOperationResult;
import dev.powerup.blueprint.editor.BlueprintGraphCodec;
import dev.powerup.blueprint.editor.BlueprintPinRef;
import dev.powerup.integration.neoforge.BlueprintEditorRequestPayload;
import dev.powerup.integration.neoforge.BlueprintEditorSyncPayload;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

public final class BlueprintEditorScreen extends Screen {
    private static final int NODE_WIDTH = 150;
    private static final int PIN_ROW = 14;
    private static final List<String> CATEGORIES = List.of("ALL", "CONSTANT", "MATH", "LOGIC", "CONTROL_FLOW",
            "SEQUENCE");

    private final BlueprintEditorSyncPayload initial;
    private final BlueprintNodeRegistry registry;
    private BlueprintEditor editor;
    private long serverRevision;
    private boolean writable;
    private String status = "";
    private List<BlueprintDiagnostic> diagnostics = List.of();
    private EditBox programName;
    private EditBox search;
    private EditBox configuration;
    private EditBox constantValue;
    private Button saveButton;
    private Button compileButton;
    private Button resetButton;
    private Button apply;
    private Button delete;
    private Button disconnect;
    private Button category;
    private Button previousPage;
    private Button nextPage;
    private final List<Button> paletteButtons = new ArrayList<>();
    private int palettePage;
    private int categoryIndex;
    private boolean updatingSearch;
    private boolean replaceNextSync;
    private boolean closeSent;
    private String dragNodeId;
    private double dragStartMouseX;
    private double dragStartMouseY;
    private BlueprintPosition dragPosition;
    private boolean panning;
    private double panLastX;
    private double panLastY;

    public BlueprintEditorScreen(BlueprintEditorSyncPayload initial, BlueprintEditor editor) {
        super(Component.literal("Power Up! Blueprint Editor"));
        this.initial = initial;
        this.editor = editor;
        this.registry = editor.registry();
        this.serverRevision = initial.revision();
        this.writable = initial.writable();
        this.diagnostics = initial.diagnostics();
    }

    public boolean matches(BlueprintEditorSyncPayload payload) {
        return initial.pos() == payload.pos() && initial.deviceId().equals(payload.deviceId())
                && initial.graphId().equals(payload.graphId());
    }

    public void applySync(BlueprintEditorSyncPayload payload) {
        if (!matches(payload)) {
            return;
        }
        boolean replace = replaceNextSync;
        replaceNextSync = false;
        writable = payload.writable();
        diagnostics = payload.diagnostics();
        status = payload.code();
        updateMutationControls();
        if (!payload.success()) {
            return;
        }
        if (payload.graphBytes().length == 0) {
            status = "EMPTY_SYNC";
            return;
        }
        try {
            var graph = BlueprintGraphCodec.decodeForEditing(payload.graphBytes(), registry);
            if (replace || !editor.state().dirty() && !graph.equals(editor.graph())) {
                editor.replaceFromServer(graph);
            } else if (graph.equals(editor.graph())) {
                editor.markSaved();
            } else {
                status = "SERVER_GRAPH_DIFFERS";
            }
            serverRevision = payload.revision();
            if (programName != null) {
                programName.setValue(editor.programName());
            }
            refreshDiagnostics();
        } catch (RuntimeException error) {
            status = "INVALID_SERVER_GRAPH";
            diagnostics = List.of(new BlueprintDiagnostic("BLUEPRINT_EDITOR_INVALID_SERVER_GRAPH",
                    "The server graph could not be decoded", error.getClass().getSimpleName()));
        }
    }

    @Override
    protected void init() {
        clearWidgets();
        paletteButtons.clear();
        int buttonWidth = Math.max(42, Math.min(62, (width - 12) / 6 - 4));
        saveButton = addToolbarButton(4, 4, buttonWidth, "Save", button -> request(BlueprintEditorRequestPayload.SAVE));
        compileButton = addToolbarButton(4 + buttonWidth + 4, 4, buttonWidth, "Compile",
                button -> request(BlueprintEditorRequestPayload.COMPILE));
        addToolbarButton(8 + buttonWidth * 2 + 8, 4, buttonWidth, "Undo", button -> undo());
        addToolbarButton(12 + buttonWidth * 3 + 12, 4, buttonWidth, "Redo", button -> redo());
        addToolbarButton(16 + buttonWidth * 4 + 16, 4, buttonWidth, "Reload", button -> reload());
        resetButton = addToolbarButton(20 + buttonWidth * 5 + 20, 4, buttonWidth, "Reset", button -> reset());
        programName = new EditBox(font, 4, 30, Math.min(220, width - 8), 18, Component.literal("Program name"));
        programName.setMaxLength(128);
        programName.setValue(editor.programName());
        addRenderableWidget(programName);
        int paletteWidth = paletteWidth();
        search = new EditBox(font, 4, 72, paletteWidth - 8, 18, Component.literal("Search nodes"));
        search.setMaxLength(64);
        search.setHint(Component.literal("Search nodes"));
        search.setResponder(value -> {
            if (!updatingSearch) {
                palettePage = 0;
                rebuildPalette();
            }
        });
        addRenderableWidget(search);
        category = addToolbarButton(4, 96, paletteWidth - 8, categoryLabel(), button -> cycleCategory());
        int inspectorX = width - inspectorWidth() + 4;
        int inspectorWidgetWidth = inspectorWidth() - 8;
        configuration = new EditBox(font, inspectorX, 104, inspectorWidgetWidth, 18,
                Component.literal("Node configuration"));
        configuration.setMaxLength(256);
        configuration.setHint(Component.literal("Configuration"));
        addRenderableWidget(configuration);
        constantValue = new EditBox(font, inspectorX, 140, inspectorWidgetWidth, 18,
                Component.literal("Constant value"));
        constantValue.setMaxLength(256);
        constantValue.setHint(Component.literal("Constant value"));
        addRenderableWidget(constantValue);
        apply = addToolbarButton(inspectorX, 164, inspectorWidgetWidth, "Apply", button -> applyInspector());
        delete = addToolbarButton(inspectorX, 188, inspectorWidgetWidth, "Delete node", button -> deleteNode());
        disconnect = addToolbarButton(inspectorX, 212, inspectorWidgetWidth, "Disconnect", button -> disconnect());
        previousPage = addToolbarButton(4, height - 116, 34, "<", button -> changePage(-1));
        nextPage = addToolbarButton(paletteWidth - 38, height - 116, 34, ">", button -> changePage(1));
        rebuildPalette();
        updateInspector();
        updateMutationControls();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        renderCanvas(graphics, mouseX, mouseY);
        renderPanelText(graphics);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        if (!inCanvas(event.x(), event.y())) {
            return false;
        }
        if (event.button() == 0) {
            PinHit pin = pinAt(event.x(), event.y());
            if (pin != null) {
                if (pin.pin.direction() == BlueprintPinDirection.OUTPUT) {
                    perform(editor.beginConnection(pin.node.id().value(), pin.pin.id().value()));
                } else if (editor.state().pendingConnection() != null) {
                    perform(editor.completeConnection(pin.node.id().value(), pin.pin.id().value()));
                } else {
                    perform(editor.selectNode(pin.node.id().value()));
                }
                updateInspector();
                return true;
            }
            NodeHit node = nodeAt(event.x(), event.y());
            if (node != null) {
                perform(editor.selectNode(node.node.id().value()));
                dragNodeId = node.node.id().value();
                dragStartMouseX = event.x();
                dragStartMouseY = event.y();
                dragPosition = node.node.position();
                updateInspector();
                return true;
            }
            BlueprintConnection connection = connectionAt(event.x(), event.y());
            if (connection != null) {
                perform(editor.selectConnection(connection.id().value()));
                updateInspector();
                return true;
            }
            perform(editor.clearSelection());
            panning = true;
            panLastX = event.x();
            panLastY = event.y();
            updateInspector();
            return true;
        }
        if (event.button() == 2) {
            panning = true;
            panLastX = event.x();
            panLastY = event.y();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        if (dragNodeId != null) {
            double zoom = editor.state().viewport().zoom();
            double x = dragPosition.x() + (event.x() - dragStartMouseX) / zoom;
            double y = dragPosition.y() + (event.y() - dragStartMouseY) / zoom;
            dragPosition = BlueprintPosition.of(x, y);
            return true;
        }
        if (panning) {
            double zoom = editor.state().viewport().zoom();
            perform(editor.pan(-(event.x() - panLastX) / zoom, -(event.y() - panLastY) / zoom));
            panLastX = event.x();
            panLastY = event.y();
            return true;
        }
        return super.mouseDragged(event, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragNodeId != null) {
            String nodeId = dragNodeId;
            BlueprintPosition position = dragPosition;
            dragNodeId = null;
            dragPosition = null;
            perform(editor.moveNode(nodeId, position.x(), position.y()));
            updateInspector();
            return true;
        }
        if (panning) {
            panning = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (inCanvas(mouseX, mouseY) && vertical != 0) {
            perform(editor.zoom(vertical > 0 ? 1.1 : 1 / 1.1));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (event.key() == GLFW.GLFW_KEY_Z && (event.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0) {
            if ((event.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0) {
                redo();
            } else {
                undo();
            }
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        return super.charTyped(event);
    }

    @Override
    public void onClose() {
        sendClose();
        super.onClose();
    }

    @Override
    public void removed() {
        sendClose();
        super.removed();
    }

    private void request(byte action) {
        if (!writable && (action == BlueprintEditorRequestPayload.SAVE || action == BlueprintEditorRequestPayload.COMPILE
                || action == BlueprintEditorRequestPayload.RESET)) {
            status = "READ_ONLY";
            diagnostics = List.of(new BlueprintDiagnostic("EDITOR_UNAUTHORIZED",
                    "Only the computer editor owner can modify it", "blueprint-editor"));
            return;
        }
        if (action == BlueprintEditorRequestPayload.SAVE || action == BlueprintEditorRequestPayload.COMPILE) {
            if (!programName.getValue().equals(editor.programName())) {
                BlueprintEditorOperationResult named = editor.setProgramName(programName.getValue());
                if (!named.isSuccess()) {
                    perform(named);
                    return;
                }
            }
        }
        if (action == BlueprintEditorRequestPayload.RELOAD || action == BlueprintEditorRequestPayload.RESET) {
            replaceNextSync = true;
        }
        byte[] graph = new byte[0];
        if (action == BlueprintEditorRequestPayload.SAVE || action == BlueprintEditorRequestPayload.COMPILE) {
            try {
                graph = BlueprintGraphCodec.encode(editor.graph());
            } catch (RuntimeException error) {
                status = "GRAPH_ENCODE_FAILED";
                return;
            }
        }
        BlueprintEditorRequestPayload payload = new BlueprintEditorRequestPayload(initial.pos(), initial.deviceId(),
                serverRevision, programName.getValue(), action, graph);
        try {
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(payload);
            status = "SENT_" + action;
        } catch (RuntimeException error) {
            status = "NETWORK_ERROR";
            diagnostics = List.of(new BlueprintDiagnostic("BLUEPRINT_EDITOR_NETWORK_ERROR",
                    "The editor request could not be sent", error.getClass().getSimpleName()));
        }
    }

    private void sendClose() {
        if (closeSent) {
            return;
        }
        closeSent = true;
        try {
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(
                    new BlueprintEditorRequestPayload(initial.pos(), initial.deviceId(), serverRevision,
                            programName == null ? editor.programName() : programName.getValue(),
                            BlueprintEditorRequestPayload.CLOSE, new byte[0]));
        } catch (RuntimeException ignored) {
        }
    }

    private void undo() {
        perform(editor.undo());
        updateInspector();
    }

    private void redo() {
        perform(editor.redo());
        updateInspector();
    }

    private void reload() {
        request(BlueprintEditorRequestPayload.RELOAD);
    }

    private void reset() {
        request(BlueprintEditorRequestPayload.RESET);
    }

    private void cycleCategory() {
        categoryIndex = (categoryIndex + 1) % CATEGORIES.size();
        palettePage = 0;
        category.setMessage(Component.literal(categoryLabel()));
        rebuildPalette();
    }

    private void changePage(int amount) {
        int pages = Math.max(1, (filteredDefinitions().size() + paletteVisibleCount() - 1) / paletteVisibleCount());
        palettePage = Math.floorMod(palettePage + amount, pages);
        rebuildPalette();
    }

    private void rebuildPalette() {
        for (Button button : paletteButtons) {
            removeWidget(button);
        }
        paletteButtons.clear();
        if (search == null) {
            return;
        }
        List<BlueprintNodeTypeDefinition> definitions = filteredDefinitions();
        int visible = paletteVisibleCount();
        int pages = Math.max(1, (definitions.size() + visible - 1) / visible);
        palettePage = Math.floorMod(palettePage, pages);
        int start = palettePage * visible;
        for (int index = start; index < Math.min(start + visible, definitions.size()); index++) {
            BlueprintNodeTypeDefinition definition = definitions.get(index);
            int y = 120 + (index - start) * 22;
            Button button = Button.builder(Component.literal(definition.displayName()), pressed -> addDefinition(definition))
                    .bounds(4, y, paletteWidth() - 8, 20).build();
            button.active = writable;
            paletteButtons.add(addRenderableWidget(button));
        }
    }

    private List<BlueprintNodeTypeDefinition> filteredDefinitions() {
        String query = search == null ? "" : search.getValue().trim().toLowerCase(Locale.ROOT);
        String selectedCategory = CATEGORIES.get(categoryIndex);
        return registry.snapshot().stream()
                .filter(definition -> selectedCategory.equals("ALL") || definition.category().name().equals(selectedCategory))
                .filter(definition -> query.isEmpty() || definition.displayName().toLowerCase(Locale.ROOT).contains(query)
                        || definition.typeId().value().toLowerCase(Locale.ROOT).contains(query))
                .toList();
    }

    private int paletteVisibleCount() {
        return Math.max(1, Math.min(6, (height - 250) / 22));
    }

    private void addDefinition(BlueprintNodeTypeDefinition definition) {
        int index = editor.graph().nodes().size();
        BlueprintPosition position = BlueprintPosition.of(40 + (index % 4) * 190, 40 + (index / 4 % 4) * 140);
        BlueprintEditorOperationResult result = editor.addNode(definition.typeId().value(), position, null);
        perform(result);
        if (result.isSuccess() && !editor.graph().nodes().isEmpty()) {
            BlueprintNode added = editor.graph().nodes().getLast();
            perform(editor.selectNode(added.id().value()));
        }
        updateInspector();
    }

    private void applyInspector() {
        BlueprintNode node = selectedNode();
        if (node == null) {
            status = "NO_NODE_SELECTED";
            return;
        }
        BlueprintNodeTypeDefinition definition = registry.lookup(node.nodeType()).orElse(null);
        if (definition == null) {
            status = "UNKNOWN_NODE_TYPE";
            return;
        }
        try {
            BlueprintEditorOperationResult result;
            if (node.nodeType().startsWith("powerup:constant/")) {
                result = editor.updateConstantValue(node.id().value(), constantValue.getValue());
            } else if (definition.typeId().value().equals("powerup:logic/compare")) {
                result = editor.updateConfiguration(node.id().value(),
                        new BlueprintMetadata(Map.of("operator", configuration.getValue().trim())));
            } else if (!definition.configurationSchema().entries().isEmpty()) {
                result = editor.updateConfiguration(node.id().value(), readConfiguration(definition, node));
            } else {
                status = "NO_CONFIGURATION";
                return;
            }
            perform(result);
        } catch (RuntimeException error) {
            status = "INVALID_CONFIGURATION";
            diagnostics = List.of(new BlueprintDiagnostic("BLUEPRINT_EDITOR_INVALID_CONFIGURATION",
                    "The node configuration is invalid", error.getMessage()));
        }
        updateInspector();
    }

    private BlueprintMetadata readConfiguration(BlueprintNodeTypeDefinition definition, BlueprintNode node) {
        Map<String, String> values = new LinkedHashMap<>(node.metadata().entries());
        String text = configuration.getValue().trim();
        if (!text.isEmpty()) {
            for (String entry : text.split(",")) {
                int equals = entry.indexOf('=');
                if (equals <= 0) {
                    throw new IllegalArgumentException("Configuration must use key=value entries");
                }
                values.put(entry.substring(0, equals).trim(), entry.substring(equals + 1).trim());
            }
        }
        return new BlueprintMetadata(values);
    }

    private void deleteNode() {
        BlueprintNode node = selectedNode();
        if (node != null) {
            perform(editor.removeNode(node.id().value()));
            perform(editor.clearSelection());
        }
        updateInspector();
    }

    private void disconnect() {
        if (!editor.state().selectedConnectionIds().isEmpty()) {
            perform(editor.disconnect(editor.state().selectedConnectionIds().iterator().next()));
        }
        updateInspector();
    }

    private void updateMutationControls() {
        if (saveButton != null) {
            saveButton.active = writable;
            compileButton.active = writable;
            resetButton.active = writable;
            programName.setEditable(writable);
            for (Button button : paletteButtons) {
                button.active = writable;
            }
        }
    }

    private void updateInspector() {
        if (configuration == null || constantValue == null) {
            return;
        }
        BlueprintNode node = selectedNode();
        boolean hasNode = node != null;
        configuration.setEditable(hasNode && writable);
        constantValue.setEditable(hasNode && writable && node.nodeType().startsWith("powerup:constant/"));
        apply.active = hasNode && writable;
        delete.active = hasNode && writable;
        disconnect.active = writable && !editor.state().selectedConnectionIds().isEmpty();
        if (node == null) {
            configuration.setValue("");
            constantValue.setValue("");
            apply.active = false;
            delete.active = false;
            disconnect.active = false;
            return;
        }
        if (node.nodeType().startsWith("powerup:constant/")) {
            constantValue.setValue(node.metadata().entries().getOrDefault("value", ""));
            configuration.setValue("");
        } else if (node.nodeType().equals("powerup:logic/compare")) {
            configuration.setValue(node.metadata().entries().getOrDefault("operator", "=="));
            constantValue.setValue("");
        } else {
            configuration.setValue(node.metadata().entries().entrySet().stream()
                    .map(entry -> entry.getKey() + "=" + entry.getValue()).reduce((a, b) -> a + "," + b).orElse(""));
            constantValue.setValue("");
        }
    }

    private BlueprintNode selectedNode() {
        if (editor.state().selectedNodeIds().isEmpty()) {
            return null;
        }
        String id = editor.state().selectedNodeIds().iterator().next();
        return editor.graph().nodes().stream().filter(node -> node.id().value().equals(id)).findFirst().orElse(null);
    }

    private void perform(BlueprintEditorOperationResult result) {
        status = result.isSuccess() ? "EDIT_OK"
                : result.diagnostics().isEmpty() ? "EDIT_FAILED" : result.diagnostics().getFirst().code();
        diagnostics = result.isSuccess() ? editor.state().diagnostics() : result.diagnostics();
    }

    private void refreshDiagnostics() {
        if (diagnostics.isEmpty()) {
            diagnostics = editor.state().diagnostics();
        }
    }

    private void renderCanvas(GuiGraphics graphics, int mouseX, int mouseY) {
        int left = canvasLeft();
        int top = canvasTop();
        int right = canvasRight();
        int bottom = canvasBottom();
        if (right <= left || bottom <= top) {
            return;
        }
        graphics.fill(left, top, right, bottom, 0xFF11151B);
        double zoom = editor.state().viewport().zoom();
        int grid = Math.max(12, (int) (24 * zoom));
        for (int x = left; x < right; x += grid) {
            graphics.fill(x, top, x + 1, bottom, 0xFF202832);
        }
        for (int y = top; y < bottom; y += grid) {
            graphics.fill(left, y, right, y + 1, 0xFF202832);
        }
        for (BlueprintConnection connection : editor.graph().connections()) {
            drawConnection(graphics, connection, null);
        }
        BlueprintPinRef pending = editor.state().pendingConnection();
        if (pending != null) {
            PinHit source = pinHit(pending.nodeId(), pending.pinId());
            if (source != null) {
                drawWire(graphics, source.screenX(), source.screenY(), mouseX, mouseY, 0xFF70B7FF);
            }
        }
        for (BlueprintNode node : editor.graph().nodes()) {
            drawNode(graphics, node);
        }
        graphics.renderOutline(left, top, right - left, bottom - top, 0xFF506070);
    }

    private void drawConnection(GuiGraphics graphics, BlueprintConnection connection, BlueprintPosition overridden) {
        PinHit source = pinHit(connection.sourceNodeId().value(), connection.sourcePinId().value());
        PinHit destination = pinHit(connection.destinationNodeId().value(), connection.destinationPinId().value());
        if (source != null && destination != null) {
            int color = editor.state().selectedConnectionIds().contains(connection.id().value()) ? 0xFFFFD37A : 0xFF75C7A5;
            drawWire(graphics, source.screenX(), source.screenY(), destination.screenX(), destination.screenY(), color);
        }
    }

    private void drawWire(GuiGraphics graphics, int startX, int startY, int endX, int endY, int color) {
        int middle = (startX + endX) / 2;
        graphics.fill(Math.min(startX, middle), startY, Math.max(startX, middle) + 1, startY + 2, color);
        graphics.fill(middle, Math.min(startY, endY), middle + 2, Math.max(startY, endY) + 1, color);
        graphics.fill(Math.min(middle, endX), endY, Math.max(middle, endX) + 1, endY + 2, color);
    }

    private void drawNode(GuiGraphics graphics, BlueprintNode node) {
        BlueprintPosition position = node.id().value().equals(dragNodeId) && dragPosition != null ? dragPosition : node.position();
        int x = screenX(position.x());
        int y = screenY(position.y());
        int height = nodeHeight(node);
        int color = switch (registry.lookup(node.nodeType()).map(BlueprintNodeTypeDefinition::category)
                .orElse(BlueprintNodeCategory.LOGIC)) {
            case CONSTANT -> 0xFF294B3A;
            case MATH -> 0xFF303E5C;
            case CONTROL_FLOW -> 0xFF50334E;
            case SEQUENCE -> 0xFF504526;
            case LOGIC -> 0xFF3B4650;
            case DEVICE -> 0xFF2E4A5E;
        };
        graphics.fill(x, y, x + NODE_WIDTH, y + height, color);
        graphics.renderOutline(x, y, NODE_WIDTH, height, 0xFF9AAABD);
        drawFit(graphics, node.id().value() + "  " + node.nodeType(), x + 5, y + 5, NODE_WIDTH - 10, 0xFFFFFFFF);
        int inputIndex = 0;
        int outputIndex = 0;
        for (BlueprintPin pin : node.pins()) {
            int pinX = pin.direction() == BlueprintPinDirection.INPUT ? x : x + NODE_WIDTH - 6;
            int pinY = y + 24 + (pin.direction() == BlueprintPinDirection.INPUT ? inputIndex++ : outputIndex++) * PIN_ROW;
            graphics.fill(pinX, pinY, pinX + 6, pinY + 6,
                    pin.direction() == BlueprintPinDirection.INPUT ? 0xFF80BFFF : 0xFF80E0B0);
            int labelX = pin.direction() == BlueprintPinDirection.INPUT ? x + 10 : x + 70;
            drawFit(graphics, pin.id().value() + ":" + pin.dataType(), labelX, pinY - 2,
                    NODE_WIDTH - 80, 0xFFD5DDE8);
        }
    }

    private void renderPanelText(GuiGraphics graphics) {
        int paletteWidth = paletteWidth();
        graphics.drawString(font, "Palette", 4, 58, 0xFFD5DDE8);
        graphics.drawString(font, "Inspector", width - inspectorWidth() + 4, 72, 0xFFD5DDE8);
        graphics.drawString(font, "Configuration", width - inspectorWidth() + 4, 90, 0xFF9AAABD);
        graphics.drawString(font, "Constant", width - inspectorWidth() + 4, 126, 0xFF9AAABD);
        BlueprintNode node = selectedNode();
        if (node != null) {
            drawFit(graphics, node.nodeType(), width - inspectorWidth() + 4, 238, inspectorWidth() - 8, 0xFFD5DDE8);
            int pinY = 254;
            for (BlueprintPin pin : node.pins()) {
                if (pinY > canvasBottom() - 12) {
                    break;
                }
                drawFit(graphics, pin.direction() + " " + pin.id().value() + " " + pin.dataType(),
                        width - inspectorWidth() + 4, pinY, inspectorWidth() - 8, 0xFF9AAABD);
                pinY += 11;
            }
        } else if (!editor.state().selectedConnectionIds().isEmpty()) {
            drawFit(graphics, "Connection " + editor.state().selectedConnectionIds().iterator().next(),
                    width - inspectorWidth() + 4, 238, inspectorWidth() - 8, 0xFFD5DDE8);
        }
        String dirty = editor.state().dirty() ? "unsaved" : "saved";
        drawFit(graphics, status + " | " + dirty + " | revision " + serverRevision, 4, 52, width - 8, 0xFFD5DDE8);
        int y = height - 88;
        graphics.drawString(font, "Diagnostics", 4, y - 12, 0xFFD5DDE8);
        if (diagnostics.isEmpty()) {
            graphics.drawString(font, "No diagnostics", 4, y, 0xFF80C998);
        } else {
            int count = Math.min(4, diagnostics.size());
            for (int index = 0; index < count; index++) {
                BlueprintDiagnostic diagnostic = diagnostics.get(index);
                drawFit(graphics, diagnostic.code() + ": " + diagnostic.message(), 4, y + index * 12,
                        width - 8, index == 0 ? 0xFFFFB0A0 : 0xFFD5DDE8);
            }
        }
    }

    private NodeHit nodeAt(double x, double y) {
        List<BlueprintNode> nodes = editor.graph().nodes();
        for (int index = nodes.size() - 1; index >= 0; index--) {
            BlueprintNode node = nodes.get(index);
            BlueprintPosition position = node.id().value().equals(dragNodeId) && dragPosition != null ? dragPosition : node.position();
            int nodeX = screenX(position.x());
            int nodeY = screenY(position.y());
            if (x >= nodeX && x <= nodeX + NODE_WIDTH && y >= nodeY && y <= nodeY + nodeHeight(node)) {
                return new NodeHit(node);
            }
        }
        return null;
    }

    private PinHit pinAt(double x, double y) {
        List<BlueprintNode> nodes = editor.graph().nodes();
        for (int index = nodes.size() - 1; index >= 0; index--) {
            BlueprintNode node = nodes.get(index);
            BlueprintPosition position = node.id().value().equals(dragNodeId) && dragPosition != null ? dragPosition : node.position();
            int nodeX = screenX(position.x());
            int nodeY = screenY(position.y());
            int inputIndex = 0;
            int outputIndex = 0;
            for (BlueprintPin pin : node.pins()) {
                int pinX = pin.direction() == BlueprintPinDirection.INPUT ? nodeX : nodeX + NODE_WIDTH - 6;
                int pinY = nodeY + 24 + (pin.direction() == BlueprintPinDirection.INPUT ? inputIndex++ : outputIndex++) * PIN_ROW;
                if (x >= pinX - 3 && x <= pinX + 9 && y >= pinY - 3 && y <= pinY + 9) {
                    return new PinHit(node, pin, pinX + 3, pinY + 3);
                }
            }
        }
        return null;
    }

    private PinHit pinHit(String nodeId, String pinId) {
        for (BlueprintNode node : editor.graph().nodes()) {
            if (!node.id().value().equals(nodeId)) {
                continue;
            }
            BlueprintPosition position = node.id().value().equals(dragNodeId) && dragPosition != null ? dragPosition : node.position();
            int nodeX = screenX(position.x());
            int nodeY = screenY(position.y());
            int inputIndex = 0;
            int outputIndex = 0;
            for (BlueprintPin pin : node.pins()) {
                int pinX = pin.direction() == BlueprintPinDirection.INPUT ? nodeX : nodeX + NODE_WIDTH - 6;
                int pinY = nodeY + 24 + (pin.direction() == BlueprintPinDirection.INPUT ? inputIndex++ : outputIndex++) * PIN_ROW;
                if (pin.id().value().equals(pinId)) {
                    return new PinHit(node, pin, pinX + 3, pinY + 3);
                }
            }
        }
        return null;
    }

    private BlueprintConnection connectionAt(double x, double y) {
        for (BlueprintConnection connection : editor.graph().connections()) {
            PinHit source = pinHit(connection.sourceNodeId().value(), connection.sourcePinId().value());
            PinHit destination = pinHit(connection.destinationNodeId().value(), connection.destinationPinId().value());
            if (source == null || destination == null) {
                continue;
            }
            int middle = (source.screenX() + destination.screenX()) / 2;
            if (distanceToSegment(x, y, source.screenX(), source.screenY(), middle, source.screenY()) < 5
                    || distanceToSegment(x, y, middle, source.screenY(), middle, destination.screenY()) < 5
                    || distanceToSegment(x, y, middle, destination.screenY(), destination.screenX(), destination.screenY()) < 5) {
                return connection;
            }
        }
        return null;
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

    private int nodeHeight(BlueprintNode node) {
        int inputs = 0;
        int outputs = 0;
        for (BlueprintPin pin : node.pins()) {
            if (pin.direction() == BlueprintPinDirection.INPUT) {
                inputs++;
            } else {
                outputs++;
            }
        }
        return Math.max(48, 30 + Math.max(inputs, outputs) * PIN_ROW);
    }

    private int screenX(double worldX) {
        return (int) Math.round(canvasLeft() + (worldX - editor.state().viewport().x()) * editor.state().viewport().zoom());
    }

    private int screenY(double worldY) {
        return (int) Math.round(canvasTop() + (worldY - editor.state().viewport().y()) * editor.state().viewport().zoom());
    }

    private boolean inCanvas(double x, double y) {
        return x >= canvasLeft() && x <= canvasRight() && y >= canvasTop() && y <= canvasBottom();
    }

    private int canvasLeft() {
        return paletteWidth() + 8;
    }

    private int canvasRight() {
        return width - inspectorWidth() - 8;
    }

    private int canvasTop() {
        return 72;
    }

    private int canvasBottom() {
        return Math.max(canvasTop() + 1, height - 96);
    }

    private int paletteWidth() {
        return Math.max(104, Math.min(160, width / 4));
    }

    private int inspectorWidth() {
        return Math.max(120, Math.min(180, width / 4));
    }

    private String categoryLabel() {
        return "Category: " + CATEGORIES.get(categoryIndex);
    }

    private Button addToolbarButton(int x, int y, int width, String label, Button.OnPress press) {
        return addRenderableWidget(Button.builder(Component.literal(label), press).bounds(x, y, width, 20).build());
    }

    private void drawFit(GuiGraphics graphics, String text, int x, int y, int maximumWidth, int color) {
        if (maximumWidth <= 0) {
            return;
        }
        String value = text == null ? "" : text;
        if (font.width(value) > maximumWidth) {
            while (!value.isEmpty() && font.width(value + "...") > maximumWidth) {
                value = value.substring(0, value.length() - 1);
            }
            value = value + "...";
        }
        graphics.drawString(font, value, x, y, color);
    }

    private record NodeHit(BlueprintNode node) {
    }

    private record PinHit(BlueprintNode node, BlueprintPin pin, int screenX, int screenY) {
    }
}
