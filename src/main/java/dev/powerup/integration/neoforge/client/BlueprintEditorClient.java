package dev.powerup.integration.neoforge.client;

import dev.powerup.PowerUpMod;
import dev.powerup.blueprint.BlueprintNodeRegistry;
import dev.powerup.blueprint.editor.BlueprintEditor;
import dev.powerup.blueprint.editor.BlueprintGraphCodec;
import dev.powerup.integration.neoforge.BlueprintEditorSyncPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID, value = Dist.CLIENT)
public final class BlueprintEditorClient {
    private BlueprintEditorClient() {
    }

    @SubscribeEvent
    public static void registerClientPayloads(RegisterClientPayloadHandlersEvent event) {
        event.register(BlueprintEditorSyncPayload.TYPE, BlueprintEditorClient::handleSync);
    }

    private static void handleSync(BlueprintEditorSyncPayload payload, IPayloadContext context) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> handleSyncOnClient(minecraft, payload));
    }

    private static void handleSyncOnClient(Minecraft minecraft, BlueprintEditorSyncPayload payload) {
        if (minecraft.screen instanceof BlueprintEditorScreen screen && screen.matches(payload)) {
            screen.applySync(payload);
            return;
        }
        if (minecraft.screen != null || !payload.success() || payload.graphBytes().length == 0) {
            showMessage(minecraft, payload);
            return;
        }
        try {
            BlueprintNodeRegistry registry = BlueprintNodeRegistry.withBuiltins();
            var graph = BlueprintGraphCodec.decodeForEditing(payload.graphBytes(), registry);
            BlueprintEditor editor = new BlueprintEditor(graph, registry);
            minecraft.setScreen(new BlueprintEditorScreen(payload, editor));
        } catch (RuntimeException error) {
            showMessage(minecraft, payload);
        }
    }

    private static void showMessage(Minecraft minecraft, BlueprintEditorSyncPayload payload) {
        if (minecraft.player == null) {
            return;
        }
        String detail = payload.diagnostics().isEmpty() ? payload.code()
                : payload.diagnostics().getFirst().code() + ": " + payload.diagnostics().getFirst().message();
        minecraft.player.displayClientMessage(Component.literal("Power Up! Blueprint: " + detail), false);
    }
}
