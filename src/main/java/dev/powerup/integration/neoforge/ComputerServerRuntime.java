package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.runtime.computer.ComputerNetworkService;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.network.NetworkPos;
import dev.powerup.runtime.network.NetworkScope;
import dev.powerup.runtime.network.WiredNetworkManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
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
                return registerNetwork(computers, computer);
            }
            if (existing.deviceId().equals(computer.deviceId())) {
                return false;
            }
        }
        computers.computers.add(computer);
        computers.computers.sort(Comparator.comparing(entity -> entity.deviceId().value()));
        if (!registerNetwork(computers, computer)) {
            computers.computers.remove(computer);
            return false;
        }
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
            computers.networks.removeNode(scope(computer.getLevel()), computer.deviceId());
            WirelessServerRuntime.removeEndpoint(computer.getLevel(), computer.deviceId());
            computers.computers.removeIf(existing -> existing == computer);
            if (computers.computers.isEmpty()) {
                computers.schedule.reset();
            }
        }
    }

    public static ComputerNetworkService networkService(ComputerBlockEntity computer) {
        if (computer == null || computer.getLevel() == null || computer.getLevel().getServer() == null
                || !computer.hardware().supportedCapabilities().contains(Capability.NETWORK)) {
            return null;
        }
        ServerComputers computers = SERVERS.get(computer.getLevel().getServer());
        if (computers == null) {
            return null;
        }
        return new ComputerNetworkService(computers.networks, scope(computer.getLevel()), computer.deviceId());
    }

    private static boolean registerNetwork(ServerComputers computers, ComputerBlockEntity computer) {
        if (!computer.hardware().supportedCapabilities().contains(Capability.NETWORK)) {
            return true;
        }
        NetworkScope scope = null;
        try {
            scope = scope(computer.getLevel());
            computers.networks.registerNode(scope, computer.deviceId(), position(computer.getBlockPos()),
                    computer.hardware().toDeviceResourceProfile(), true);
            computers.networks.setNodeAvailable(scope, computer.deviceId(), computer.networkAvailable());
            WirelessServerRuntime.registerEndpoint(computer.getLevel(), computer.deviceId(), 1,
                    computer.wirelessChannel(), computer.getBlockPos());
            return true;
        } catch (RuntimeException error) {
            if (scope != null) {
                computers.networks.removeNode(scope, computer.deviceId());
            }
            WirelessServerRuntime.removeEndpoint(computer.getLevel(), computer.deviceId());
            return false;
        }
    }

    private static void tick(MinecraftServer server) {
        ServerComputers computers = SERVERS.get(server);
        if (computers == null) {
            return;
        }
        for (ComputerBlockEntity computer : new ArrayList<>(computers.computers)) {
            computer.refreshMachineAttachments();
            if (computer.getLevel() != null) {
                computers.networks.setNodeAvailable(scope(computer.getLevel()), computer.deviceId(),
                        computer.networkAvailable());
                WirelessServerRuntime.setEndpointAvailable(computer.getLevel(), computer.deviceId(),
                        computer.networkAvailable());
            }
        }
        computers.networks.tick(server.getTickCount());
        if (computers.computers.isEmpty()) {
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
        computers.networks.clear();
        computers.computers.clear();
        computers.schedule.reset();
    }

    public static void registerCable(Level level, BlockPos pos) {
        if (level == null || level.isClientSide() || pos == null) {
            return;
        }
        MinecraftServer server = level.getServer();
        if (server == null) {
            return;
        }
        ServerComputers computers = SERVERS.computeIfAbsent(server, ignored -> new ServerComputers());
        computers.networks.registerCable(scope(level), position(pos));
    }

    public static void unregisterCable(Level level, BlockPos pos) {
        if (level == null || level.isClientSide() || pos == null) {
            return;
        }
        ServerComputers computers = SERVERS.get(level.getServer());
        if (computers != null) {
            computers.networks.removeCable(scope(level), position(pos));
        }
    }

    private static NetworkScope scope(Level level) {
        MinecraftServer server = level.getServer();
        String world = server == null ? "world" : server.getWorldData().getLevelName();
        if (world == null || world.isBlank()) {
            world = "world";
        }
        return NetworkScope.of(world, level.dimension().identifier().toString());
    }

    private static NetworkPos position(BlockPos pos) {
        return NetworkPos.of(pos.getX(), pos.getY(), pos.getZ());
    }

    private static final class ServerComputers {
        private final List<ComputerBlockEntity> computers = new ArrayList<>();
        private final ComputerTickSchedule schedule = new ComputerTickSchedule();
        private final WiredNetworkManager networks = new WiredNetworkManager();
    }
}
