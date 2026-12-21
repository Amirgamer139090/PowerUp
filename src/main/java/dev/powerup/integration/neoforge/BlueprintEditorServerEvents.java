package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class BlueprintEditorServerEvents {
    private BlueprintEditorServerEvents() {
    }

    @SubscribeEvent
    public static void playerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            BlueprintEditorSessions.close(player);
        }
    }

    @SubscribeEvent
    public static void serverStopping(ServerStoppingEvent event) {
        BlueprintEditorSessions.shutdown(event.getServer());
    }
}
