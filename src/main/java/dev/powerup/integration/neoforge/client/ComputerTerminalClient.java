package dev.powerup.integration.neoforge.client;

import dev.powerup.PowerUpMod;
import dev.powerup.integration.neoforge.ComputerShellSyncPayload;
import dev.powerup.integration.neoforge.ComputerTerminalSyncPayload;
import dev.powerup.integration.neoforge.SourceEditorSyncPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID, value = Dist.CLIENT)
public final class ComputerTerminalClient {
    private ComputerTerminalClient() {
    }

    @SubscribeEvent
    public static void registerClientPayloads(RegisterClientPayloadHandlersEvent event) {
        event.register(ComputerTerminalSyncPayload.TYPE, ComputerTerminalClient::handleSync);
        event.register(ComputerShellSyncPayload.TYPE, ComputerTerminalClient::handleShellSync);
        event.register(SourceEditorSyncPayload.TYPE, ComputerTerminalClient::handleSourceSync);
    }

    private static void handleSourceSync(SourceEditorSyncPayload payload, IPayloadContext context) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> {
            if (minecraft.screen instanceof ComputerTerminalScreen screen && screen.matches(payload)) {
                screen.applySourceSync(payload);
            } else if (minecraft.player != null && !payload.success()) {
                minecraft.player.displayClientMessage(Component.literal("Power Up! Source: " + payload.code()), false);
            }
        });
    }

    private static void handleShellSync(ComputerShellSyncPayload payload, IPayloadContext context) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> {
            if (minecraft.screen instanceof ComputerTerminalScreen screen && screen.matches(payload)) {
                screen.applyShellSync(payload);
            } else if (minecraft.player != null && !payload.success()) {
                minecraft.player.displayClientMessage(Component.literal("Power Up! Shell: " + payload.code()), false);
            }
        });
    }

    private static void handleSync(ComputerTerminalSyncPayload payload, IPayloadContext context) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> handleSyncOnClient(minecraft, payload));
    }

    private static void handleSyncOnClient(Minecraft minecraft, ComputerTerminalSyncPayload payload) {
        if (minecraft.screen instanceof ComputerTerminalScreen screen && screen.matches(payload)) {
            screen.applySync(payload);
            return;
        }
        if (minecraft.screen == null) {
            minecraft.setScreen(new ComputerTerminalScreen(payload));
            return;
        }
        if (minecraft.player != null) {
            String detail = payload.diagnostic().isBlank() ? payload.code() : payload.diagnostic();
            minecraft.player.displayClientMessage(Component.literal("Power Up! Computer: " + detail), false);
        }
    }
}
