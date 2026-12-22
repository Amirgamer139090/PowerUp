package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class ComputerServerRuntime {
    private static final int MAX_CYCLES_PER_SERVER_TICK = 4;
    private static final Map<MinecraftServer, ServerComputers> SERVERS = new HashMap<>();

    private ComputerServerRuntime() {
    }

    @SubscribeEvent
    public static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.Energy.BLOCK, ComputerBlocks.computerBlockEntityType(),
                (computer, context) -> computer.energyCapability());
    }

    @SubscribeEvent
    public static void serverTick(ServerTickEvent.Post event) {
        tick(event.getServer());
    }

    @SubscribeEvent
    public static void serverStopping(ServerStoppingEvent event) {
        shutdown(event.getServer());
    }

    @SubscribeEvent
    public static void serverStopped(ServerStoppedEvent event) {
        shutdown(event.getServer());
    }

    public static boolean register(ComputerBlockEntity computer) {
        MinecraftServer server = computer.getLevel().getServer();
        if (server == null) {
            return false;
        }
        ServerComputers computers = SERVERS.computeIfAbsent(server, ignored -> new ServerComputers());
        for (ComputerBlockEntity existing : computers.computers) {
            if (existing == computer) {
                return true;
            }
            if (existing.deviceId().equals(computer.deviceId())) {
                return false;
            }
        }
        computers.computers.add(computer);
        computers.computers.sort(Comparator.comparing(entity -> entity.deviceId().value()));
        return true;
    }

    public static void unregister(ComputerBlockEntity computer) {
        if (computer.getLevel() == null) {
            return;
        }
        BlueprintEditorSessions.removeComputer(computer.getLevel().getServer(), computer.deviceId().value());
        ComputerTerminalNetwork.removeComputer(computer.deviceId().value());
        SourceEditorNetwork.removeComputer(computer.deviceId().value());
        ServerComputers computers = SERVERS.get(computer.getLevel().getServer());
        if (computers != null) {
            computers.computers.removeIf(existing -> existing == computer);
            if (computers.computers.isEmpty()) {
                computers.schedule.reset();
            }
        }
    }

    private static void tick(MinecraftServer server) {
        ServerComputers computers = SERVERS.get(server);
        if (computers == null || computers.computers.isEmpty()) {
            return;
        }
        List<ComputerBlockEntity> snapshot = new ArrayList<>(computers.computers);
        snapshot.sort(Comparator.comparing(entity -> entity.deviceId().value()));
        List<Integer> selected = computers.schedule.select(snapshot.size(), MAX_CYCLES_PER_SERVER_TICK);
        for (int index : selected) {
            ComputerBlockEntity computer = snapshot.get(index);
            if (!computers.computers.contains(computer)) {
                continue;
            }
            try {
                computer.serverTick();
            } catch (RuntimeException error) {
                computer.serverFailure();
            }
        }
        if (!selected.isEmpty()) {
            computers.schedule.advance(snapshot.size(), selected.size());
        }
    }

    private static void shutdown(MinecraftServer server) {
        BlueprintEditorSessions.shutdown(server);
        ServerComputers computers = SERVERS.remove(server);
        if (computers == null) {
            return;
        }
        for (ComputerBlockEntity computer : computers.computers) {
            computer.serverShutdown();
        }
        computers.computers.clear();
        computers.schedule.reset();
    }

    private static final class ServerComputers {
        private final List<ComputerBlockEntity> computers = new ArrayList<>();
        private final ComputerTickSchedule schedule = new ComputerTickSchedule();
    }
}
