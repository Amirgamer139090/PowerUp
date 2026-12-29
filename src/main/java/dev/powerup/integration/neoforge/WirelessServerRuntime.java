package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.network.WirelessEndpoint;
import dev.powerup.runtime.network.WirelessNetworkManager;
import dev.powerup.runtime.network.WirelessNetworkService;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Per-server wireless transport registry. Device block entities register
 * bounded endpoints when they load and unregister on unload, removal, or
 * pickup, so stale wireless connections cannot outlive the device. The
 * manager ticks with the server for message TTL expiry and is dropped on
 * shutdown.
 */
@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class WirelessServerRuntime {
    private static final Map<MinecraftServer, WirelessNetworkManager> MANAGERS = new HashMap<>();

    private WirelessServerRuntime() {
    }

    @SubscribeEvent
    public static void serverTick(ServerTickEvent.Post event) {
        WirelessNetworkManager manager = MANAGERS.get(event.getServer());
        if (manager != null) {
            manager.tick(event.getServer().getTickCount());
        }
    }

    @SubscribeEvent
    public static void serverStopping(ServerStoppingEvent event) {
        shutdown(event.getServer());
    }

    @SubscribeEvent
    public static void serverStopped(ServerStoppedEvent event) {
        shutdown(event.getServer());
    }

    public static WirelessNetworkManager manager(MinecraftServer server) {
        return MANAGERS.computeIfAbsent(server, ignored -> new WirelessNetworkManager());
    }

    public static WirelessNetworkService service(Level level, DeviceId id, LongPredicate energyCharge) {
        if (level == null || level.isClientSide() || level.getServer() == null) {
            return null;
        }
        return new WirelessNetworkService(manager(level.getServer()), id, energyCharge);
    }

    public static boolean registerEndpoint(Level level, DeviceId id, int tier, String channel, BlockPos pos) {
        if (level == null || level.isClientSide() || level.getServer() == null || pos == null) {
            return false;
        }
        try {
            manager(level.getServer()).registerEndpoint(new WirelessEndpoint(id,
                    RobotBlockEntity.dimensionId(level), pos.getX(), pos.getY(), pos.getZ(), tier, channel, true));
            return true;
        } catch (RuntimeException error) {
            return false;
        }
    }

    public static void removeEndpoint(Level level, DeviceId id) {
        if (level == null || level.isClientSide() || level.getServer() == null || id == null) {
            return;
        }
        manager(level.getServer()).removeEndpoint(id);
    }

    public static void setEndpointAvailable(Level level, DeviceId id, boolean available) {
        if (level == null || level.isClientSide() || level.getServer() == null || id == null) {
            return;
        }
        manager(level.getServer()).setEndpointAvailable(id, available);
    }

    private static void shutdown(MinecraftServer server) {
        MANAGERS.remove(server);
    }
}
