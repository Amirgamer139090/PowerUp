package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.firmware.FirmwareCompatibilityResult;
import dev.powerup.hardware.firmware.FirmwareExecutionCoordinator;
import dev.powerup.hardware.firmware.FirmwareImage;
import dev.powerup.hardware.firmware.FirmwareImageId;
import dev.powerup.hardware.firmware.FirmwareImageInspection;
import dev.powerup.hardware.firmware.FirmwareImageMetadata;
import dev.powerup.hardware.firmware.FirmwareImageInstallation;
import dev.powerup.hardware.firmware.FirmwareLimits;
import dev.powerup.hardware.firmware.FirmwareRecoveryStatus;
import dev.powerup.hardware.firmware.FirmwareStartupResult;
import dev.powerup.hardware.firmware.FirmwareStorage;
import dev.powerup.hardware.firmware.FirmwareStorageBinding;
import dev.powerup.hardware.firmware.FirmwareStorageInspection;
import dev.powerup.hardware.firmware.FirmwareStorageManager;
import dev.powerup.hardware.firmware.FirmwareException;
import dev.powerup.hardware.firmware.PiosProvisioner;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class FirmwareServerRuntime {
    private static final Map<MinecraftServer, ServerFirmware> SERVERS = new WeakHashMap<>();

    private FirmwareServerRuntime() {
    }

    @SubscribeEvent
    public static void serverStopping(ServerStoppingEvent event) {
        shutdown(event.getServer());
    }

    @SubscribeEvent
    public static void serverStopped(ServerStoppedEvent event) {
        shutdown(event.getServer());
    }

    @SubscribeEvent
    public static void serverTick(ServerTickEvent.Post event) {
        ServerFirmware runtime = SERVERS.get(event.getServer());
        if (runtime != null) {
            synchronized (runtime) {
                if (runtime.valid) {
                    runtime.coordinator.tickFirmware();
                }
            }
        }
    }

    public static FirmwareStorageInspection inspect(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            FirmwareStorage storage = storage(runtime, computer(server, computerId, requesterId), requesterId);
            FirmwareStorageInspection result = storage.inspect(requesterId);
            changed(runtime);
            return result;
        }
    }

    public static List<FirmwareImageInspection> listImages(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            FirmwareStorage storage = storage(runtime, computer(server, computerId, requesterId), requesterId);
            List<FirmwareImageInspection> result = storage.listImages(requesterId);
            changed(runtime);
            return result;
        }
    }

    public static FirmwareImageMetadata metadata(MinecraftServer server, UUID computerId, FirmwareImageId imageId,
                                                  UUID requesterId) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            FirmwareStorage storage = storage(runtime, computer(server, computerId, requesterId), requesterId);
            FirmwareImageMetadata result = storage.metadata(imageId, requesterId);
            changed(runtime);
            return result;
        }
    }

    public static byte[] readImage(MinecraftServer server, UUID computerId, FirmwareImageId imageId,
                                   UUID requesterId) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            FirmwareStorage storage = storage(runtime, computer(server, computerId, requesterId), requesterId);
            byte[] result = storage.readImage(imageId, requesterId);
            changed(runtime);
            return result;
        }
    }

    public static FirmwareRecoveryStatus recoveryStatus(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            FirmwareStorage storage = storage(runtime, computer(server, computerId, requesterId), requesterId);
            FirmwareRecoveryStatus result = storage.recoveryStatus(requesterId);
            changed(runtime);
            return result;
        }
    }

    public static FirmwareCompatibilityResult validateImage(MinecraftServer server, UUID computerId,
                                                             FirmwareImage image, UUID requesterId) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = computer(server, computerId, requesterId);
            FirmwareStorage storage = storage(runtime, computer, requesterId);
            FirmwareCompatibilityResult result = storage.validateImage(image, computer, requesterId);
            changed(runtime);
            return result;
        }
    }

    public static FirmwareImageInstallation installPrimary(MinecraftServer server, UUID computerId,
                                                            FirmwareImage image, Optional<String> displayName,
                                                            UUID requesterId) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = computer(server, computerId, requesterId);
            FirmwareStorage storage = storage(runtime, computer, requesterId);
            FirmwareImageInstallation result = storage.installPrimary(image, computer, displayName, requesterId);
            changed(runtime);
            return result;
        }
    }

    public static FirmwareImageInstallation installCustom(MinecraftServer server, UUID computerId,
                                                           FirmwareImage image, Optional<String> displayName,
                                                           UUID requesterId) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = computer(server, computerId, requesterId);
            FirmwareStorage storage = storage(runtime, computer, requesterId);
            FirmwareImageInstallation result = storage.installCustom(image, computer, displayName, requesterId);
            changed(runtime);
            return result;
        }
    }

    public static FirmwareImageInstallation installRecovery(MinecraftServer server, UUID computerId,
                                                             FirmwareImage image, Optional<String> displayName,
                                                             UUID requesterId) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = computer(server, computerId, requesterId);
            FirmwareStorage storage = storage(runtime, computer, requesterId);
            FirmwareImageInstallation result = storage.installRecovery(image, computer, displayName, requesterId);
            changed(runtime);
            return result;
        }
    }

    public static FirmwareImageMetadata selectPrimary(MinecraftServer server, UUID computerId,
                                                       FirmwareImageId imageId, UUID requesterId) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = computer(server, computerId, requesterId);
            FirmwareStorage storage = storage(runtime, computer, requesterId);
            FirmwareImageMetadata result = storage.selectPrimary(imageId, computer, requesterId);
            changed(runtime);
            return result;
        }
    }

    public static void removeCustom(MinecraftServer server, UUID computerId, FirmwareImageId imageId,
                                    UUID requesterId) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = computer(server, computerId, requesterId);
            FirmwareStorage storage = storage(runtime, computer, requesterId);
            storage.removeCustom(imageId, computer, requesterId);
            changed(runtime);
        }
    }

    public static void reconcile(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            FirmwareStorage storage = storage(runtime, computer(server, computerId, requesterId), requesterId);
            storage.reconcile(requesterId);
            changed(runtime);
        }
    }

    public static void save(MinecraftServer server) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            changed(runtime);
        }
    }

    public static boolean isPersistenceValid(MinecraftServer server) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            return runtime.valid && runtime.savedData.isValid();
        }
    }

    /**
     * Starts firmware execution for a computer through the canonical runtime.
     * The host remains the root of trust.
     */
    public static FirmwareStartupResult startFirmware(MinecraftServer server, UUID computerId,
                                                       UUID requesterId) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = computer(server, computerId, requesterId);
            FirmwareStartupResult result = runtime.coordinator.startFirmware(computer, requesterId);
            changed(runtime);
            return result;
        }
    }

    /**
     * Terminates an active firmware session for a computer.
     */
    public static boolean terminateFirmware(MinecraftServer server, UUID computerId) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            boolean terminated = runtime.coordinator.terminateFirmware(computerId);
            changed(runtime);
            return terminated;
        }
    }

    /**
     * Checks if a firmware session is currently active for a computer.
     */
    public static boolean hasActiveFirmwareSession(MinecraftServer server, UUID computerId) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            return runtime.coordinator.hasActiveSession(computerId);
        }
    }

    /**
     * Gets the current state of a firmware session for a computer.
     */
    public static Optional<FirmwareExecutionCoordinator.FirmwareSessionState> getFirmwareSessionState(
            MinecraftServer server, UUID computerId) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            return runtime.coordinator.getSessionState(computerId);
        }
    }

    /**
     * Provisions the default PIOS image if no primary firmware exists.
     * Idempotent and server-authoritative. Never overwrites custom or recovery images.
     */
    public static boolean provisionDefaultPios(MinecraftServer server, UUID computerId, UUID requesterId) {
        ServerFirmware runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            DesktopComputer computer = computer(server, computerId, requesterId);
            FirmwareStorage storage = storage(runtime, computer, requesterId);
            boolean provisioned = PiosProvisioner.provisionIfNeeded(storage, computer, requesterId);
            changed(runtime);
            return provisioned;
        }
    }

    private static DesktopComputer computer(MinecraftServer server, UUID computerId, UUID requesterId) {
        return DesktopServerRuntime.computer(server, computerId, requesterId)
                .orElseThrow(() -> new FirmwareException("COMPUTER_NOT_FOUND", "The firmware computer does not exist"));
    }

    private static FirmwareStorage storage(ServerFirmware runtime, DesktopComputer computer, UUID requesterId) {
        FirmwareStorage storage = runtime.manager.open(computer, requesterId);
        requireValid(runtime);
        return storage;
    }

    private static ServerFirmware runtime(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        synchronized (SERVERS) {
            return SERVERS.computeIfAbsent(server, FirmwareServerRuntime::create);
        }
    }

    private static ServerFirmware create(MinecraftServer server) {
        FirmwareLimits limits = FirmwareLimits.defaults();
        FirmwareStorageManager manager = new FirmwareStorageManager(
                binding -> new ComputerStorageBackend(limits.storageProfile()), limits);
        FirmwareSavedData savedData = server.overworld().getDataStorage().computeIfAbsent(FirmwareSavedData.type());
        if (savedData == null) {
            savedData = FirmwareSavedData.invalid();
        }
        ServerFirmware runtime = new ServerFirmware(manager, savedData);
        runtime.valid = savedData.applyTo(manager, limits);
        if (runtime.valid) {
            changed(runtime);
        }
        return runtime;
    }

    private static void requireValid(ServerFirmware runtime) {
        if (!runtime.valid || !runtime.savedData.isValid()) {
            throw new FirmwareException("PERSISTENCE_INVALID", "Firmware persistence is invalid");
        }
    }

    private static void changed(ServerFirmware runtime) {
        if (!runtime.valid) {
            return;
        }
        runtime.savedData.updateFrom(runtime.manager);
        runtime.valid = runtime.savedData.isValid();
    }

    private static void shutdown(MinecraftServer server) {
        ServerFirmware runtime;
        synchronized (SERVERS) {
            runtime = SERVERS.remove(server);
        }
        if (runtime != null) {
            synchronized (runtime) {
                runtime.coordinator.shutdown();
                changed(runtime);
            }
        }
    }

    private static final class ServerFirmware {
        private final FirmwareStorageManager manager;
        private final FirmwareSavedData savedData;
        private final FirmwareExecutionCoordinator coordinator;
        private boolean valid = true;

        private ServerFirmware(FirmwareStorageManager manager, FirmwareSavedData savedData) {
            this.manager = manager;
            this.savedData = savedData;
            this.coordinator = new FirmwareExecutionCoordinator(manager);
        }
    }
}
