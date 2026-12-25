package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentPortRef;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.desktop.DesktopComponentAssignment;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopComputerStore;
import dev.powerup.hardware.desktop.DesktopException;
import dev.powerup.hardware.desktop.DesktopInstalledComponent;
import dev.powerup.hardware.desktop.DesktopPlatformCatalog;
import dev.powerup.hardware.desktop.DesktopPlatformKey;
import dev.powerup.hardware.desktop.DesktopFixtureModels;
import dev.powerup.hardware.desktop.DesktopPostResult;
import dev.powerup.hardware.desktop.DesktopSlotDefinition;
import dev.powerup.hardware.desktop.DesktopSlotKey;
import dev.powerup.hardware.desktop.DesktopValidationResult;
import dev.powerup.hardware.peripheral.PeripheralFixtureModels;
import dev.powerup.hardware.platform.DevicePlatformFixtureModels;
import dev.powerup.hardware.platform.DevicePlatformService;
import dev.powerup.hardware.platform.DevicePlatforms;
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
public final class DesktopServerRuntime {
    private static final Map<MinecraftServer, ServerDesktop> SERVERS = new WeakHashMap<>();

    private DesktopServerRuntime() {
    }

    @SubscribeEvent
    public static void serverStopping(ServerStoppingEvent event) {
        shutdown(event.getServer());
    }

    @SubscribeEvent
    public static void serverStopped(ServerStoppedEvent event) {
        shutdown(event.getServer());
    }

    public static DesktopComputer createComputer(MinecraftServer server, DesktopPlatformKey platformKey, UUID requesterId) {
        ServerDesktop runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = runtime.service.create(platformKey, Optional.of(requesterId));
            runtime.store.save(computer);
            changed(runtime);
            return computer;
        }
    }

    public static DesktopComputer createComputer(ServerPlayer player, DesktopPlatformKey platformKey) {
        return createComputer(player.level().getServer(), platformKey, player.getUUID());
    }

    public static DesktopComputer install(MinecraftServer server, UUID computerId, DesktopSlotKey slot, int position,
                                          HardwareComponentInstance instance, UUID requesterId) {
        ServerDesktop runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = runtime.store.require(computerId);
            runtime.service.requireOwner(computer, requesterId);
            requireComponentOwner(instance, requesterId);
            DesktopComputer updated = runtime.service.install(computer, slot, position, instance);
            runtime.store.save(updated);
            changed(runtime);
            return updated;
        }
    }

    public static DesktopComputer install(ServerPlayer player, UUID computerId, DesktopSlotKey slot, int position,
                                          ItemStack stack) {
        MinecraftServer server = player.level().getServer();
        ItemStack held = player.getMainHandItem();
        if (stack != held) {
            throw new DesktopException("INVALID_HARDWARE_ITEM", "The validated stack must be the player's main-hand stack");
        }
        HardwareComponentInstance instance = HardwareItems.readInstance(held, ManufacturingServerRuntime.modelRegistry(server))
                .orElseThrow(() -> new DesktopException("INVALID_HARDWARE_ITEM", "The held item is not a valid hardware component"));
        DesktopComputer updated = install(server, computerId, slot, position, instance, player.getUUID());
        held.shrink(1);
        player.getInventory().setChanged();
        return updated;
    }

    public static DesktopComputer remove(MinecraftServer server, UUID computerId, UUID componentId, UUID requesterId) {
        ServerDesktop runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = runtime.store.require(computerId);
            runtime.service.requireOwner(computer, requesterId);
            DesktopComputer updated = runtime.service.remove(computer, componentId);
            runtime.store.save(updated);
            changed(runtime);
            return updated;
        }
    }

    public static DesktopComputer removeForMaintenance(MinecraftServer server, UUID computerId, UUID componentId,
                                                       UUID requesterId) {
        ServerDesktop runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = runtime.store.require(computerId);
            runtime.service.requireOwner(computer, requesterId);
            DesktopComputer updated = runtime.service.removeForMaintenance(computer, componentId);
            runtime.store.save(updated);
            changed(runtime);
            return updated;
        }
    }

    public static DesktopComputer replace(MinecraftServer server, UUID computerId, UUID componentId,
                                          DesktopSlotKey slot, int position, HardwareComponentInstance instance,
                                          UUID requesterId) {
        return replace(server, computerId, componentId, slot, position, instance, requesterId, false);
    }

    public static DesktopComputer replaceForMaintenance(MinecraftServer server, UUID computerId, UUID componentId,
                                                        DesktopSlotKey slot, int position, HardwareComponentInstance instance,
                                                        UUID requesterId) {
        return replace(server, computerId, componentId, slot, position, instance, requesterId, true);
    }

    private static DesktopComputer replace(MinecraftServer server, UUID computerId, UUID componentId,
                                           DesktopSlotKey slot, int position, HardwareComponentInstance instance,
                                           UUID requesterId, boolean safeTransition) {
        ServerDesktop runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = runtime.store.require(computerId);
            runtime.service.requireOwner(computer, requesterId);
            requireComponentOwner(instance, requesterId);
            DesktopSlotDefinition definition = computer.platform().orElseThrow().slot(slot)
                    .orElseThrow(() -> new DesktopException("UNKNOWN_SLOT", "The desktop slot does not exist"));
            DesktopComponentAssignment replacement = new DesktopComponentAssignment(slot, position,
                    DesktopInstalledComponent.of(instance, definition.role()));
            DesktopComputer updated = safeTransition ? runtime.service.replaceForMaintenance(computer, componentId, replacement)
                    : runtime.service.replace(computer, componentId, replacement);
            runtime.store.save(updated);
            changed(runtime);
            return updated;
        }
    }

    public static DesktopComputer connectData(MinecraftServer server, UUID computerId, String connectionId,
                                              HardwareComponentPortRef from, HardwareComponentPortRef to, UUID requesterId) {
        ServerDesktop runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = runtime.store.require(computerId);
            runtime.service.requireOwner(computer, requesterId);
            DesktopComputer updated = runtime.service.connectData(computer, connectionId, from, to);
            runtime.store.save(updated);
            changed(runtime);
            return updated;
        }
    }

    public static DesktopComputer disconnectData(MinecraftServer server, UUID computerId, String connectionId,
                                                 UUID requesterId) {
        return updateConnections(server, computerId, requesterId, connectionId, true);
    }

    public static DesktopComputer connectPower(MinecraftServer server, UUID computerId, String connectionId,
                                               HardwareComponentPortRef from, HardwareComponentPortRef to, UUID requesterId) {
        ServerDesktop runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = runtime.store.require(computerId);
            runtime.service.requireOwner(computer, requesterId);
            DesktopComputer updated = runtime.service.connectPower(computer, connectionId, from, to);
            runtime.store.save(updated);
            changed(runtime);
            return updated;
        }
    }

    public static DesktopComputer disconnectPower(MinecraftServer server, UUID computerId, String connectionId,
                                                  UUID requesterId) {
        return updateConnections(server, computerId, requesterId, connectionId, false);
    }

    public static DesktopValidationResult validate(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerDesktop runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = runtime.store.require(computerId);
            runtime.service.requireOwner(computer, requesterId);
            return runtime.service.validate(computer);
        }
    }

    public static DesktopPostResult assess(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerDesktop runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = runtime.store.require(computerId);
            runtime.service.requireOwner(computer, requesterId);
            return runtime.service.assess(computer);
        }
    }

    public static DesktopComputer assessAndUpdate(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerDesktop runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = runtime.store.require(computerId);
            runtime.service.requireOwner(computer, requesterId);
            DesktopComputer updated = runtime.service.assessAndUpdate(computer);
            runtime.store.save(updated);
            changed(runtime);
            return updated;
        }
    }

    public static Optional<DesktopComputer> computer(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerDesktop runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = runtime.store.require(computerId);
            runtime.service.requireOwner(computer, requesterId);
            return Optional.of(computer);
        }
    }

    public static List<DesktopComputer> computers(MinecraftServer server) {
        ServerDesktop runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            return runtime.store.computers();
        }
    }

    public static boolean isPersistenceValid(MinecraftServer server) {
        ServerDesktop runtime = runtime(server);
        synchronized (runtime) {
            return runtime.valid;
        }
    }

    private static DesktopComputer updateConnections(MinecraftServer server, UUID computerId, UUID requesterId,
                                                     String connectionId, boolean data) {
        ServerDesktop runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = runtime.store.require(computerId);
            runtime.service.requireOwner(computer, requesterId);
            DesktopComputer updated = data ? runtime.service.disconnectData(computer, connectionId)
                    : runtime.service.disconnectPower(computer, connectionId);
            runtime.store.save(updated);
            changed(runtime);
            return updated;
        }
    }

    private static void requireComponentOwner(HardwareComponentInstance instance, UUID requesterId) {
        Objects.requireNonNull(instance, "instance");
        if (instance.owner().isPresent() && !instance.owner().orElseThrow().equals(requesterId)) {
            throw new DesktopException("COMPONENT_OWNERSHIP_MISMATCH", "The component belongs to a different player");
        }
    }

    private static ServerDesktop runtime(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        synchronized (SERVERS) {
            return SERVERS.computeIfAbsent(server, DesktopServerRuntime::create);
        }
    }

    private static ServerDesktop create(MinecraftServer server) {
        HardwareModelRegistry models = ManufacturingServerRuntime.modelRegistry(server);
        DesktopFixtureModels.registerBuiltins(models);
        PeripheralFixtureModels.registerBuiltins(models);
        DevicePlatformFixtureModels.registerBuiltins(models);
        DesktopPlatformCatalog platforms = DesktopPlatformCatalog.withBuiltins();
        platforms.registerBuiltIn(PeripheralFixtureModels.platform());
        DevicePlatforms.registerBuiltins(platforms);
        DevicePlatformService service = new DevicePlatformService(models, platforms);
        DesktopComputerStore store = new DesktopComputerStore();
        DesktopSavedData savedData = server.overworld().getDataStorage().computeIfAbsent(DesktopSavedData.type());
        if (savedData == null) {
            savedData = DesktopSavedData.invalid();
        }
        ServerDesktop runtime = new ServerDesktop(service, store, models, platforms, savedData);
        runtime.valid = savedData.applyTo(store, models, platforms);
        if (runtime.valid) {
            changed(runtime);
        }
        return runtime;
    }

    private static void requireValid(ServerDesktop runtime) {
        if (!runtime.valid || !runtime.savedData.isValid()) {
            throw new DesktopException("PERSISTENCE_INVALID", "Desktop persistence is invalid; refusing to risk data loss");
        }
    }

    private static void changed(ServerDesktop runtime) {
        if (!runtime.valid) {
            return;
        }
        runtime.savedData.updateFrom(runtime.store, runtime.platforms);
        runtime.valid = runtime.savedData.isValid();
    }

    private static void shutdown(MinecraftServer server) {
        ServerDesktop runtime;
        synchronized (SERVERS) {
            runtime = SERVERS.remove(server);
        }
        if (runtime != null) {
            synchronized (runtime) {
                changed(runtime);
            }
        }
    }

    private static final class ServerDesktop {
        private final DevicePlatformService service;
        private final DesktopComputerStore store;
        @SuppressWarnings("unused")
        private final HardwareModelRegistry models;
        @SuppressWarnings("unused")
        private final DesktopPlatformCatalog platforms;
        private final DesktopSavedData savedData;
        private boolean valid = true;

        private ServerDesktop(DevicePlatformService service, DesktopComputerStore store, HardwareModelRegistry models,
                              DesktopPlatformCatalog platforms, DesktopSavedData savedData) {
            this.service = service;
            this.store = store;
            this.models = models;
            this.platforms = platforms;
            this.savedData = savedData;
        }
    }
}
