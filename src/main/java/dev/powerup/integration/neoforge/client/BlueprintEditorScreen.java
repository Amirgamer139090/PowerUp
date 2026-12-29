package dev.powerup.integration.neoforge.client;

import dev.powerup.blueprint.BlueprintConnection;
import dev.powerup.blueprint.BlueprintDiagnostic;
import dev.powerup.blueprint.BlueprintMetadata;
import dev.powerup.blueprint.BlueprintNode;
import dev.powerup.blueprint.BlueprintNodeCategory;
import dev.powerup.blueprint.BlueprintNodeRegistry;
import dev.powerup.blueprint.BlueprintNodeTypeDefinition;
import dev.powerup.blueprint.BlueprintPosition;
import dev.powerup.blueprint.editor.BlueprintEditor;
import dev.powerup.blueprint.editor.BlueprintEditorLayout;
import dev.powerup.blueprint.editor.BlueprintEditorOperationResult;
import dev.powerup.blueprint.editor.BlueprintEditorSyncPolicy;
import dev.powerup.blueprint.editor.BlueprintGraphCodec;
import dev.powerup.integration.neoforge.BlueprintEditorRequestPayload;
import dev.powerup.integration.neoforge.BlueprintEditorSyncPayload;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

public final class BlueprintEditorScreen extends Screen implements BlueprintCanvasInput.Listener {
    private static final int CONTEXT_ROW_HEIGHT = 18;
    private static final int CONTEXT_WIDTH = 190;

    private final BlueprintEditorSyncPayload initial;
    private final BlueprintNodeRegistry registry;
    private BlueprintEditor editor;
    private BlueprintEditorLayout layout;
    private BlueprintCanvasInput canvasInput;
    private final BlueprintEditorPanels panels = new BlueprintEditorPanels();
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
    private Button undoButton;
    private Button redoButton;
    private Button reloadButton;
    private Button fitButton;
    private Button gridButton;
    private Button resetButton;
    private Button apply;
    private Button delete;
    private Button disconnect;
    private final List<Button> paletteButtons = new ArrayList<>();
    private final Set<BlueprintNodeCategory> collapsedCategories = EnumSet.noneOf(BlueprintNodeCategory.class);
    private int libraryPage;
    private int libraryPages = 1;
    private boolean replaceNextSync;
    private boolean closeSent;
    private boolean contextMenuOpen;
    private double contextMenuX;
    private double contextMenuY;
    private List<ContextItem> contextItems = List.of();

    public BlueprintEditorScreen(BlueprintEditorSyncPayload initial, BlueprintEditor editor) {
        super(Component.literal("Power Up! Blueprint Editor"));
        this.initial = initial;
        this.editor = editor;
        this.registry = editor.registry();
        this.serverRevision = initial.revision();
        this.writable = initial.writable();
        this.diagnostics = initial.diagnostics();
        this.layout = BlueprintEditorLayout.create(320, 240);
        this.canvasInput = new BlueprintCanvasInput(this);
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
        status = payload.code();
        diagnostics = payload.diagnostics();
        if (!payload.success()) {
            updateMutationControls();
            updateInspector();
            return;
        }
        if (payload.graphBytes().length == 0) {
            status = "EMPTY_SYNC";
            updateMutationControls();
            return;
        }
        if (BlueprintEditorSyncPolicy.isStale(serverRevision, payload.revision())) {
            status = "STALE_SYNC";
            diagnostics = List.of(new BlueprintDiagnostic("STALE_SYNC",
                    "Ignoring an older server snapshot", "blueprint-editor"));
            updateMutationControls();
            updateInspector();
            return;
        }
        try {
            var graph = BlueprintGraphCodec.decodeForEditing(payload.graphBytes(), registry);
            BlueprintEditorSyncPolicy.Action action = BlueprintEditorSyncPolicy.evaluate(serverRevision,
                    payload.revision(), editor.state().dirty(), graph.equals(editor.graph()), replace);
            if (action == BlueprintEditorSyncPolicy.Action.PRESERVE_DRAFT) {
                status = "SERVER_GRAPH_DIFFERS";
                diagnostics = new ArrayList<>(editor.state().diagnostics());
                diagnostics.add(new BlueprintDiagnostic("SERVER_GRAPH_DIFFERS",
                        "The server has a newer graph; reload explicitly before saving", "blueprint-editor"));
            } else if (action == BlueprintEditorSyncPolicy.Action.REPLACE) {
                BlueprintEditorOperationResult result = editor.replaceFromServer(graph);
                if (!result.isSuccess()) {
                    status = "INVALID_SERVER_GRAPH";
                    diagnostics = result.diagnostics();
                    return;
                }
                serverRevision = payload.revision();
                diagnostics = editor.state().diagnostics();
                status = "SYNCED";
                if (programName != null) {
                    programName.setValue(editor.programName());
                }
            } else if (action == BlueprintEditorSyncPolicy.Action.MARK_SAVED) {
                editor.markSaved();
                serverRevision = payload.revision();
                diagnostics = editor.state().diagnostics();
                status = "SAVED";
            }
        } catch (RuntimeException error) {
            status = "INVALID_SERVER_GRAPH";
            diagnostics = List.of(new BlueprintDiagnostic("BLUEPRINT_EDITOR_INVALID_SERVER_GRAPH",
                    "The server graph could not be decoded", error.getClass().getSimpleName()));
        }
        updateMutationControls();
        updateInspector();
    }

    @Override
    protected void init() {
        canvasInput.cancelInteraction();
        layout = BlueprintEditorLayout.create(width, height);
        clearWidgets();
        paletteButtons.clear();
        contextMenuOpen = false;
        createToolbar();
        createLibrary();
        createInspector();
        rebuildLibrary();
        updateInspector();
        updateMutationControls();
    }

    private void createToolbar() {
        int gap = 4;
        int buttonWidth = Math.max(28, Math.min(64, (width - 16 - gap * 7) / 8));
        int x = 8;
        saveButton = addToolbarButton(x, 5, buttonWidth, "Save", button -> request(BlueprintEditorRequestPayload.SAVE));
        x += buttonWidth + gap;
        compileButton = addToolbarButton(x, 5, buttonWidth, "Compile",
                button -> request(BlueprintEditorRequestPayload.COMPILE));
        x += buttonWidth + gap;
        undoButton = addToolbarButton(x, 5, buttonWidth, "Undo", button -> undo());
        x += buttonWidth + gap;
        redoButton = addToolbarButton(x, 5, buttonWidth, "Redo", button -> redo());
        x += buttonWidth + gap;
        reloadButton = addToolbarButton(x, 5, buttonWidth, "Reload", button -> reload());
        x += buttonWidth + gap;
        fitButton = addToolbarButton(x, 5, buttonWidth, "Fit", button -> canvasInput.fit());
        x += buttonWidth + gap;
        gridButton = addToolbarButton(x, 5, buttonWidth, "Grid", button -> toggleGrid());
        x += buttonWidth + gap;
        resetButton = addToolbarButton(x, 5, buttonWidth, "Reset", button -> reset());
        programName = new EditBox(font, 8, 29, Math.max(20, width - 16), 18, Component.literal("Program name"));
        programName.setMaxLength(128);
        programName.setValue(editor.programName());
        programName.setEditable(writable);
        addRenderableWidget(programName);
    }

    private void createLibrary() {
        int libraryWidth = Math.max(20, layout.libraryWidth() - 16);
        search = new EditBox(font, layout.libraryLeft() + 8, layout.canvasTop() + 21, libraryWidth, 18,
                Component.literal("Search nodes"));
        search.setMaxLength(64);
        search.setHint(Component.literal("Search nodes"));
        search.setResponder(value -> {
            libraryPage = 0;
            rebuildLibrary();
        });
        addRenderableWidget(search);
    }

    private void createInspector() {
        configuration = null;
        constantValue = null;
        apply = null;
        delete = null;
        disconnect = null;
        if (!layout.inspectorVisible()) {
            return;
        }
        int x = layout.inspectorLeft() + 8;
        int inspectorWidth = Math.max(20, layout.inspectorWidth() - 16);
        configuration = new EditBox(font, x, layout.canvasBottom() - 100, inspectorWidth, 18,
                Component.literal("Configuration"));
        configuration.setMaxLength(256);
        configuration.setHint(Component.literal("key=value entries"));
        addRenderableWidget(configuration);
        constantValue = new EditBox(font, x, layout.canvasBottom() - 78, inspectorWidth, 18,
                Component.literal("Constant value"));
        constantValue.setMaxLength(256);
        constantValue.setHint(Component.literal("Constant value"));
        addRenderableWidget(constantValue);
        apply = addToolbarButton(x, layout.canvasBottom() - 54, inspectorWidth, "Apply configuration",
                button -> applyInspector());
        int smallGap = 4;
        int smallWidth = Math.max(20, (inspectorWidth - smallGap * 2) / 3);
        delete = addToolbarButton(x, layout.canvasBottom() - 30, smallWidth, "Delete", button -> deleteSelection());
        disconnect = addToolbarButton(x + smallWidth + smallGap, layout.canvasBottom() - 30, smallWidth, "Disconnect",
                button -> disconnect());
        addToolbarButton(x + (smallWidth + smallGap) * 2, layout.canvasBottom() - 30, smallWidth, "Fit",
                button -> canvasInput.fit());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0xFF10151B);
        canvasInput.render(graphics, mouseX, mouseY);
        panels.render(graphics, font, canvasInput.view(), status, serverRevision, diagnostics);
        renderLibraryFooter(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderContextMenu(graphics, mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (contextMenuOpen) {
            if (event.button() == 0 && contextMenuContains(event.x(), event.y())) {
                ContextItem item = contextItemAt(event.x(), event.y());
                closeContextMenu();
                if (item != null) {
                    item.action().run();
                }
            } else {
                closeContextMenu();
            }
            return true;
        }
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        if (canvasInput.mouseClicked(event, doubleClick)) {
            return true;
        }
        int diagnostic = panels.diagnosticAt(canvasInput.view(), event.x(), event.y(), diagnostics.size());
        if (diagnostic >= 0) {
            navigateDiagnostic(diagnostic);
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        if (contextMenuOpen) {
            return true;
        }
        return canvasInput.mouseDragged(event, deltaX, deltaY) || super.mouseDragged(event, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (contextMenuOpen) {
            return true;
        }
        return canvasInput.mouseReleased(event) || super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (contextMenuOpen) {
            closeContextMenu();
        }
        return canvasInput.mouseScrolled(mouseX, mouseY, horizontal, vertical)
                || super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
            if (contextMenuOpen) {
                closeContextMenu();
            } else if (editor.state().pendingConnection() != null) {
                canvasInput.cancelPendingConnection();
            } else {
                onClose();
            }
            return true;
        }
        if (isEditingText()) {
            return super.keyPressed(event);
        }
        if (event.key() == GLFW.GLFW_KEY_DELETE) {
            canvasInput.deleteSelection();
            return true;
        }
        if (event.hasControlDown() && event.key() == GLFW.GLFW_KEY_Z) {
            if (event.hasShiftDown()) {
                redo();
            } else {
                undo();
            }
            return true;
        }
        if (event.hasControlDown() && event.key() == GLFW.GLFW_KEY_Y) {
            redo();
            return true;
        }
        if (event.hasControlDown() && event.key() == GLFW.GLFW_KEY_S) {
            request(BlueprintEditorRequestPayload.SAVE);
            return true;
        }
        if (event.hasControlDown() && event.key() == GLFW.GLFW_KEY_A) {
            Set<String> ids = editor.graph().nodes().stream().map(node -> node.id().value())
                    .collect(java.util.stream.Collectors.toCollection(java.util.TreeSet::new));
            perform(editor.selectNodes(ids));
            selectionChanged();
            return true;
        }
        if (event.key() == GLFW.GLFW_KEY_F) {
            canvasInput.fit();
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
        if (result == null) {
            return;
        }
        if (result.isSuccess()) {
            status = "";
            diagnostics = editor.state().diagnostics();
        } else {
            diagnostics = result.diagnostics();
            status = diagnostics.isEmpty() ? "EDIT_FAILED" : diagnostics.getFirst().code();
        }
        updateMutationControls();
        updateInspector();
    }

    @Override
    public void selectionChanged() {
        updateMutationControls();
        updateInspector();
    }

    @Override
    public void readOnly() {
        status = "READ_ONLY";
    }

    @Override
    public void showContextMenu(BlueprintCanvasInput.ContextTarget target, double x, double y) {
        contextMenuX = x;
        contextMenuY = y;
        contextItems = buildContextItems(target);
        contextMenuOpen = !contextItems.isEmpty();
    }

    @Override
    public void closeContextMenu() {
        contextMenuOpen = false;
        contextItems = List.of();
    }

    private List<ContextItem> buildContextItems(BlueprintCanvasInput.ContextTarget target) {
        List<ContextItem> items = new ArrayList<>();
        if (writable && !editor.state().selectedNodeIds().isEmpty()) {
            items.add(new ContextItem("Delete selection", this::deleteSelection));
        } else if (writable && target.connection() != null) {
            items.add(new ContextItem("Disconnect", this::disconnect));
        }
        if (editor.state().pendingConnection() != null) {
            items.add(new ContextItem("Cancel connection", canvasInput::cancelPendingConnection));
        }
        items.add(new ContextItem("Fit graph", canvasInput::fit));
        items.add(new ContextItem("Reset view", canvasInput::resetView));
        items.add(new ContextItem("Toggle grid", this::toggleGrid));
        return List.copyOf(items);
    }

    private void request(byte action) {
        if (!writable && (action == BlueprintEditorRequestPayload.SAVE || action == BlueprintEditorRequestPayload.COMPILE
                || action == BlueprintEditorRequestPayload.RESET)) {
            readOnly();
            return;
        }
        if (programName == null) {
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
            if (action == BlueprintEditorRequestPayload.RELOAD || action == BlueprintEditorRequestPayload.RESET) {
                replaceNextSync = false;
            }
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
        if (!writable) {
            readOnly();
            return;
        }
        perform(editor.undo());
        selectionChanged();
    }

    private void redo() {
        if (!writable) {
            readOnly();
            return;
        }
        perform(editor.redo());
        selectionChanged();
    }

    private void reload() {
        request(BlueprintEditorRequestPayload.RELOAD);
    }

    private void reset() {
        request(BlueprintEditorRequestPayload.RESET);
    }

    private void toggleGrid() {
        canvasInput.toggleGrid();
        if (gridButton != null) {
            gridButton.setMessage(Component.literal(canvasInput.gridVisible() ? "Grid" : "Grid off"));
        }
    }

    private void rebuildLibrary() {
        for (Button button : paletteButtons) {
            removeWidget(button);
        }
        paletteButtons.clear();
        if (search == null) {
            return;
        }
        List<LibraryRow> rows = libraryRows();
        int visible = libraryVisibleCount();
        libraryPages = visible == 0 ? 1 : Math.max(1, (rows.size() + visible - 1) / visible);
        libraryPage = Math.floorMod(libraryPage, libraryPages);
        int start = visible == 0 ? 0 : libraryPage * visible;
        int rowY = layout.canvasTop() + 45;
        for (int index = start; index < Math.min(start + visible, rows.size()); index++) {
            LibraryRow row = rows.get(index);
            int y = rowY + (index - start) * 20;
            if (row.definition() == null) {
                boolean collapsed = collapsedCategories.contains(row.category());
                Button button = Button.builder(Component.literal((collapsed ? "+ " : "- ") + row.category().name()),
                        pressed -> toggleCategory(row.category())).bounds(layout.libraryLeft() + 8, y,
                        Math.max(20, layout.libraryWidth() - 16), 18).build();
                paletteButtons.add(addRenderableWidget(button));
            } else {
                Button button = Button.builder(Component.literal(row.definition().displayName()),
                        pressed -> addDefinition(row.definition())).bounds(layout.libraryLeft() + 8, y,
                        Math.max(20, layout.libraryWidth() - 16), 18).build();
                button.active = writable;
                button.setTooltip(Tooltip.create(Component.literal(row.definition().description())));
                paletteButtons.add(addRenderableWidget(button));
            }
        }
        if (visible > 0) {
            int footerY = layout.canvasBottom() - 20;
            Button previous = Button.builder(Component.literal("<"), pressed -> changeLibraryPage(-1))
                    .bounds(layout.libraryLeft() + 8, footerY, 30, 18).build();
            Button next = Button.builder(Component.literal(">"), pressed -> changeLibraryPage(1))
                    .bounds(layout.libraryRight() - 38, footerY, 30, 18).build();
            previous.active = libraryPages > 1;
            next.active = libraryPages > 1;
            paletteButtons.add(addRenderableWidget(previous));
            paletteButtons.add(addRenderableWidget(next));
        }
        updateMutationControls();
    }

    private List<LibraryRow> libraryRows() {
        String query = search == null ? "" : search.getValue().trim().toLowerCase(Locale.ROOT);
        List<LibraryRow> rows = new ArrayList<>();
        for (BlueprintNodeCategory category : BlueprintNodeCategory.values()) {
            List<BlueprintNodeTypeDefinition> definitions = registry.snapshot().stream()
                    .filter(definition -> definition.category() == category)
                    .filter(definition -> query.isEmpty() || definition.displayName().toLowerCase(Locale.ROOT).contains(query)
                            || definition.typeId().value().toLowerCase(Locale.ROOT).contains(query))
                    .sorted(Comparator.comparing(BlueprintNodeTypeDefinition::displayName)
                            .thenComparing(definition -> definition.typeId().value()))
                    .toList();
            if (definitions.isEmpty()) {
                continue;
            }
            rows.add(new LibraryRow(category, null));
            if (!collapsedCategories.contains(category)) {
                for (BlueprintNodeTypeDefinition definition : definitions) {
                    rows.add(new LibraryRow(category, definition));
                }
            }
        }
        return rows;
    }

    private int libraryVisibleCount() {
        int available = layout.canvasBottom() - (layout.canvasTop() + 45) - 26;
        return Math.max(0, available / 20);
    }

    private void toggleCategory(BlueprintNodeCategory category) {
        if (!collapsedCategories.add(category)) {
            collapsedCategories.remove(category);
        }
        libraryPage = 0;
        rebuildLibrary();
    }

    private void changeLibraryPage(int amount) {
        libraryPage = Math.floorMod(libraryPage + amount, libraryPages);
        rebuildLibrary();
    }

    private void renderLibraryFooter(GuiGraphics graphics) {
        if (libraryPages <= 1) {
            return;
        }
        String page = (libraryPage + 1) + "/" + libraryPages;
        int x = layout.libraryLeft() + 42;
        int maximum = Math.max(0, layout.libraryWidth() - 84);
        if (font.width(page) <= maximum) {
            graphics.drawString(font, page, x, layout.canvasBottom() - 15, 0xFF9AAABD);
        }
    }

    private void addDefinition(BlueprintNodeTypeDefinition definition) {
        if (!writable) {
            readOnly();
            return;
        }
        int index = editor.graph().nodes().size();
        BlueprintPosition position = BlueprintPosition.of(40 + (index % 4) * 190, 40 + (index / 4 % 4) * 140);
        BlueprintEditorOperationResult result = editor.addNode(definition.typeId().value(), position, null);
        perform(result);
        if (result.isSuccess() && !editor.graph().nodes().isEmpty()) {
            BlueprintNode added = editor.graph().nodes().getLast();
            perform(editor.selectNode(added.id().value()));
        }
        selectionChanged();
    }

    private void applyInspector() {
        if (!writable) {
            readOnly();
            return;
        }
        BlueprintNode node = selectedNode();
        if (node == null || configuration == null || constantValue == null) {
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
            } else if (node.nodeType().equals("powerup:logic/compare")) {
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

    private void deleteSelection() {
        canvasInput.deleteSelection();
        selectionChanged();
    }

    private void disconnect() {
        if (!writable) {
            readOnly();
            return;
        }
        if (!editor.state().selectedConnectionIds().isEmpty()) {
            perform(editor.disconnect(editor.state().selectedConnectionIds().iterator().next()));
        }
        selectionChanged();
    }

    private void updateMutationControls() {
        if (saveButton != null) {
            saveButton.active = writable;
            compileButton.active = writable;
            undoButton.active = writable && editor.state().canUndo();
            redoButton.active = writable && editor.state().canRedo();
            reloadButton.active = true;
            fitButton.active = true;
            resetButton.active = writable;
            programName.setEditable(writable);
            gridButton.setMessage(Component.literal(canvasInput.gridVisible() ? "Grid" : "Grid off"));
            for (Button button : paletteButtons) {
                if (button.getMessage().getString().startsWith("+ ") || button.getMessage().getString().startsWith("- ")
                        || button.getMessage().getString().equals("<") || button.getMessage().getString().equals(">")) {
                    button.active = true;
                } else {
                    button.active = writable;
                }
            }
        }
    }

    private void updateInspector() {
        if (configuration == null || constantValue == null || apply == null || delete == null || disconnect == null) {
            return;
        }
        BlueprintNode node = selectedNode();
        boolean hasNode = node != null;
        BlueprintNodeTypeDefinition definition = node == null ? null : registry.lookup(node.nodeType()).orElse(null);
        boolean hasConfiguration = definition != null && (!definition.configurationSchema().entries().isEmpty()
                || node.nodeType().startsWith("powerup:constant/"));
        configuration.setEditable(hasNode && writable && hasConfiguration);
        constantValue.setEditable(hasNode && writable && node.nodeType().startsWith("powerup:constant/"));
        apply.active = hasNode && writable && hasConfiguration;
        delete.active = writable && !editor.state().selectedNodeIds().isEmpty();
        disconnect.active = writable && !editor.state().selectedConnectionIds().isEmpty();
        if (node == null) {
            configuration.setValue("");
            constantValue.setValue("");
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
        if (editor.state().selectedNodeIds().size() != 1) {
            return null;
        }
        String id = editor.state().selectedNodeIds().iterator().next();
        return editor.graph().nodes().stream().filter(node -> node.id().value().equals(id)).findFirst().orElse(null);
    }

    private boolean isEditingText() {
        return programName != null && programName.isFocused() || search != null && search.isFocused()
                || configuration != null && configuration.isFocused() || constantValue != null && constantValue.isFocused();
    }

    private void navigateDiagnostic(int index) {
        if (index < 0 || index >= diagnostics.size()) {
            return;
        }
        String context = diagnostics.get(index).context();
        for (BlueprintNode node : editor.graph().nodes()) {
            if (context.equals(node.id().value()) || context.startsWith(node.id().value() + ":")) {
                perform(editor.selectNode(node.id().value()));
                selectionChanged();
                status = "DIAGNOSTIC_NODE";
                return;
            }
        }
        status = "NO_NODE_FOR_DIAGNOSTIC";
    }

    private Button addToolbarButton(int x, int y, int width, String label, Button.OnPress press) {
        return addRenderableWidget(Button.builder(Component.literal(label), press).bounds(x, y, width, 18).build());
    }

    private void renderContextMenu(GuiGraphics graphics, int mouseX, int mouseY) {
        if (!contextMenuOpen || contextItems.isEmpty()) {
            return;
        }
        int x = (int) Math.max(0, Math.min(width - CONTEXT_WIDTH, contextMenuX));
        int y = (int) Math.max(0, Math.min(height - contextItems.size() * CONTEXT_ROW_HEIGHT - 8, contextMenuY));
        int height = contextItems.size() * CONTEXT_ROW_HEIGHT + 8;
        graphics.fill(x, y, x + CONTEXT_WIDTH, y + height, 0xFF202833);
        graphics.renderOutline(x, y, CONTEXT_WIDTH, height, 0xFF7E8D9E);
        for (int index = 0; index < contextItems.size(); index++) {
            int rowY = y + 4 + index * CONTEXT_ROW_HEIGHT;
            if (mouseX >= x && mouseX < x + CONTEXT_WIDTH && mouseY >= rowY && mouseY < rowY + CONTEXT_ROW_HEIGHT) {
                graphics.fill(x + 2, rowY, x + CONTEXT_WIDTH - 2, rowY + CONTEXT_ROW_HEIGHT, 0xFF354556);
            }
            graphics.drawString(font, contextItems.get(index).label(), x + 7, rowY + 5, 0xFFE4EBF2);
        }
    }

    private boolean contextMenuContains(double x, double y) {
        int menuX = (int) Math.max(0, Math.min(width - CONTEXT_WIDTH, contextMenuX));
        int menuY = (int) Math.max(0, Math.min(height - contextItems.size() * CONTEXT_ROW_HEIGHT - 8, contextMenuY));
        return x >= menuX && x < menuX + CONTEXT_WIDTH && y >= menuY
                && y < menuY + contextItems.size() * CONTEXT_ROW_HEIGHT + 8;
    }

    private ContextItem contextItemAt(double x, double y) {
        int menuX = (int) Math.max(0, Math.min(width - CONTEXT_WIDTH, contextMenuX));
        int menuY = (int) Math.max(0, Math.min(height - contextItems.size() * CONTEXT_ROW_HEIGHT - 8, contextMenuY));
        int index = (int) ((y - menuY - 4) / CONTEXT_ROW_HEIGHT);
        return index >= 0 && index < contextItems.size() && x >= menuX && x < menuX + CONTEXT_WIDTH ? contextItems.get(index)
                : null;
    }

    private record LibraryRow(BlueprintNodeCategory category, BlueprintNodeTypeDefinition definition) {
    }

    private record ContextItem(String label, Runnable action) {
    }
}
