package dev.powerup.integration.neoforge.client;

import dev.powerup.integration.neoforge.ComputerShellRequestPayload;
import dev.powerup.integration.neoforge.ComputerShellSyncPayload;
import dev.powerup.integration.neoforge.ComputerTerminalRequestPayload;
import dev.powerup.integration.neoforge.ComputerTerminalSyncPayload;
import dev.powerup.runtime.computer.ComputerShell;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

public final class ComputerTerminalScreen extends Screen {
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
        int buttonWidth = Math.max(40, (width - 28) / 4);
        int y = height - 44;
        run = addButton(8, y, buttonWidth, "Run", button -> send(ComputerTerminalRequestPayload.RUN));
        stop = addButton(8 + buttonWidth + 4, y, buttonWidth, "Stop",
                button -> send(ComputerTerminalRequestPayload.STOP));
        restart = addButton(8 + (buttonWidth + 4) * 2, y, buttonWidth, "Restart",
                button -> send(ComputerTerminalRequestPayload.RESTART));
        addButton(8 + (buttonWidth + 4) * 3, y, buttonWidth, "Blueprint", button -> openBlueprint());
        addButton(width - 70, 8, 62, "Refresh", button -> send(ComputerTerminalRequestPayload.REFRESH));
        commandInput = new EditBox(font, 8, Math.max(OUTPUT_TOP + 24, height - 76), width - 16, 18,
                Component.literal("Command"));
        commandInput.setMaxLength(ComputerShell.MAX_COMMAND_CHARS);
        commandInput.setHint(Component.literal("Command (help)"));
        commandInput.setEditable(sync.writable());
        addRenderableWidget(commandInput);
        updateControls();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0xFF10151B);
        graphics.fill(0, 0, width, 54, 0xFF1B222B);
        graphics.drawString(font, "POWER UP! COMPUTER", 8, 8, 0xFFE4EBF2);
        drawFit(graphics, sync.deviceId(), 8, 23, width - 82, 0xFF9AAABD);
        drawFit(graphics, "STATE " + sync.state() + "  |  " + sync.diagnostic(), 8, 37, width - 82,
                sync.state().equals("ERROR") ? 0xFFFFB0A0 : 0xFFD5DDE8);
        drawFit(graphics, "Energy " + sync.energy() + "/" + sync.energyCapacity() + " FE  |  CPU "
                + sync.cpuInstructionBudget() + "  |  RAM " + sync.ramCapacityBytes(), 8, 51, width - 16, 0xFF9AAABD);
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
            send(ComputerTerminalRequestPayload.REFRESH);
        }
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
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
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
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
        programId.setEditable(sync.writable());
        if (commandInput != null) {
            commandInput.setEditable(sync.writable());
        }
        previousProgram.active = sync.programs().size() > 1;
        nextProgram.active = sync.programs().size() > 1;
        selectProgram.active = sync.writable() && !sync.programs().isEmpty();
        run.active = !active;
        stop.active = active;
        restart.active = !sync.state().equals("BOOTING");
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
