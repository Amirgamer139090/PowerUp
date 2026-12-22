package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.runtime.robot.RobotDeploymentRegistry;
import dev.powerup.runtime.robot.RobotHardwareSnapshot;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class RobotServerRuntime {
    private static final Map<MinecraftServer, RobotDeploymentRegistry> REGISTRIES = new WeakHashMap<>();

    private RobotServerRuntime() {
    }

    @SubscribeEvent
    public static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.Energy.BLOCK, RobotBlocks.assemblyStationBlockEntityType(),
                (station, context) -> station.energyCapability());
        event.registerBlockEntity(Capabilities.Energy.BLOCK, RobotBlocks.robotBlockEntityType(),
                (robot, context) -> robot.energyCapability());
    }

    public static RobotDeploymentRegistry.Reservation reserve(MinecraftServer server,
                                                               RobotHardwareSnapshot snapshot) {
        RobotDeploymentRegistry.Reservation result = registry(server).reserve(snapshot);
        changed(server);
        return result;
    }

    public static boolean loaded(MinecraftServer server, String robotId) {
        boolean result = registry(server).loaded(robotId);
        changed(server);
        return result;
    }

    public static boolean register(MinecraftServer server, RobotHardwareSnapshot snapshot) {
        boolean result = registry(server).registerExisting(snapshot);
        changed(server);
        return result;
    }

    public static void unloaded(MinecraftServer server, String robotId) {
        registry(server).unloaded(robotId);
        changed(server);
    }

    public static Optional<RobotHardwareSnapshot> pickup(MinecraftServer server, String robotId) {
        Optional<RobotHardwareSnapshot> result = registry(server).pickup(robotId);
        changed(server);
        return result;
    }

    public static Optional<RobotHardwareSnapshot> remove(MinecraftServer server, String robotId) {
        Optional<RobotHardwareSnapshot> result = registry(server).remove(robotId);
        changed(server);
        return result;
    }

    public static void rollback(MinecraftServer server, String robotId) {
        registry(server).rollbackReservation(robotId);
        changed(server);
    }

    @SubscribeEvent
    public static void serverStopping(ServerStoppingEvent event) {
        changed(event.getServer());
        synchronized (REGISTRIES) {
            REGISTRIES.remove(event.getServer());
        }
    }

    private static RobotDeploymentRegistry registry(MinecraftServer server) {
        synchronized (REGISTRIES) {
            return REGISTRIES.computeIfAbsent(server, ignored -> {
                RobotDeploymentRegistry registry = new RobotDeploymentRegistry();
                savedData(server).applyTo(registry);
                return registry;
            });
        }
    }

    private static RobotDeploymentSavedData savedData(MinecraftServer server) {
        RobotDeploymentSavedData data = server.overworld().getDataStorage()
                .computeIfAbsent(RobotDeploymentSavedData.type());
        return data == null ? RobotDeploymentSavedData.invalid() : data;
    }

    private static void changed(MinecraftServer server) {
        synchronized (REGISTRIES) {
            RobotDeploymentRegistry registry = REGISTRIES.get(server);
            if (registry != null) {
                savedData(server).updateFrom(registry);
            }
        }
    }
}
