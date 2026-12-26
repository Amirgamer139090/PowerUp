package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.manufacturing.ManufacturingCatalog;
import dev.powerup.hardware.manufacturing.ManufacturingDefinition;
import dev.powerup.hardware.manufacturing.ManufacturingJob;
import dev.powerup.hardware.manufacturing.ManufacturingModels;
import dev.powerup.hardware.manufacturing.ManufacturingResourceLedger;
import dev.powerup.hardware.manufacturing.ManufacturingService;
import dev.powerup.hardware.manufacturing.ManufacturingServiceException;
import dev.powerup.hardware.manufacturing.ManufacturingStationRegistry;
import dev.powerup.hardware.manufacturing.ManufacturingStations;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class ManufacturingServerRuntime {
    private static final String STATION_ID = "precision-assembly";
    private static final Map<MinecraftServer, ServerManufacturing> SERVERS = new WeakHashMap<>();

    private ManufacturingServerRuntime() {
    }

    @SubscribeEvent
    public static void serverTick(ServerTickEvent.Post event) {
        ServerManufacturing runtime;
        synchronized (SERVERS) {
            runtime = SERVERS.get(event.getServer());
        }
        if (runtime == null) {
            return;
        }
        synchronized (runtime) {
            if (!runtime.valid || runtime.service.jobs().stream().noneMatch(ManufacturingServerRuntime::active)) {
                return;
            }
            runtime.service.startQueued();
            runtime.service.advance(1);
            changed(runtime);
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

    public static ManufacturingJob submit(MinecraftServer server, UUID jobId, String definitionId, int revision,
                                           UUID ownerId, String requestedName) {
        return submit(server, jobId, definitionId, revision, Optional.ofNullable(ownerId), Optional.ofNullable(requestedName));
    }

    public static ManufacturingJob submit(MinecraftServer server, UUID jobId, String definitionId, int revision,
                                           Optional<UUID> ownerId, Optional<String> requestedName) {
        ServerManufacturing runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            ManufacturingJob job = runtime.service.submit(jobId, definitionId, revision, STATION_ID, ownerId, requestedName);
            changed(runtime);
            return job;
        }
    }

    public static ManufacturingJob submit(ServerPlayer player, UUID jobId, String definitionId, int revision,
                                           String requestedName) {
        return submit(player.level().getServer(), jobId, definitionId, revision, player.getUUID(), requestedName);
    }

    public static ManufacturingJob start(MinecraftServer server, UUID jobId) {
        ServerManufacturing runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            ManufacturingJob job = runtime.service.start(jobId);
            changed(runtime);
            return job;
        }
    }

    public static ManufacturingJob advance(MinecraftServer server, UUID jobId, long ticks) {
        ServerManufacturing runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            ManufacturingJob job = runtime.service.advance(jobId, ticks);
            changed(runtime);
            return job;
        }
    }

    public static ManufacturingJob cancel(MinecraftServer server, UUID jobId) {
        ServerManufacturing runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            ManufacturingJob job = runtime.service.cancel(jobId);
            changed(runtime);
            return job;
        }
    }

    public static ManufacturingJob fail(MinecraftServer server, UUID jobId, String code, String message) {
        ServerManufacturing runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            ManufacturingJob job = runtime.service.fail(jobId, code, message);
            changed(runtime);
            return job;
        }
    }

    public static Optional<ManufacturingJob> job(MinecraftServer server, UUID jobId) {
        ServerManufacturing runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            return runtime.service.find(jobId);
        }
    }

    public static List<ManufacturingJob> jobs(MinecraftServer server) {
        ServerManufacturing runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            return runtime.service.jobs();
        }
    }

    public static Optional<ItemStack> claimOutput(MinecraftServer server, UUID jobId) {
        ServerManufacturing runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            ManufacturingJob job = runtime.service.requireJob(jobId);
            if (job.outputClaimed()) {
                return Optional.empty();
            }
            if (job.output().isEmpty()) {
                throw new ManufacturingServiceException("OUTPUT_NOT_READY", "Manufacturing output is not available");
            }
            ItemStack stack = outputStack(job.output().orElseThrow());
            runtime.service.claimOutput(jobId);
            changed(runtime);
            return Optional.of(stack);
        }
    }

    public static boolean giveOutput(ServerPlayer player, UUID jobId) {
        ManufacturingJob job = job(player.level().getServer(), jobId).orElseThrow();
        if (job.ownerId().isPresent() && !job.ownerId().orElseThrow().equals(player.getUUID())) {
            throw new ManufacturingServiceException("OUTPUT_OWNER_MISMATCH",
                    "Manufacturing output belongs to a different player");
        }
        Optional<ItemStack> stack = claimOutput(player.level().getServer(), jobId);
        if (stack.isEmpty()) {
            return false;
        }
        ItemStack remaining = stack.orElseThrow().copy();
        player.getInventory().add(remaining);
        player.getInventory().setChanged();
        if (!remaining.isEmpty()) {
            player.drop(remaining, false);
        }
        return true;
    }

    public static ManufacturingJob reconcileInterrupted(MinecraftServer server, UUID jobId) {
        ServerManufacturing runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            ManufacturingJob job = runtime.service.reconcileInterrupted(jobId);
            changed(runtime);
            return job;
        }
    }

    public static ItemStack manufactureNow(MinecraftServer server, UUID jobId, String definitionId, int revision,
                                            UUID ownerId, String requestedName) {
        ServerManufacturing runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            ManufacturingJob job = runtime.service.submit(jobId, definitionId, revision, STATION_ID,
                    Optional.ofNullable(ownerId), Optional.ofNullable(requestedName));
            if (job.outputClaimed()) {
                throw new ManufacturingServiceException("OUTPUT_ALREADY_CLAIMED",
                        "Manufacturing output was already claimed");
            }
            if (job.status() == dev.powerup.hardware.manufacturing.ManufacturingJobStatus.QUEUED) {
                job = runtime.service.start(jobId);
            }
            if (job.status() != dev.powerup.hardware.manufacturing.ManufacturingJobStatus.COMPLETED) {
                ManufacturingDefinition definition = runtime.service.catalog().find(job.definitionKey()).orElseThrow();
                job = runtime.service.advance(jobId, definition.durationTicks());
            }
            if (job.output().isEmpty()) {
                throw new ManufacturingServiceException("MANUFACTURING_FAILED", "Manufacturing did not produce output");
            }
            ItemStack stack = outputStack(job.output().orElseThrow());
            runtime.service.claimOutput(jobId);
            changed(runtime);
            return stack;
        }
    }

    public static ItemStack manufactureNow(ServerPlayer player, UUID jobId, String definitionId, int revision,
                                            String requestedName) {
        return manufactureNow(player.level().getServer(), jobId, definitionId, revision, player.getUUID(), requestedName);
    }

    public static HardwareModelRegistry modelRegistry(MinecraftServer server) {
        return runtime(server).service.catalog().modelRegistry();
    }

    public static ManufacturingCatalog manufacturingCatalog(MinecraftServer server) {
        return runtime(server).service.catalog();
    }

    public static boolean isPersistenceValid(MinecraftServer server) {
        ServerManufacturing runtime = runtime(server);
        synchronized (runtime) {
            return runtime.valid;
        }
    }

    private static ItemStack outputStack(HardwareComponentInstance instance) {
        ItemStack stack = HardwareItems.createStack(instance);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(
                instance.customName().orElse(instance.modelId())));
        stack.set(DataComponents.ITEM_NAME, Component.literal(instance.modelId() + " R" + instance.revision()));
        return stack;
    }

    private static boolean active(ManufacturingJob job) {
        return job.status() == dev.powerup.hardware.manufacturing.ManufacturingJobStatus.QUEUED
                || job.status() == dev.powerup.hardware.manufacturing.ManufacturingJobStatus.RUNNING;
    }

    private static ServerManufacturing runtime(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        synchronized (SERVERS) {
            return SERVERS.computeIfAbsent(server, ManufacturingServerRuntime::create);
        }
    }

    private static ServerManufacturing create(MinecraftServer server) {
        ManufacturingResourceLedger ledger = ManufacturingResourceLedger.withDefaults();
        ManufacturingStationRegistry stations = new ManufacturingStationRegistry();
        stations.register(ManufacturingStations.inMemory(STATION_ID, Set.of(ManufacturingModels.PRECISION_ASSEMBLY),
                1, 8, ledger));
        ManufacturingService service = new ManufacturingService(ManufacturingCatalog.withBuiltins(), stations,
                server::getTickCount, UUID::randomUUID, (ownerId, stationId) -> {
            if (ownerId == null) {
                return ledger;
            }
            ServerPlayer player = server.getPlayerList().getPlayer(ownerId);
            if (player == null) {
                throw new ManufacturingServiceException("OWNER_OFFLINE", "Manufacturing owner is not online");
            }
            return new PlayerInventoryResourceTransaction(player, ledger);
        });
        ManufacturingSavedData savedData = savedData(server);
        ServerManufacturing runtime = new ServerManufacturing(service, savedData);
        runtime.valid = savedData.applyTo(service);
        if (runtime.valid) {
            changed(runtime);
        }
        return runtime;
    }

    private static ManufacturingSavedData savedData(MinecraftServer server) {
        ManufacturingSavedData data = server.overworld().getDataStorage()
                .computeIfAbsent(ManufacturingSavedData.type());
        return data == null ? ManufacturingSavedData.invalid() : data;
    }

    private static void requireValid(ServerManufacturing runtime) {
        if (!runtime.valid || !runtime.savedData.isValid()) {
            throw new ManufacturingServiceException("PERSISTENCE_INVALID",
                    "Manufacturing persistence is invalid; refusing to risk data loss");
        }
    }

    private static void changed(ServerManufacturing runtime) {
        if (!runtime.valid) {
            return;
        }
        runtime.savedData.updateFrom(runtime.service);
        runtime.valid = runtime.savedData.isValid();
    }

    private static void shutdown(MinecraftServer server) {
        ServerManufacturing runtime;
        synchronized (SERVERS) {
            runtime = SERVERS.remove(server);
        }
        if (runtime != null) {
            synchronized (runtime) {
                changed(runtime);
            }
        }
    }

    private static final class ServerManufacturing {
        private final ManufacturingService service;
        private final ManufacturingSavedData savedData;
        private boolean valid = true;

        private ServerManufacturing(ManufacturingService service, ManufacturingSavedData savedData) {
            this.service = service;
            this.savedData = savedData;
        }
    }
}
