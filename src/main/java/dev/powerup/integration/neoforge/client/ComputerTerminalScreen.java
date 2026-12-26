package dev.powerup.integration.neoforge.client;

import dev.powerup.integration.neoforge.ComputerShellRequestPayload;
import dev.powerup.integration.neoforge.ComputerShellSyncPayload;
import dev.powerup.integration.neoforge.ComputerTerminalRequestPayload;
import dev.powerup.integration.neoforge.ComputerTerminalSyncPayload;
import dev.powerup.integration.neoforge.SourceEditorRequestPayload;
import dev.powerup.integration.neoforge.SourceEditorSyncPayload;
import dev.powerup.runtime.computer.ComputerShell;
import dev.powerup.runtime.computer.SourceDiagnostic;
import dev.powerup.runtime.computer.SourceEditorDocument;
import dev.powerup.runtime.computer.SourceEditorLimits;
import dev.powerup.runtime.computer.SourceHighlighter;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

public final class ComputerTerminalScreen extends Screen {
    static final int HEADER_HEIGHT = 62;
    private static final int OUTPUT_TOP = 104;
    private static final int OUTPUT_LINE_HEIGHT = 12;
    private static final int MAX_HISTORY = 32;

    private final ComputerTerminalSyncPayload initial;
    private ComputerTerminalSyncPayload sync;
    private EditBox programId;
    private EditBox commandInput;
    private Button previousProgram;
    private Button nextProgram;
    private Button selectProgram;
    private Button run;
    private Button stop;
    private Button restart;
    private Button blueprintButton;
    private Button refreshButton;
    private Button sourceModeButton;
    private int programIndex;
    private int refreshTicks;
    private String localStatus = "";
    private boolean closeSent;
    private final List<String> history = new ArrayList<>();
    private int historyIndex = -1;
    private int outputScroll;
    private boolean clearOutput;
    private String shellWorkingDirectory = "/";
    private long shellStorageUsed;
    private long shellStorageQuota;
    private List<String> shellOutput = List.of();
    private List<String> outputLines = List.of();
    private SourceEditorSyncPayload sourceSync;
    private SourceEditorDocument sourceDocument = new SourceEditorDocument("");
    private EditBox sourcePathInput;
    private Button sourcePrevious;
    private Button sourceNext;
    private Button sourceOpen;
    private Button sourceNew;
    private Button sourceSaveAs;
    private Button sourceRename;
    private Button sourceDelete;
    private Button sourceReload;
    private Button sourceSave;
    private Button sourceCompile;
    private Button sourceRun;
    private Button sourceStop;
    private Button sourceClear;
    private Button sourceBack;
    private boolean sourceMode;
    private int sourceFileIndex;
    private int sourceScroll;
    private int sourceDiagnosticScroll;
    private byte pendingSourceAction = -1;
    private boolean reloadArmed;
    private List<SourceHighlighter.Highlight> sourceHighlights = List.of();
    private List<SourceDiagnostic> sourceDiagnostics = List.of();
    private List<String> sourceOutput = List.of();

    public ComputerTerminalScreen(ComputerTerminalSyncPayload initial) {
        super(Component.literal("Power Up! Computer Terminal"));
        this.initial = initial;
        this.sync = initial;
        this.shellStorageQuota = initial.storageCapacityBytes();
        rebuildOutput();
    }

    public boolean matches(ComputerTerminalSyncPayload payload) {
        return initial.pos() == payload.pos() && initial.deviceId().equals(payload.deviceId());
    }

    public boolean matches(ComputerShellSyncPayload payload) {
        return initial.pos() == payload.pos() && initial.deviceId().equals(payload.deviceId());
    }

    public void applySync(ComputerTerminalSyncPayload payload) {
        if (!matches(payload)) {
            return;
        }
        sync = payload;
        localStatus = payload.success() ? "" : payload.code();
        if (shellStorageQuota == 0) {
            shellStorageQuota = payload.storageCapacityBytes();
        }
        rebuildOutput();
        if (programId != null && !programId.isFocused()) {
            String selected = payload.selectedProgram();
            if (selected.isEmpty() && !payload.programs().isEmpty()) {
                selected = payload.programs().getFirst();
            }
            programId.setValue(selected);
            programIndex = Math.max(0, payload.programs().indexOf(selected));
        }
        updateControls();
    }

    public void applyShellSync(ComputerShellSyncPayload payload) {
        if (!matches(payload)) {
            return;
        }
        shellWorkingDirectory = payload.workingDirectory();
        shellStorageUsed = payload.storageUsedBytes();
        shellStorageQuota = payload.storageQuotaBytes();
        shellOutput = payload.output();
        clearOutput = payload.clearScreen();
        localStatus = payload.success() ? "" : payload.code();
        outputScroll = 0;
        rebuildOutput();
    }

    public boolean matches(SourceEditorSyncPayload payload) {
        return initial.pos() == payload.pos() && initial.deviceId().equals(payload.deviceId());
    }

    public void applySourceSync(SourceEditorSyncPayload payload) {
        if (!matches(payload)) {
            return;
        }
        byte action = pendingSourceAction;
        pendingSourceAction = -1;
        boolean dirty = sourceDocument.dirty();
        boolean acceptRevision = payload.sourceIncluded() || payload.success()
                && (!dirty || action == SourceEditorRequestPayload.SAVE);
        if (acceptRevision) {
            sourceSync = payload;
        }
        sourceDiagnostics = payload.diagnostics();
        sourceOutput = payload.output();
        if (payload.sourceIncluded()) {
            sourceDocument.reload(payload.source());
            sourceHighlights = SourceHighlighter.highlight(payload.source());
            sourceScroll = 0;
        } else if (action == SourceEditorRequestPayload.DELETE && payload.selectedPath().isEmpty()) {
            sourceDocument.reload("");
            sourceHighlights = List.of();
        }
        if (payload.success() && (action == SourceEditorRequestPayload.SAVE
                || action == SourceEditorRequestPayload.CREATE)) {
            sourceDocument.markSaved();
        }
        if (acceptRevision && sourcePathInput != null && !sourcePathInput.isFocused()) {
            sourcePathInput.setValue(payload.selectedPath());
        }
        if (acceptRevision) {
            sourceFileIndex = Math.max(0, payload.files().indexOf(payload.selectedPath()));
        }
        localStatus = payload.success() ? "" : payload.code();
        reloadArmed = false;
        updateControls();
    }

    private void rebuildOutput() {
        if (clearOutput) {
            outputLines = List.of();
            return;
        }
        List<String> combined = new ArrayList<>(shellOutput.size() + sync.output().size());
        combined.addAll(shellOutput);
        combined.addAll(sync.output());
        outputLines = List.copyOf(combined);
    }

    @Override
    protected void init() {
        programId = new EditBox(font, 40, 62, Math.max(40, width - 190), 18, Component.literal("Program ID"));
        programId.setMaxLength(64);
        programId.setHint(Component.literal("Saved program ID"));
        programId.setValue(sync.selectedProgram().isEmpty() && !sync.programs().isEmpty()
                ? sync.programs().getFirst() : sync.selectedProgram());
        programId.setEditable(sync.writable());
        addRenderableWidget(programId);
        previousProgram = addButton(8, 62, 28, "<", button -> cycleProgram(-1));
        nextProgram = addButton(width - 150, 62, 28, ">", button -> cycleProgram(1));
        selectProgram = addButton(width - 116, 62, 108, "Select", button -> send(ComputerTerminalRequestPayload.SELECT));
        int buttonWidth = Math.max(34, (width - 32) / 5);
        int y = height - 44;
        run = addButton(8, y, buttonWidth, "Run", button -> send(ComputerTerminalRequestPayload.RUN));
        stop = addButton(8 + buttonWidth + 4, y, buttonWidth, "Stop",
                button -> send(ComputerTerminalRequestPayload.STOP));
        restart = addButton(8 + (buttonWidth + 4) * 2, y, buttonWidth, "Restart",
                button -> send(ComputerTerminalRequestPayload.RESTART));
        blueprintButton = addButton(8 + (buttonWidth + 4) * 3, y, buttonWidth, "Blueprint", button -> openBlueprint());
        sourceModeButton = addButton(8 + (buttonWidth + 4) * 4, y, buttonWidth, "Source", button -> toggleSource());
        refreshButton = addButton(width - 70, 8, 62, "Refresh", button -> refresh());
        commandInput = new EditBox(font, 8, Math.max(OUTPUT_TOP + 24, height - 76), width - 16, 18,
                Component.literal("Command"));
        commandInput.setMaxLength(ComputerShell.MAX_COMMAND_CHARS);
        commandInput.setHint(Component.literal("Command (help)"));
        commandInput.setEditable(sync.writable());
        addRenderableWidget(commandInput);

        sourcePathInput = new EditBox(font, 40, 62, Math.max(40, width - 190), 18,
                Component.literal("Source path"));
        sourcePathInput.setMaxLength(160);
        sourcePathInput.setHint(Component.literal("/programs/name.pys"));
        sourcePathInput.setEditable(sync.writable());
        addRenderableWidget(sourcePathInput);
        sourcePrevious = addButton(8, 62, 28, "<", button -> cycleSource(-1));
        sourceNext = addButton(width - 150, 62, 28, ">", button -> cycleSource(1));
        sourceOpen = addButton(width - 116, 62, 108, "Open", button -> openSource());
        int sourceWidth = Math.max(34, (width - 24) / 5);
        sourceNew = addButton(8, 86, sourceWidth, "New", button -> createSource());
        sourceSaveAs = addButton(12 + sourceWidth, 86, sourceWidth, "Save As", button -> saveSourceAs());
        sourceRename = addButton(16 + sourceWidth * 2, 86, sourceWidth, "Rename", button -> renameSource());
        sourceDelete = addButton(20 + sourceWidth * 3, 86, sourceWidth, "Delete", button -> deleteSource());
        sourceReload = addButton(24 + sourceWidth * 4, 86, sourceWidth, "Reload", button -> reloadSource());
        int sourceActionWidth = Math.max(24, (width - 32) / 6);
        sourceSave = addButton(8, 110, sourceActionWidth, "Save", button -> saveSource());
        sourceCompile = addButton(12 + sourceActionWidth, 110, sourceActionWidth, "Compile", button -> compileSource());
        sourceRun = addButton(16 + sourceActionWidth * 2, 110, sourceActionWidth, "Run", button -> runSource());
        sourceStop = addButton(20 + sourceActionWidth * 3, 110, sourceActionWidth, "Stop", button -> stopSource());
        sourceClear = addButton(24 + sourceActionWidth * 4, 110, sourceActionWidth, "Clear",
                button -> clearSourceDiagnostics());
        sourceBack = addButton(28 + sourceActionWidth * 5, 110, sourceActionWidth, "Back", button -> toggleSource());
        updateControls();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0xFF10151B);
        graphics.fill(0, 0, width, HEADER_HEIGHT, 0xFF1B222B);
        graphics.drawString(font, "POWER UP! COMPUTER", 8, 8, 0xFFE4EBF2);
        drawFit(graphics, sync.deviceId(), 8, 23, width - 82, 0xFF9AAABD);
        if (sourceMode) {
            String selected = sourceSync == null ? "" : sourceSync.selectedPath();
            drawFit(graphics, "SOURCE " + (selected.isEmpty() ? "no file" : selected)
                    + (sourceDocument.dirty() ? " *" : "") + "  |  " + sourceDocument.line() + ":"
                    + sourceDocument.column(), 8, 37, width - 82, 0xFFD5DDE8);
        } else {
            drawFit(graphics, "STATE " + sync.state() + "  |  " + sync.diagnostic(), 8, 37, width - 82,
                    sync.state().equals("ERROR") ? 0xFFFFB0A0 : 0xFFD5DDE8);
        }
        drawFit(graphics, "Energy " + sync.energy() + "/" + sync.energyCapacity() + " FE  |  CPU "
                + sync.cpuInstructionBudget() + "  |  RAM " + sync.ramCapacityBytes(), 8, 51, width - 16, 0xFF9AAABD);
        if (sourceMode) {
            renderSource(graphics);
            if (!localStatus.isBlank()) {
                drawFit(graphics, localStatus, 8, height - 18, width - 16, 0xFFFFB0A0);
            }
            super.render(graphics, mouseX, mouseY, partialTick);
            return;
        }
        drawFit(graphics, "cwd " + shellWorkingDirectory + "  |  storage " + shellStorageUsed + "/"
                + shellStorageQuota, 8, 75, width - 16, 0xFF9AAABD);
        drawFit(graphics, "Program " + (sync.selectedProgram().isEmpty() ? "none" : sync.selectedProgram())
                + "  |  revision " + sync.programRevision() + "  |  saved " + sync.programs().size(), 8, 88,
                width - 16, 0xFFB7C5D4);
        int outputBottom = outputBottom();
        graphics.fill(8, OUTPUT_TOP, width - 8, outputBottom, 0xFF171E26);
        graphics.renderOutline(8, OUTPUT_TOP, width - 16, outputBottom - OUTPUT_TOP, 0xFF35404D);
        renderOutput(graphics, outputBottom);
        if (!localStatus.isBlank()) {
            drawFit(graphics, localStatus, 8, height - 18, width - 16, 0xFFFFB0A0);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void tick() {
        refreshTicks++;
        if (refreshTicks >= 10) {
            refreshTicks = 0;
            if (sourceMode) {
                if (!sourceDocument.dirty()) {
                    sendSource(SourceEditorRequestPayload.REFRESH, selectedSourcePath(), "", "", -1, -1);
                }
            } else {
                send(ComputerTerminalRequestPayload.REFRESH);
            }
        }
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (sourceMode) {
            return sourceKeyPressed(event);
        }
        if (commandInput != null && commandInput.isFocused()) {
            if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
                submitCommand();
                return true;
            }
            if (event.key() == GLFW.GLFW_KEY_UP && !history.isEmpty()) {
                historyIndex = historyIndex < 0 ? history.size() - 1 : Math.max(0, historyIndex - 1);
                commandInput.setValue(history.get(historyIndex));
                return true;
            }
            if (event.key() == GLFW.GLFW_KEY_DOWN && historyIndex >= 0) {
                historyIndex++;
                if (historyIndex >= history.size()) {
                    historyIndex = -1;
                    commandInput.setValue("");
                } else {
                    commandInput.setValue(history.get(historyIndex));
                }
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (sourceMode && (sourcePathInput == null || !sourcePathInput.isFocused())) {
            if (!sourceEditable() || !event.isAllowedChatCharacter()) {
                return true;
            }
            sourceInsert(event.codepointAsString());
            return true;
        }
        return super.charTyped(event);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (sourceMode && event.button() == 0 && event.y() >= sourceTextTop() && event.y() < sourceTextBottom()) {
            clearFocus();
            int line = sourceScroll + (int) ((event.y() - sourceTextTop()) / OUTPUT_LINE_HEIGHT);
            sourceDocument.setCursor(sourceOffsetFromMouse(line, (int) event.x()), event.hasShiftDown());
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (sourceMode) {
            if (mouseY >= sourceTextTop() && mouseY < sourceTextBottom()) {
                int maximum = Math.max(0, sourceDocument.lineCount() - visibleSourceLines());
                sourceScroll = Math.max(0, Math.min(maximum, sourceScroll + (vertical > 0 ? -1 : 1)));
                return true;
            }
            if (mouseY >= sourceDiagnosticTop() && mouseY < sourceDiagnosticBottom()) {
                int maximum = Math.max(0, sourceDiagnostics.size() - visibleSourceDiagnostics());
                sourceDiagnosticScroll = Math.max(0, Math.min(maximum,
                        sourceDiagnosticScroll + (vertical > 0 ? -1 : 1)));
                return true;
            }
        }
        if (mouseY >= OUTPUT_TOP && mouseY <= outputBottom()) {
            int visible = visibleOutputLines();
            int maximum = Math.max(0, outputLines.size() - visible);
            outputScroll = Math.max(0, Math.min(maximum, outputScroll + (vertical > 0 ? 1 : -1)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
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
    public boolean isPauseScreen() {
        return false;
    }

    private boolean sourceEditable() {
        return sourceMode && sourceSync != null && sourceSync.writable() && !selectedSourcePath().isEmpty();
    }

    private String selectedSourcePath() {
        return sourceSync == null ? "" : sourceSync.selectedPath();
    }

    private int sourceTextTop() {
        return 136;
    }

    private int sourceTextBottom() {
        return Math.max(sourceTextTop() + 20, height - 92);
    }

    private int sourceDiagnosticTop() {
        return sourceTextBottom() + 4;
    }

    private int sourceDiagnosticBottom() {
        return height - 24;
    }

    private int visibleSourceLines() {
        return Math.max(1, (sourceTextBottom() - sourceTextTop()) / OUTPUT_LINE_HEIGHT);
    }

    private int visibleSourceDiagnostics() {
        return Math.max(1, (sourceDiagnosticBottom() - sourceDiagnosticTop()) / OUTPUT_LINE_HEIGHT);
    }

    private void sourceChanged() {
        sourceHighlights = SourceHighlighter.highlight(sourceDocument.text());
        int maximum = Math.max(0, sourceDocument.lineCount() - visibleSourceLines());
        sourceScroll = Math.max(0, Math.min(sourceScroll, maximum));
        int cursorLine = sourceDocument.line() - 1;
        if (cursorLine < sourceScroll) {
            sourceScroll = cursorLine;
        } else if (cursorLine >= sourceScroll + visibleSourceLines()) {
            sourceScroll = cursorLine - visibleSourceLines() + 1;
        }
        updateControls();
    }

    private boolean sourceKeyPressed(KeyEvent event) {
        if (sourcePathInput != null && sourcePathInput.isFocused()) {
            return super.keyPressed(event);
        }
        int key = event.key();
        boolean control = event.hasControlDown();
        boolean shift = event.hasShiftDown();
        if (control) {
            switch (key) {
                case GLFW.GLFW_KEY_S -> {
                    if (shift) {
                        saveSourceAs();
                    } else {
                        saveSource();
                    }
                    return true;
                }
                case GLFW.GLFW_KEY_Z -> {
                    if (shift) {
                        sourceDocument.redo();
                    } else {
                        sourceDocument.undo();
                    }
                    sourceChanged();
                    return true;
                }
                case GLFW.GLFW_KEY_Y -> {
                    sourceDocument.redo();
                    sourceChanged();
                    return true;
                }
                case GLFW.GLFW_KEY_A -> {
                    sourceDocument.selectAll();
                    return true;
                }
                case GLFW.GLFW_KEY_C -> {
                    sourceCopy(false);
                    return true;
                }
                case GLFW.GLFW_KEY_X -> {
                    sourceCopy(true);
                    return true;
                }
                case GLFW.GLFW_KEY_V -> {
                    sourcePaste();
                    return true;
                }
                default -> {
                }
            }
        }
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            toggleSource();
            return true;
        }
        if (!sourceEditable()) {
            return true;
        }
        switch (key) {
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> sourceInsertNewline();
            case GLFW.GLFW_KEY_BACKSPACE -> sourceDocument.deleteBackward();
            case GLFW.GLFW_KEY_DELETE -> sourceDocument.deleteForward();
            case GLFW.GLFW_KEY_LEFT -> sourceDocument.moveLeft(shift);
            case GLFW.GLFW_KEY_RIGHT -> sourceDocument.moveRight(shift);
            case GLFW.GLFW_KEY_UP -> sourceDocument.moveVertical(-1, shift);
            case GLFW.GLFW_KEY_DOWN -> sourceDocument.moveVertical(1, shift);
            case GLFW.GLFW_KEY_HOME -> sourceDocument.moveHome(shift);
            case GLFW.GLFW_KEY_END -> sourceDocument.moveEnd(shift);
            case GLFW.GLFW_KEY_TAB -> sourceInsert("    ");
            case GLFW.GLFW_KEY_PAGE_UP -> sourceScroll = Math.max(0, sourceScroll - visibleSourceLines());
            case GLFW.GLFW_KEY_PAGE_DOWN -> sourceScroll = Math.min(Math.max(0, sourceDocument.lineCount()
                    - visibleSourceLines()), sourceScroll + visibleSourceLines());
            default -> {
                return true;
            }
        }
        sourceChanged();
        return true;
    }

    private void sourceCopy(boolean cut) {
        if (!sourceDocument.hasSelection()) {
            return;
        }
        minecraft.keyboardHandler.setClipboard(sourceDocument.text().substring(sourceDocument.selectionStart(),
                sourceDocument.selectionEnd()));
        if (cut && sourceEditable()) {
            sourceDocument.deleteSelection();
            sourceChanged();
        }
    }

    private void sourcePaste() {
        if (!sourceEditable()) {
            return;
        }
        String clipboard = minecraft.keyboardHandler.getClipboard();
        if (clipboard == null || clipboard.isEmpty()) {
            return;
        }
        try {
            sourceDocument.insert(clipboard);
            sourceChanged();
        } catch (IllegalArgumentException error) {
            localStatus = "INVALID_UNICODE";
        }
    }

    private void sourceInsertNewline() {
        List<String> lines = sourceDocument.lines();
        int line = sourceDocument.line() - 1;
        if (line < 0 || line >= lines.size()) {
            sourceInsert("\n");
            return;
        }
        String current = lines.get(line);
        int indentation = 0;
        while (indentation < current.length() && current.charAt(indentation) == ' ') {
            indentation++;
        }
        sourceInsert("\n" + current.substring(0, indentation));
    }

    private void sourceInsert(String value) {
        try {
            sourceDocument.insert(value);
            sourceChanged();
        } catch (IllegalArgumentException error) {
            localStatus = "SOURCE_SIZE_OR_UNICODE_LIMIT";
        }
    }

    private int sourceOffsetFromMouse(int line, int x) {
        List<String> lines = sourceDocument.lines();
        if (line < 0 || line >= lines.size()) {
            return sourceDocument.cursor();
        }
        String value = lines.get(line);
        int start = sourceLineStart(lines, line);
        int offset = 0;
        int width = 0;
        int relativeX = x - 42;
        while (offset < value.length()) {
            int next = value.offsetByCodePoints(offset, 1);
            int nextWidth = font.width(value.substring(offset, next));
            if (width + nextWidth / 2 >= relativeX) {
                return start + offset;
            }
            width += nextWidth;
            offset = next;
        }
        return start + value.length();
    }

    private static int sourceLineStart(List<String> lines, int line) {
        int start = 0;
        for (int index = 0; index < line; index++) {
            start += lines.get(index).length() + 1;
        }
        return start;
    }

    private void toggleSource() {
        if (sourceMode && !canDiscardSource()) {
            return;
        }
        sourceMode = !sourceMode;
        if (sourceMode) {
            sourceDocument.reload("");
            sourceDiagnostics = List.of();
            sourceOutput = List.of();
            sourcePathInput.setValue(selectedSourcePath());
            sendSource(SourceEditorRequestPayload.OPEN, sourcePathInput.getValue(), "", "", -1, -1);
        }
        updateControls();
    }

    private void openSource() {
        if (!canDiscardSource()) {
            return;
        }
        sendSource(SourceEditorRequestPayload.OPEN, sourcePathInput.getValue(), "", "", -1, -1);
    }

    private void cycleSource(int amount) {
        if (sourceSync == null || sourceSync.files().isEmpty() || !canDiscardSource()) {
            return;
        }
        sourceFileIndex = Math.floorMod(sourceFileIndex + amount, sourceSync.files().size());
        String path = sourceSync.files().get(sourceFileIndex);
        sourcePathInput.setValue(path);
        sendSource(SourceEditorRequestPayload.OPEN, path, "", "", -1, -1);
    }

    private void createSource() {
        if (!canDiscardSource()) {
            return;
        }
        sendSource(SourceEditorRequestPayload.CREATE, sourcePathInput.getValue(), "", "", -1, -1);
    }

    private void saveSource() {
        if (selectedSourcePath().isEmpty()) {
            localStatus = "NO_SOURCE_FILE";
            return;
        }
        sendSource(SourceEditorRequestPayload.SAVE, selectedSourcePath(), "", sourceDocument.text(),
                sourceSync.sourceRevision(), sourceSync.programRevision());
    }

    private void saveSourceAs() {
        String path = sourcePathInput.getValue();
        if (path.equals(selectedSourcePath())) {
            saveSource();
            return;
        }
        sendSource(SourceEditorRequestPayload.CREATE, path, "", sourceDocument.text(), -1, -1);
    }

    private void renameSource() {
        if (!canDiscardSource()) {
            return;
        }
        sendSource(SourceEditorRequestPayload.RENAME, selectedSourcePath(), sourcePathInput.getValue(), "",
                sourceSync.sourceRevision(), sourceSync.programRevision());
    }

    private void deleteSource() {
        if (!canDiscardSource()) {
            return;
        }
        sendSource(SourceEditorRequestPayload.DELETE, selectedSourcePath(), "", "", sourceSync.sourceRevision(),
                sourceSync.programRevision());
    }

    private void reloadSource() {
        if (sourceDocument.dirty() && !reloadArmed) {
            reloadArmed = true;
            localStatus = "UNSAVED_CHANGES_CLICK_RELOAD_AGAIN";
            return;
        }
        sendSource(SourceEditorRequestPayload.RELOAD, selectedSourcePath(), "", "", -1, -1);
    }

    private void clearSourceDiagnostics() {
        sourceDiagnostics = List.of();
        sourceDiagnosticScroll = 0;
        localStatus = "";
        updateControls();
    }

    private void compileSource() {
        if (sourceDocument.dirty()) {
            localStatus = "SAVE_BEFORE_COMPILE";
            return;
        }
        if (selectedSourcePath().isEmpty()) {
            localStatus = "NO_SOURCE_FILE";
            return;
        }
        sendSource(SourceEditorRequestPayload.COMPILE, selectedSourcePath(), "", "", sourceSync.sourceRevision(),
                sourceSync.programRevision());
    }

    private void runSource() {
        if (sourceDocument.dirty()) {
            localStatus = "SAVE_BEFORE_RUN";
            return;
        }
        if (selectedSourcePath().isEmpty()) {
            localStatus = "NO_SOURCE_FILE";
            return;
        }
        sendSource(SourceEditorRequestPayload.RUN, selectedSourcePath(), "", "", sourceSync.sourceRevision(),
                sourceSync.programRevision());
    }

    private void stopSource() {
        sendSource(SourceEditorRequestPayload.STOP, selectedSourcePath(), "", "", -1, -1);
    }

    private boolean canDiscardSource() {
        if (sourceDocument.dirty()) {
            localStatus = "UNSAVED_CHANGES";
            return false;
        }
        return true;
    }

    private void sendSource(byte action, String path, String newPath, String source, long sourceRevision,
                            long programRevision) {
        if (closeSent) {
            return;
        }
        pendingSourceAction = action;
        try {
            SourceEditorRequestPayload payload = new SourceEditorRequestPayload(initial.pos(), initial.deviceId(), action,
                    path, newPath, source, sourceRevision, programRevision);
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(payload);
        } catch (RuntimeException error) {
            pendingSourceAction = -1;
            localStatus = "NETWORK_ERROR";
        }
    }

    private void renderSource(GuiGraphics graphics) {
        int top = sourceTextTop();
        int bottom = sourceTextBottom();
        graphics.fill(8, top, width - 8, bottom, 0xFF111820);
        graphics.renderOutline(8, top, width - 16, bottom - top, 0xFF35404D);
        graphics.enableScissor(10, top + 2, width - 10, bottom - 2);
        try {
            List<String> lines = sourceDocument.lines();
            int visible = visibleSourceLines();
            int start = Math.max(0, Math.min(sourceScroll, Math.max(0, lines.size() - visible)));
            int y = top + 4;
            for (int row = 0; row < visible && start + row < lines.size(); row++) {
                int lineIndex = start + row;
                String line = lines.get(lineIndex);
                graphics.drawString(font, Integer.toString(lineIndex + 1), 14, y, 0xFF607286);
                renderSourceLine(graphics, line, sourceLineStart(lines, lineIndex), y);
                y += OUTPUT_LINE_HEIGHT;
            }
            if (lines.isEmpty()) {
                graphics.drawString(font, "No source file", 42, top + 5, 0xFF80C998);
            }
        } finally {
            graphics.disableScissor();
        }
        renderSourceDiagnostics(graphics);
    }

    private void renderSourceLine(GuiGraphics graphics, String line, int lineStart, int y) {
        int lineEnd = lineStart + line.length();
        int cursor = 0;
        for (SourceHighlighter.Highlight highlight : sourceHighlights) {
            if (highlight.end() <= lineStart || highlight.start() >= lineEnd) {
                continue;
            }
            int start = Math.max(highlight.start(), lineStart) - lineStart;
            int end = Math.min(highlight.end(), lineEnd) - lineStart;
            if (start < cursor || end <= start) {
                continue;
            }
            if (start > cursor) {
                graphics.drawString(font, line.substring(cursor, start), 42 + font.width(line.substring(0, cursor)), y,
                        0xFFD5DDE8);
            }
            graphics.drawString(font, line.substring(start, end), 42 + font.width(line.substring(0, start)), y,
                    sourceColor(highlight.category()));
            cursor = end;
        }
        if (cursor < line.length()) {
            graphics.drawString(font, line.substring(cursor), 42 + font.width(line.substring(0, cursor)), y, 0xFFD5DDE8);
        }
        if (sourceDocument.line() - 1 == sourceScroll + (y - sourceTextTop() - 4) / OUTPUT_LINE_HEIGHT) {
            int lineIndex = sourceDocument.line() - 1;
            int column = sourceDocument.column() - 1;
            String current = sourceDocument.lines().get(lineIndex);
            int offset = sourceLineStart(sourceDocument.lines(), lineIndex) + current.offsetByCodePoints(0, column);
            int lineStartOffset = sourceLineStart(sourceDocument.lines(), lineIndex);
            int cursorOffset = Math.max(0, Math.min(current.length(), offset - lineStartOffset));
            graphics.drawString(font, "|", 42 + font.width(current.substring(0, cursorOffset)), y, 0xFFFFFFFF);
        }
    }

    private void renderSourceDiagnostics(GuiGraphics graphics) {
        int top = sourceDiagnosticTop();
        int bottom = sourceDiagnosticBottom();
        graphics.fill(8, top, width - 8, bottom, 0xFF171E26);
        graphics.renderOutline(8, top, width - 16, bottom - top, 0xFF35404D);
        List<String> lines = new ArrayList<>();
        for (SourceDiagnostic diagnostic : sourceDiagnostics) {
            lines.add(diagnostic.stage() + " " + diagnostic.code() + " " + diagnostic.message() + " at "
                    + diagnostic.line() + ":" + diagnostic.column());
        }
        for (String line : sourceOutput) {
            lines.add("OUTPUT " + line);
        }
        graphics.enableScissor(10, top + 2, width - 10, bottom - 2);
        try {
            if (lines.isEmpty()) {
                graphics.drawString(font, "Diagnostics and output: none", 14, top + 5, 0xFF80C998);
                return;
            }
            int visible = visibleSourceDiagnostics();
            int start = Math.max(0, Math.min(sourceDiagnosticScroll, Math.max(0, lines.size() - visible)));
            int y = top + 4;
            for (int index = start; index < lines.size() && y < bottom - 10; index++) {
                String line = lines.get(index);
                int color = line.startsWith("OUTPUT") ? 0xFF80E0B0 : 0xFFFFB0A0;
                drawFit(graphics, line, 14, y, width - 28, color);
                y += OUTPUT_LINE_HEIGHT;
            }
        } finally {
            graphics.disableScissor();
        }
    }

    private static int sourceColor(String category) {
        return switch (category) {
            case "KEYWORD" -> 0xFFC792EA;
            case "IDENTIFIER" -> 0xFF82AAFF;
            case "NUMBER" -> 0xFFF78C6C;
            case "STRING", "LITERAL" -> 0xFF80C998;
            case "COMMENT" -> 0xFF70869A;
            case "OPERATOR" -> 0xFF89DDFF;
            case "ERROR" -> 0xFFFFB0A0;
            default -> 0xFFD5DDE8;
        };
    }

    private int outputBottom() {
        return Math.max(OUTPUT_TOP + 20, height - 102);
    }

    private int visibleOutputLines() {
        return Math.max(1, (outputBottom() - OUTPUT_TOP - 8) / OUTPUT_LINE_HEIGHT);
    }

    private void renderOutput(GuiGraphics graphics, int outputBottom) {
        List<String> lines = outputLines;
        graphics.enableScissor(10, OUTPUT_TOP + 2, width - 10, outputBottom - 2);
        try {
            if (lines.isEmpty()) {
                graphics.drawString(font, "No program output", 14, OUTPUT_TOP + 7, 0xFF80C998);
                return;
            }
            int visible = visibleOutputLines();
            int start = Math.max(0, lines.size() - visible - outputScroll);
            int y = OUTPUT_TOP + 6;
            for (int index = start; index < lines.size() && y < outputBottom - 10; index++) {
                String line = lines.get(index);
                int color = line.startsWith("ERROR") ? 0xFFFFB0A0 : line.startsWith("return=") ? 0xFF80E0B0
                        : 0xFFD5DDE8;
                drawFit(graphics, line, 14, y, width - 28, color);
                y += OUTPUT_LINE_HEIGHT;
            }
        } finally {
            graphics.disableScissor();
        }
    }

    private void cycleProgram(int amount) {
        if (sync.programs().isEmpty()) {
            return;
        }
        programIndex = Math.floorMod(programIndex + amount, sync.programs().size());
        programId.setValue(sync.programs().get(programIndex));
        localStatus = "SELECTION_READY";
    }

    private void submitCommand() {
        if (commandInput == null) {
            return;
        }
        String command = commandInput.getValue();
        if (command.isBlank()) {
            return;
        }
        history.remove(command);
        history.addFirst(command);
        while (history.size() > MAX_HISTORY) {
            history.removeLast();
        }
        historyIndex = -1;
        clearOutput = command.trim().equals("clear");
        outputScroll = 0;
        rebuildOutput();
        commandInput.setValue("");
        sendShell(command);
    }

    private void refresh() {
        if (sourceMode) {
            if (sourceDocument.dirty()) {
                localStatus = "SAVE_OR_RELOAD_BEFORE_REFRESH";
                return;
            }
            sendSource(SourceEditorRequestPayload.REFRESH, selectedSourcePath(), "", "", -1, -1);
        } else {
            send(ComputerTerminalRequestPayload.REFRESH);
        }
    }

    private void send(byte action) {
        if (closeSent) {
            return;
        }
        String selected = action == ComputerTerminalRequestPayload.SELECT && programId != null
                ? programId.getValue() : "";
        ComputerTerminalRequestPayload payload = new ComputerTerminalRequestPayload(initial.pos(), initial.deviceId(),
                action, selected, sync.programRevision());
        try {
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(payload);
        } catch (RuntimeException error) {
            localStatus = "NETWORK_ERROR";
        }
    }

    private void sendShell(String command) {
        if (closeSent) {
            return;
        }
        ComputerShellRequestPayload payload = new ComputerShellRequestPayload(initial.pos(), initial.deviceId(), command);
        try {
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(payload);
        } catch (RuntimeException error) {
            localStatus = "NETWORK_ERROR";
        }
    }

    private void openBlueprint() {
        if (closeSent) {
            return;
        }
        ComputerTerminalRequestPayload payload = new ComputerTerminalRequestPayload(initial.pos(), initial.deviceId(),
                ComputerTerminalRequestPayload.BLUEPRINT, "", sync.programRevision());
        try {
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(payload);
            Minecraft.getInstance().setScreen(null);
        } catch (RuntimeException error) {
            localStatus = "NETWORK_ERROR";
        }
    }

    private void sendClose() {
        if (closeSent) {
            return;
        }
        closeSent = true;
        try {
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(
                    new ComputerTerminalRequestPayload(initial.pos(), initial.deviceId(),
                            ComputerTerminalRequestPayload.CLOSE, "", sync.programRevision()));
        } catch (RuntimeException ignored) {
        }
    }

    private void updateControls() {
        if (programId == null) {
            return;
        }
        boolean active = sync.state().equals("BOOTING") || sync.state().equals("RUNNING")
                || sync.state().equals("WAITING");
        boolean sourceActive = sourceSync != null && (sourceSync.state().equals("BOOTING")
                || sourceSync.state().equals("RUNNING") || sourceSync.state().equals("WAITING"));
        programId.setEditable(sync.writable());
        programId.setVisible(!sourceMode);
        previousProgram.visible = !sourceMode;
        nextProgram.visible = !sourceMode;
        selectProgram.visible = !sourceMode;
        run.visible = !sourceMode;
        stop.visible = !sourceMode;
        restart.visible = !sourceMode;
        blueprintButton.visible = !sourceMode;
        sourceModeButton.visible = !sourceMode;
        commandInput.setVisible(!sourceMode);
        commandInput.setEditable(sync.writable());
        previousProgram.active = sync.programs().size() > 1;
        nextProgram.active = sync.programs().size() > 1;
        selectProgram.active = sync.writable() && !sync.programs().isEmpty();
        run.active = !active;
        stop.active = active;
        restart.active = !sync.state().equals("BOOTING");

        boolean sourceVisible = sourceMode;
        sourcePathInput.setVisible(sourceVisible);
        sourcePathInput.setEditable(sourceSync != null && sourceSync.writable());
        sourcePrevious.visible = sourceVisible;
        sourceNext.visible = sourceVisible;
        sourceOpen.visible = sourceVisible;
        sourceNew.visible = sourceVisible;
        sourceSaveAs.visible = sourceVisible;
        sourceRename.visible = sourceVisible;
        sourceDelete.visible = sourceVisible;
        sourceReload.visible = sourceVisible;
        sourceSave.visible = sourceVisible;
        sourceCompile.visible = sourceVisible;
        sourceRun.visible = sourceVisible;
        sourceStop.visible = sourceVisible;
        sourceClear.visible = sourceVisible;
        sourceBack.visible = sourceVisible;
        boolean writable = sourceSync != null && sourceSync.writable();
        boolean hasSource = sourceEditable();
        sourcePrevious.active = writable && sourceSync != null && sourceSync.files().size() > 1;
        sourceNext.active = sourcePrevious.active;
        sourceOpen.active = writable;
        sourceNew.active = writable;
        sourceSaveAs.active = writable && sourceSync != null && !sourceSync.selectedPath().isEmpty();
        sourceRename.active = writable && hasSource;
        sourceDelete.active = writable && hasSource;
        sourceReload.active = writable && hasSource;
        sourceSave.active = writable && hasSource;
        sourceCompile.active = writable && hasSource && !sourceDocument.dirty() && !sourceActive;
        sourceRun.active = writable && hasSource && !sourceDocument.dirty() && !sourceActive;
        sourceStop.active = writable && sourceActive;
        sourceClear.active = sourceVisible && !sourceDiagnostics.isEmpty();
        sourceBack.active = true;
    }

    private Button addButton(int x, int y, int width, String label, Button.OnPress press) {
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
            value += "...";
        }
        graphics.drawString(font, value, x, y, color);
    }
}
