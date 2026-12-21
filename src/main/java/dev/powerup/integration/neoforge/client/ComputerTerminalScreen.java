package dev.powerup.integration.neoforge.client;

import dev.powerup.integration.neoforge.ComputerTerminalRequestPayload;
import dev.powerup.integration.neoforge.ComputerTerminalSyncPayload;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class ComputerTerminalScreen extends Screen {
    private static final int OUTPUT_TOP = 104;
    private static final int OUTPUT_LINE_HEIGHT = 12;

    private final ComputerTerminalSyncPayload initial;
    private ComputerTerminalSyncPayload sync;
    private EditBox programId;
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

    public ComputerTerminalScreen(ComputerTerminalSyncPayload initial) {
        super(Component.literal("Power Up! Computer Terminal"));
        this.initial = initial;
        this.sync = initial;
    }

    public boolean matches(ComputerTerminalSyncPayload payload) {
        return initial.pos() == payload.pos() && initial.deviceId().equals(payload.deviceId());
    }

    public void applySync(ComputerTerminalSyncPayload payload) {
        if (!matches(payload)) {
            return;
        }
        sync = payload;
        localStatus = payload.success() ? "" : payload.code();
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
                + sync.cpuInstructionBudget() + "  |  RAM " + sync.ramCapacityBytes() + "  |  Storage "
                + sync.storageCapacityBytes(), 8, 51, width - 16, 0xFF9AAABD);
        drawFit(graphics, "Program " + (sync.selectedProgram().isEmpty() ? "none" : sync.selectedProgram())
                + "  |  revision " + sync.programRevision() + "  |  saved " + sync.programs().size(), 8, 88,
                width - 16, 0xFFB7C5D4);
        int outputBottom = Math.max(OUTPUT_TOP + 20, height - 54);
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

    private void renderOutput(GuiGraphics graphics, int outputBottom) {
        List<String> lines = sync.output();
        graphics.enableScissor(10, OUTPUT_TOP + 2, width - 10, outputBottom - 2);
        try {
            if (lines.isEmpty()) {
                graphics.drawString(font, "No program output", 14, OUTPUT_TOP + 7, 0xFF80C998);
                return;
            }
            int visible = Math.max(1, (outputBottom - OUTPUT_TOP - 8) / OUTPUT_LINE_HEIGHT);
            int start = Math.max(0, lines.size() - visible);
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
