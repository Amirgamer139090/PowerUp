package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.engineering.EngineeringCostEstimate;
import dev.powerup.hardware.engineering.EngineeringCostEstimator;
import dev.powerup.hardware.engineering.EngineeringDesignKey;
import dev.powerup.hardware.engineering.EngineeringDesignRevision;
import dev.powerup.hardware.engineering.EngineeringDesignService;
import dev.powerup.hardware.engineering.EngineeringException;
import dev.powerup.hardware.engineering.EngineeringProfileRegistry;
import dev.powerup.hardware.engineering.EngineeringRegistrationService;
import dev.powerup.hardware.engineering.EngineeringSubmission;
import dev.powerup.hardware.engineering.EngineeringValidationEngine;
import dev.powerup.hardware.engineering.EngineeringValidationResult;
import dev.powerup.hardware.manufacturing.ManufacturingCatalog;
import dev.powerup.hardware.manufacturing.ManufacturingDefinition;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class EngineeringServerRuntime {
    private static final Map<MinecraftServer, ServerEngineering> SERVERS = new WeakHashMap<>();

    private EngineeringServerRuntime() {
    }

    @SubscribeEvent
    public static void serverStopping(ServerStoppingEvent event) {
        shutdown(event.getServer());
    }

    @SubscribeEvent
    public static void serverStopped(ServerStoppedEvent event) {
        shutdown(event.getServer());
    }

    public static EngineeringDesignRevision saveRevision(MinecraftServer server, EngineeringDesignRevision revision,
                                                          UUID requesterId) {
        ServerEngineering runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            EngineeringDesignRevision saved = runtime.designs.save(revision, requesterId);
            changed(runtime);
            return saved;
        }
    }

    public static EngineeringDesignRevision saveRevision(ServerPlayer player, EngineeringDesignRevision revision) {
        return saveRevision(player.level().getServer(), revision, player.getUUID());
    }

    public static EngineeringSubmission submit(MinecraftServer server, EngineeringDesignKey key, UUID requesterId) {
        ServerEngineering runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            EngineeringDesignRevision revision = runtime.designs.require(key);
            return EngineeringSubmission.create(revision, runtime.profiles.require(revision.profileId()), runtime.engine,
                    runtime.estimator, Optional.of(requesterId));
        }
    }

    public static EngineeringSubmission submit(ServerPlayer player, EngineeringDesignKey key) {
        return submit(player.level().getServer(), key, player.getUUID());
    }

    public static EngineeringValidationResult validate(MinecraftServer server, EngineeringDesignKey key, UUID requesterId) {
        return submit(server, key, requesterId).validation();
    }

    public static HardwareModel registerModel(MinecraftServer server, EngineeringSubmission submission, UUID requesterId) {
        ServerEngineering runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            requireStored(runtime, submission, requesterId);
            HardwareModel model = runtime.registrations.registerModel(submission, requesterId);
            runtime.designs.markRegistered(submission.revision().key(), requesterId);
            changed(runtime);
            return model;
        }
    }

    public static HardwareModel registerModel(ServerPlayer player, EngineeringSubmission submission) {
        return registerModel(player.level().getServer(), submission, player.getUUID());
    }

    public static ManufacturingDefinition registerManufacturingDefinition(MinecraftServer server,
                                                                         EngineeringSubmission submission,
                                                                         UUID requesterId) {
        ServerEngineering runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            requireStored(runtime, submission, requesterId);
            ManufacturingDefinition definition = runtime.registrations.registerManufacturingDefinition(submission, requesterId);
            runtime.designs.markRegistered(submission.revision().key(), requesterId);
            changed(runtime);
            return definition;
        }
    }

    public static ManufacturingDefinition registerManufacturingDefinition(ServerPlayer player,
                                                                         EngineeringSubmission submission) {
        return registerManufacturingDefinition(player.level().getServer(), submission, player.getUUID());
    }

    public static Optional<EngineeringDesignRevision> revision(MinecraftServer server, EngineeringDesignKey key) {
        ServerEngineering runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            return runtime.designs.find(key);
        }
    }

    public static List<EngineeringDesignRevision> revisions(MinecraftServer server) {
        ServerEngineering runtime = runtime(server);
        synchronized (runtime) {
            requireValid(runtime);
            return runtime.designs.revisions();
        }
    }

    public static EngineeringCostEstimate estimate(MinecraftServer server, EngineeringDesignKey key, UUID requesterId) {
        return submit(server, key, requesterId).costEstimate();
    }

    public static boolean isPersistenceValid(MinecraftServer server) {
        ServerEngineering runtime = runtime(server);
        synchronized (runtime) {
            return runtime.valid;
        }
    }

    private static ServerEngineering runtime(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        synchronized (SERVERS) {
            return SERVERS.computeIfAbsent(server, EngineeringServerRuntime::create);
        }
    }

    private static ServerEngineering create(MinecraftServer server) {
        HardwareModelRegistry models = ManufacturingServerRuntime.modelRegistry(server);
        ManufacturingCatalog catalog = ManufacturingServerRuntime.manufacturingCatalog(server);
        EngineeringProfileRegistry profiles = EngineeringProfileRegistry.withBuiltins();
        EngineeringDesignService designs = new EngineeringDesignService(profiles);
        EngineeringValidationEngine engine = new EngineeringValidationEngine();
        EngineeringCostEstimator estimator = new EngineeringCostEstimator();
        EngineeringRegistrationService registrations = new EngineeringRegistrationService(models, catalog, profiles, engine,
                estimator);
        EngineeringSavedData savedData = server.overworld().getDataStorage().computeIfAbsent(EngineeringSavedData.type());
        if (savedData == null) {
            savedData = EngineeringSavedData.invalid();
        }
        ServerEngineering runtime = new ServerEngineering(designs, profiles, engine, estimator, registrations, savedData);
        runtime.valid = savedData.applyTo(designs);
        if (runtime.valid) {
            try {
                registrations.restoreRegistered(designs);
            } catch (RuntimeException error) {
                runtime.valid = false;
            }
        }
        if (runtime.valid) {
            changed(runtime);
        }
        return runtime;
    }

    private static void requireStored(ServerEngineering runtime, EngineeringSubmission submission, UUID requesterId) {
        EngineeringDesignRevision stored = runtime.designs.require(submission.revision().key());
        EngineeringDesignRevision normalized = new EngineeringDesignRevision(
                stored.design().toBuilder().state(submission.revision().design().state()).build(), stored.profileId());
        if (!normalized.equals(submission.revision()) || stored.design().ownerId().isEmpty()
                || !stored.design().ownerId().orElseThrow().equals(requesterId)) {
            throw new EngineeringException("DESIGN_NOT_FOUND", "Submission is not a stored design owned by the requester");
        }
    }

    private static void requireValid(ServerEngineering runtime) {
        if (!runtime.valid || !runtime.savedData.isValid()) {
            throw new EngineeringException("PERSISTENCE_INVALID",
                    "Engineering persistence is invalid; refusing to risk data loss");
        }
    }

    private static void changed(ServerEngineering runtime) {
        if (!runtime.valid) {
            return;
        }
        runtime.savedData.updateFrom(runtime.designs);
        runtime.valid = runtime.savedData.isValid();
    }

    private static void shutdown(MinecraftServer server) {
        ServerEngineering runtime;
        synchronized (SERVERS) {
            runtime = SERVERS.remove(server);
        }
        if (runtime != null) {
            synchronized (runtime) {
                changed(runtime);
            }
        }
    }

    private static final class ServerEngineering {
        private final EngineeringDesignService designs;
        private final EngineeringProfileRegistry profiles;
        private final EngineeringValidationEngine engine;
        private final EngineeringCostEstimator estimator;
        private final EngineeringRegistrationService registrations;
        private final EngineeringSavedData savedData;
        private boolean valid = true;

        private ServerEngineering(EngineeringDesignService designs, EngineeringProfileRegistry profiles,
                                  EngineeringValidationEngine engine, EngineeringCostEstimator estimator,
                                  EngineeringRegistrationService registrations, EngineeringSavedData savedData) {
            this.designs = designs;
            this.profiles = profiles;
            this.engine = engine;
            this.estimator = estimator;
            this.registrations = registrations;
            this.savedData = savedData;
        }
    }
}
