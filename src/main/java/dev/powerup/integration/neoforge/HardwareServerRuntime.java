package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopComputerStore;
import dev.powerup.hardware.desktop.DesktopException;
import dev.powerup.hardware.desktop.DesktopFixtureModels;
import dev.powerup.hardware.desktop.DesktopPlatformCatalog;
import dev.powerup.hardware.peripheral.PeripheralFixtureModels;
import dev.powerup.hardware.platform.DevicePlatformFixtureModels;
import dev.powerup.hardware.platform.DevicePlatformService;
import dev.powerup.hardware.platform.DevicePlatforms;
import dev.powerup.hardware.runtime.HardwareExecutionProfile;
import dev.powerup.hardware.runtime.HardwareExecutionResult;
import dev.powerup.hardware.runtime.HardwareRuntime;
import dev.powerup.hardware.runtime.HardwareRuntimeInspection;
import dev.powerup.hardware.runtime.HardwareRuntimeManager;
import dev.powerup.hardware.runtime.HardwareRuntimeStateStore;
import dev.powerup.runtime.device.DeviceCheckpointResult;
import dev.powerup.runtime.device.DeviceRestoreResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageProfile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class HardwareServerRuntime {
    private static final Map<MinecraftServer, ServerHardware> SERVERS = new WeakHashMap<>();

    private HardwareServerRuntime() {
    }

    @SubscribeEvent
    public static void serverStopping(ServerStoppingEvent event) {
        shutdown(event.getServer());
    }

    @SubscribeEvent
    public static void serverStopped(ServerStoppedEvent event) {
        shutdown(event.getServer());
    }

    public static HardwareRuntime createRuntime(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerHardware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = runtime.computers.require(computerId);
            runtime.service.requireOwner(computer, requesterId);
            if (runtime.manager.contains(computerId)) {
                throw new DesktopException("DUPLICATE_COMPUTER_RUNTIME", "Computer runtime already exists");
            }
            HardwareExecutionProfile profile = HardwareExecutionProfile.from(computer, runtime.service);
            runtime.manager.create(computer, requesterId, backends(runtime, computer, profile), null);
            changed(runtime);
            return runtime.manager.get(computerId, requesterId);
        }
    }

    public static HardwareRuntime getRuntime(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerHardware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            return runtime.manager.get(computerId, requesterId);
        }
    }

    public static HardwareExecutionResult startSource(MinecraftServer server, UUID computerId, String path,
                                                       long sourceRevision, long programRevision, UUID requesterId) {
        ServerHardware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            HardwareExecutionResult result = runtime.manager.get(computerId, requesterId)
                    .startSource(path, sourceRevision, programRevision);
            changed(runtime);
            return result;
        }
    }

    public static HardwareExecutionResult start(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerHardware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            HardwareExecutionResult result = runtime.manager.get(computerId, requesterId).start();
            changed(runtime);
            return result;
        }
    }

    public static HardwareExecutionResult stop(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerHardware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            HardwareExecutionResult result = runtime.manager.get(computerId, requesterId).stop();
            changed(runtime);
            return result;
        }
    }

    public static HardwareExecutionResult suspend(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerHardware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            HardwareExecutionResult result = runtime.manager.get(computerId, requesterId).suspend();
            changed(runtime);
            return result;
        }
    }

    public static HardwareExecutionResult resume(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerHardware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            HardwareExecutionResult result = runtime.manager.get(computerId, requesterId).resume();
            changed(runtime);
            return result;
        }
    }

    public static HardwareExecutionResult tick(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerHardware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            HardwareExecutionResult result = runtime.manager.tick(computerId, requesterId);
            changed(runtime);
            return result;
        }
    }

    public static HardwareRuntimeInspection inspect(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerHardware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            return runtime.manager.get(computerId, requesterId).inspect();
        }
    }

    public static DeviceCheckpointResult checkpoint(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerHardware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DeviceCheckpointResult result = runtime.manager.get(computerId, requesterId).checkpoint();
            changed(runtime);
            return result;
        }
    }

    public static DeviceRestoreResult restore(MinecraftServer server, UUID computerId, byte[] record, PbcModule module,
                                               String expectedFingerprint, UUID requesterId) {
        ServerHardware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DeviceRestoreResult result = runtime.manager.get(computerId, requesterId)
                    .restore(record, module, expectedFingerprint);
            changed(runtime);
            return result;
        }
    }

    public static DesktopComputer syncComputer(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerHardware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            if (!runtime.desktopData.applyTo(runtime.computers, runtime.models, runtime.platforms)) {
                throw new DesktopException("PERSISTENCE_INVALID", "Desktop computer persistence could not be reloaded");
            }
            DesktopComputer computer = runtime.computers.require(computerId);
            runtime.service.requireOwner(computer, requesterId);
            if (runtime.manager.contains(computerId)) {
                runtime.manager.update(computer, requesterId);
            } else {
                HardwareExecutionProfile profile = HardwareExecutionProfile.from(computer, runtime.service);
                runtime.manager.create(computer, requesterId, backends(runtime, computer, profile), null);
            }
            changed(runtime);
            return computer;
        }
    }

    public static void removeRuntime(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerHardware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            runtime.manager.remove(computerId, requesterId);
            runtime.states.remove(computerId);
            runtime.storage.remove(computerId);
            changed(runtime);
        }
    }

    public static List<DesktopComputer> computers(MinecraftServer server) {
        ServerHardware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            return runtime.computers.computers();
        }
    }

    public static void save(MinecraftServer server) {
        ServerHardware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            changed(runtime);
        }
    }

    public static boolean isPersistenceValid(MinecraftServer server) {
        ServerHardware runtime = runtime(server);
        synchronized (runtime) {
            return runtime.valid && runtime.desktopData.isValid() && runtime.hardwareData.isValid();
        }
    }

    private static List<StorageBackend> backends(ServerHardware runtime, DesktopComputer computer,
                                                  HardwareExecutionProfile profile) {
        Map<UUID, ComputerStorageBackend> devices = runtime.storage.computeIfAbsent(computer.id(),
                ignored -> new HashMap<>());
        List<StorageBackend> result = new ArrayList<>();
        for (HardwareExecutionProfile.StorageSnapshot device : profile.storage()) {
            UUID deviceId = UUID.fromString(device.componentId());
            ComputerStorageBackend backend = devices.get(deviceId);
            if (backend == null) {
                backend = new ComputerStorageBackend(StorageProfile.defaults());
                devices.put(deviceId, backend);
            }
            result.add(backend);
        }
        return result;
    }

    private static ServerHardware runtime(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        synchronized (SERVERS) {
            return SERVERS.computeIfAbsent(server, HardwareServerRuntime::create);
        }
    }

    private static ServerHardware create(MinecraftServer server) {
        HardwareModelRegistry models = ManufacturingServerRuntime.modelRegistry(server);
        DesktopFixtureModels.registerBuiltins(models);
        PeripheralFixtureModels.registerBuiltins(models);
        DevicePlatformFixtureModels.registerBuiltins(models);
        DesktopPlatformCatalog platforms = DesktopPlatformCatalog.withBuiltins();
        platforms.registerBuiltIn(PeripheralFixtureModels.platform());
        DevicePlatforms.registerBuiltins(platforms);
        DevicePlatformService service = new DevicePlatformService(models, platforms);
        DesktopComputerStore computers = new DesktopComputerStore();
        DesktopSavedData desktopData = server.overworld().getDataStorage().computeIfAbsent(DesktopSavedData.type());
        if (desktopData == null) {
            desktopData = DesktopSavedData.invalid();
        }
        HardwareSavedData hardwareData = server.overworld().getDataStorage().computeIfAbsent(HardwareSavedData.type());
        if (hardwareData == null) {
            hardwareData = HardwareSavedData.invalid();
        }
        HardwareRuntimeStateStore states = new HardwareRuntimeStateStore();
        Map<UUID, Map<UUID, ComputerStorageBackend>> storage = new HashMap<>();
        boolean valid = desktopData.applyTo(computers, models, platforms)
                && hardwareData.applyTo(states, storage, StorageProfile.defaults());
        ServerHardware runtime = new ServerHardware(service, computers, models, platforms, desktopData, hardwareData,
                states, storage);
        runtime.valid = valid;
        if (valid) {
            for (DesktopComputer computer : computers.computers()) {
                if (computer.ownerId().isEmpty()) {
                    continue;
                }
                try {
                    HardwareExecutionProfile profile = HardwareExecutionProfile.from(computer, service);
                    HardwareRuntime created = runtime.manager.create(computer, computer.ownerId().orElseThrow(),
                            backends(runtime, computer, profile), null);
                    states.find(computer.id()).ifPresent(created::restoreSnapshot);
                } catch (RuntimeException ignored) {
                }
            }
            changed(runtime);
        }
        return runtime;
    }

    private static void requireValid(ServerHardware runtime) {
        if (!runtime.valid || !runtime.desktopData.isValid() || !runtime.hardwareData.isValid()) {
            throw new DesktopException("PERSISTENCE_INVALID", "Hardware runtime persistence is invalid");
        }
    }

    private static void changed(ServerHardware runtime) {
        if (!runtime.valid) {
            return;
        }
        runtime.desktopData.updateFrom(runtime.computers, runtime.platforms);
        runtime.manager.saveSnapshots(runtime.states);
        runtime.hardwareData.updateFrom(runtime.states, runtime.storage);
        runtime.valid = runtime.desktopData.isValid() && runtime.hardwareData.isValid();
    }

    private static void shutdown(MinecraftServer server) {
        ServerHardware runtime;
        synchronized (SERVERS) {
            runtime = SERVERS.remove(server);
        }
        if (runtime != null) {
            synchronized (runtime) {
                runtime.manager.deactivateAll();
                changed(runtime);
            }
        }
    }

    private static final class ServerHardware {
        private final DevicePlatformService service;
        private final DesktopComputerStore computers;
        private final HardwareModelRegistry models;
        private final DesktopPlatformCatalog platforms;
        private final DesktopSavedData desktopData;
        private final HardwareSavedData hardwareData;
        private final HardwareRuntimeStateStore states;
        private final Map<UUID, Map<UUID, ComputerStorageBackend>> storage;
        private final HardwareRuntimeManager manager;
        private boolean valid = true;

        private ServerHardware(DevicePlatformService service, DesktopComputerStore computers, HardwareModelRegistry models,
                               DesktopPlatformCatalog platforms, DesktopSavedData desktopData, HardwareSavedData hardwareData,
                               HardwareRuntimeStateStore states, Map<UUID, Map<UUID, ComputerStorageBackend>> storage) {
            this.service = service;
            this.computers = computers;
            this.models = models;
            this.platforms = platforms;
            this.desktopData = desktopData;
            this.hardwareData = hardwareData;
            this.states = states;
            this.storage = storage;
            this.manager = new HardwareRuntimeManager(service);
        }
    }
}
