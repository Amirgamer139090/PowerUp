package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopPlatformCatalog;
import dev.powerup.hardware.platform.DevicePinKey;
import dev.powerup.hardware.platform.DevicePlatformConnectionService;
import dev.powerup.hardware.platform.DevicePlatformFixtureModels;
import dev.powerup.hardware.platform.DevicePlatformService;
import dev.powerup.hardware.platform.DevicePlatforms;
import dev.powerup.hardware.peripheral.HostEndpoint;
import dev.powerup.hardware.peripheral.HostPort;
import dev.powerup.hardware.peripheral.PeripheralConnectionKind;
import dev.powerup.hardware.peripheral.PeripheralConnectionService;
import dev.powerup.hardware.peripheral.PeripheralConnectionState;
import dev.powerup.hardware.peripheral.PeripheralConnectionStatus;
import dev.powerup.hardware.peripheral.PeripheralConnectionStore;
import dev.powerup.hardware.peripheral.PeripheralEndpoint;
import dev.powerup.hardware.peripheral.PeripheralException;
import dev.powerup.hardware.peripheral.PeripheralFixtureModels;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class PeripheralServerRuntime {
    private static final Map<MinecraftServer, ServerPeripherals> SERVERS = new WeakHashMap<>();

    private PeripheralServerRuntime() {
    }

    @SubscribeEvent
    public static void serverStopping(ServerStoppingEvent event) {
        shutdown(event.getServer());
    }

    @SubscribeEvent
    public static void serverStopped(ServerStoppedEvent event) {
        shutdown(event.getServer());
    }

    public static PeripheralConnectionState register(MinecraftServer server, HardwareComponentInstance instance,
                                                      UUID requesterId) {
        Objects.requireNonNull(instance, "instance");
        Objects.requireNonNull(requesterId, "requesterId");
        if (instance.owner().isPresent() && !instance.owner().orElseThrow().equals(requesterId)) {
            throw new PeripheralException("PERIPHERAL_OWNERSHIP_MISMATCH", "The peripheral belongs to a different player");
        }
        if (instance.owner().isEmpty()) {
            instance = instance.withOwner(requesterId);
        }
        ServerPeripherals runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            PeripheralConnectionState updated = runtime.service.register(runtime.store.state(), instance);
            runtime.store.save(updated);
            changed(runtime);
            return updated;
        }
    }

    public static PeripheralConnectionState register(ServerPlayer player, ItemStack stack) {
        ItemStack held = player.getMainHandItem();
        if (stack != held) {
            throw new PeripheralException("INVALID_HARDWARE_ITEM", "The validated stack must be the player's main-hand stack");
        }
        MinecraftServer server = player.level().getServer();
        HardwareComponentInstance instance = HardwareItems.readInstance(held, ManufacturingServerRuntime.modelRegistry(server))
                .orElseThrow(() -> new PeripheralException("INVALID_HARDWARE_ITEM",
                        "The held item is not a valid hardware component"));
        return register(server, instance, player.getUUID());
    }

    public static PeripheralConnectionState connect(MinecraftServer server, UUID computerId, String connectionId,
                                                     UUID peripheralInstanceId, HostEndpoint host,
                                                     PeripheralConnectionKind kind, UUID requesterId) {
        ServerPeripherals runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer desktop = desktop(server, computerId, requesterId);
            requirePeripheralOwner(runtime.store.state(), peripheralInstanceId, requesterId);
            PeripheralConnectionState updated = runtime.service.connect(runtime.store.state(), desktop, connectionId,
                    peripheralInstanceId, host, kind);
            runtime.store.save(updated);
            changed(runtime);
            return updated;
        }
    }

    public static PeripheralConnectionState connect(MinecraftServer server, UUID computerId, String connectionId,
                                                     PeripheralEndpoint peripheral, HostEndpoint host,
                                                     PeripheralConnectionKind kind, UUID requesterId) {
        ServerPeripherals runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer desktop = desktop(server, computerId, requesterId);
            requirePeripheralOwner(runtime.store.state(), peripheral.peripheralInstanceId(), requesterId);
            PeripheralConnectionState updated = runtime.service.connect(runtime.store.state(), desktop, connectionId,
                    peripheral, host, kind);
            runtime.store.save(updated);
            changed(runtime);
            return updated;
        }
    }

    public static PeripheralConnectionState replace(MinecraftServer server, UUID computerId, String connectionId,
                                                     PeripheralEndpoint peripheral, HostEndpoint host,
                                                     PeripheralConnectionKind kind, UUID requesterId) {
        ServerPeripherals runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer desktop = desktop(server, computerId, requesterId);
            requirePeripheralOwner(runtime.store.state(), peripheral.peripheralInstanceId(), requesterId);
            PeripheralConnectionState updated = runtime.service.replace(runtime.store.state(), desktop, connectionId,
                    peripheral, host, kind);
            runtime.store.save(updated);
            changed(runtime);
            return updated;
        }
    }

    public static PeripheralConnectionState connectPin(MinecraftServer server, UUID computerId, String connectionId,
                                                        DevicePinKey pin, HardwareComponentInstance device, String devicePortId,
                                                        UUID requesterId) {
        ServerPeripherals runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer desktop = desktop(server, computerId, requesterId);
            HardwareComponentInstance owned = requireDeviceOwner(device, requesterId);
            PeripheralConnectionState updated = runtime.deviceConnections.connectPin(runtime.store.state(), desktop, connectionId,
                    pin, owned, devicePortId);
            runtime.store.save(updated);
            changed(runtime);
            return updated;
        }
    }

    public static PeripheralConnectionState replacePin(MinecraftServer server, UUID computerId, String connectionId,
                                                        DevicePinKey pin, HardwareComponentInstance device, String devicePortId,
                                                        UUID requesterId) {
        ServerPeripherals runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer desktop = desktop(server, computerId, requesterId);
            HardwareComponentInstance owned = requireDeviceOwner(device, requesterId);
            PeripheralConnectionState updated = runtime.deviceConnections.replacePin(runtime.store.state(), desktop, connectionId,
                    pin, owned, devicePortId);
            runtime.store.save(updated);
            changed(runtime);
            return updated;
        }
    }

    public static PeripheralConnectionState disconnect(MinecraftServer server, UUID computerId, String connectionId,
                                                        UUID requesterId) {
        ServerPeripherals runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer desktop = desktop(server, computerId, requesterId);
            runtime.service.requireOwner(runtime.store.state(), desktop, requesterId);
            PeripheralConnectionState updated = runtime.service.disconnect(runtime.store.state(), connectionId);
            runtime.store.save(updated);
            changed(runtime);
            return updated;
        }
    }

    public static PeripheralConnectionStatus status(MinecraftServer server, UUID computerId, UUID peripheralInstanceId,
                                                     UUID requesterId) {
        ServerPeripherals runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer desktop = desktop(server, computerId, requesterId);
            return runtime.service.status(runtime.store.state(), desktop, peripheralInstanceId);
        }
    }

    public static List<HostPort> hostPorts(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerPeripherals runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            return runtime.service.hostPorts(desktop(server, computerId, requesterId));
        }
    }

    public static PeripheralConnectionState state(MinecraftServer server) {
        ServerPeripherals runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            return runtime.store.state();
        }
    }

    public static boolean isPersistenceValid(MinecraftServer server) {
        ServerPeripherals runtime = runtime(server);
        synchronized (runtime) {
            return runtime.valid;
        }
    }

    private static DesktopComputer desktop(MinecraftServer server, UUID computerId, UUID requesterId) {
        return DesktopServerRuntime.computer(server, computerId, requesterId)
                .orElseThrow(() -> new PeripheralException("COMPUTER_NOT_FOUND", "The desktop computer does not exist"));
    }

    private static HardwareComponentInstance requireDeviceOwner(HardwareComponentInstance device, UUID requesterId) {
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(requesterId, "requesterId");
        if (device.owner().isPresent() && !device.owner().orElseThrow().equals(requesterId)) {
            throw new PeripheralException("PERIPHERAL_OWNERSHIP_MISMATCH", "The peripheral belongs to a different player");
        }
        return device.owner().isEmpty() ? device.withOwner(requesterId) : device;
    }

    private static void requirePeripheralOwner(PeripheralConnectionState state, UUID peripheralId, UUID requesterId) {
        HardwareComponentInstance instance = state.peripheral(peripheralId)
                .orElseThrow(() -> new PeripheralException("PERIPHERAL_NOT_REGISTERED", "The peripheral is not registered"));
        if (instance.owner().isPresent() && !instance.owner().orElseThrow().equals(requesterId)) {
            throw new PeripheralException("PERIPHERAL_OWNERSHIP_MISMATCH", "The peripheral belongs to a different player");
        }
    }

    private static ServerPeripherals runtime(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        synchronized (SERVERS) {
            return SERVERS.computeIfAbsent(server, PeripheralServerRuntime::create);
        }
    }

    private static ServerPeripherals create(MinecraftServer server) {
        HardwareModelRegistry models = ManufacturingServerRuntime.modelRegistry(server);
        PeripheralFixtureModels.registerBuiltins(models);
        DevicePlatformFixtureModels.registerBuiltins(models);
        PeripheralConnectionService service = new PeripheralConnectionService(models);
        DesktopPlatformCatalog platforms = DesktopPlatformCatalog.withBuiltins();
        platforms.registerBuiltIn(PeripheralFixtureModels.platform());
        DevicePlatforms.registerBuiltins(platforms);
        DevicePlatformConnectionService deviceConnections = new DevicePlatformConnectionService(
                new DevicePlatformService(models, platforms), service);
        PeripheralConnectionStore store = new PeripheralConnectionStore();
        PeripheralSavedData savedData = server.overworld().getDataStorage().computeIfAbsent(PeripheralSavedData.type());
        if (savedData == null) {
            savedData = PeripheralSavedData.invalid();
        }
        ServerPeripherals runtime = new ServerPeripherals(service, deviceConnections, store, savedData);
        runtime.valid = savedData.applyTo(store, models);
        if (runtime.valid) {
            changed(runtime);
        }
        return runtime;
    }

    private static void requireValid(ServerPeripherals runtime) {
        if (!runtime.valid || !runtime.savedData.isValid()) {
            throw new PeripheralException("PERSISTENCE_INVALID", "Peripheral persistence is invalid; refusing data loss");
        }
    }

    private static void changed(ServerPeripherals runtime) {
        if (!runtime.valid) {
            return;
        }
        runtime.savedData.updateFrom(runtime.store);
        runtime.valid = runtime.savedData.isValid();
    }

    private static void shutdown(MinecraftServer server) {
        ServerPeripherals runtime;
        synchronized (SERVERS) {
            runtime = SERVERS.remove(server);
        }
        if (runtime != null) {
            synchronized (runtime) {
                changed(runtime);
            }
        }
    }

    private static final class ServerPeripherals {
        private final PeripheralConnectionService service;
        private final DevicePlatformConnectionService deviceConnections;
        private final PeripheralConnectionStore store;
        private final PeripheralSavedData savedData;
        private boolean valid = true;

        private ServerPeripherals(PeripheralConnectionService service, DevicePlatformConnectionService deviceConnections,
                                  PeripheralConnectionStore store, PeripheralSavedData savedData) {
            this.service = service;
            this.deviceConnections = deviceConnections;
            this.store = store;
            this.savedData = savedData;
        }
    }
}
