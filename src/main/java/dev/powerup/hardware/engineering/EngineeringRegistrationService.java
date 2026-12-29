package dev.powerup.hardware.engineering;

import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.manufacturing.ManufacturingCatalog;
import dev.powerup.hardware.manufacturing.ManufacturingDefinition;
import dev.powerup.hardware.manufacturing.ManufacturingDefinitionKey;
import dev.powerup.hardware.manufacturing.ManufacturingDefinitionOrigin;
import dev.powerup.hardware.manufacturing.ManufacturingDefinitionValidationState;
import dev.powerup.hardware.manufacturing.ManufacturingModels;
import dev.powerup.hardware.manufacturing.ManufacturingOutputMetadataPolicy;
import java.util.Objects;
import java.util.UUID;

public final class EngineeringRegistrationService {
    public static final String DEFINITION_PREFIX = "ENG-MFG-";
    private static final long MANUFACTURING_DURATION_TICKS = 200;
    private final HardwareModelRegistry modelRegistry;
    private final ManufacturingCatalog manufacturingCatalog;
    private final EngineeringProfileRegistry profiles;
    private final EngineeringValidationEngine engine;
    private final EngineeringCostEstimator estimator;

    public EngineeringRegistrationService(HardwareModelRegistry modelRegistry, ManufacturingCatalog manufacturingCatalog,
                                          EngineeringProfileRegistry profiles, EngineeringValidationEngine engine,
                                          EngineeringCostEstimator estimator) {
        this.modelRegistry = Objects.requireNonNull(modelRegistry, "modelRegistry");
        this.manufacturingCatalog = Objects.requireNonNull(manufacturingCatalog, "manufacturingCatalog");
        this.profiles = Objects.requireNonNull(profiles, "profiles");
        this.engine = Objects.requireNonNull(engine, "engine");
        this.estimator = Objects.requireNonNull(estimator, "estimator");
        if (manufacturingCatalog.modelRegistry() != modelRegistry) {
            throw new IllegalArgumentException("Manufacturing catalog must use the same hardware model registry");
        }
    }

    public HardwareModel registerModel(EngineeringSubmission submission, UUID requesterId) {
        EngineeringDesignRevision revision = validated(submission, requesterId);
        HardwareModel model = EngineeringModelConverter.toModel(revision.design());
        if (modelRegistry.find(model.key()).isPresent()) {
            throw new EngineeringException("DUPLICATE_MODEL", "A hardware model already uses this key");
        }
        requireDefinitionCapacity(revision);
        if (modelRegistry.models().size() >= HardwareModelRegistry.MAX_MODELS
                || modelRegistry.models(model.modelId()).size() >= HardwareModelRegistry.MAX_REVISIONS_PER_MODEL) {
            throw new EngineeringException("MODEL_REGISTRY_FULL", "Hardware model registry capacity exceeded");
        }
        modelRegistry.registerExternal(model);
        return model;
    }

    public ManufacturingDefinition registerManufacturingDefinition(EngineeringSubmission submission, UUID requesterId) {
        EngineeringDesignRevision revision = validated(submission, requesterId);
        HardwareModel model = EngineeringModelConverter.toModel(revision.design());
        HardwareModel registered = modelRegistry.find(model.key())
                .orElseThrow(() -> new EngineeringException("MODEL_NOT_REGISTERED",
                        "Register the hardware model before its manufacturing definition"));
        if (!registered.equals(model)) {
            throw new EngineeringException("MODEL_MISMATCH", "Registered model does not match the validated design");
        }
        ManufacturingDefinitionKey definitionKey = definitionKey(revision);
        requireDefinitionCapacity(revision);
        ManufacturingDefinition definition = definitionFor(revision, submission);
        manufacturingCatalog.registerExternal(definition);
        return definition;
    }

    public void restoreRegistered(EngineeringDesignService designs) {
        Objects.requireNonNull(designs, "designs");
        for (EngineeringDesignRevision revision : designs.revisions()) {
            if (revision.design().state() != EngineeringDesignState.REGISTERED) {
                continue;
            }
            UUID owner = revision.design().ownerId()
                    .orElseThrow(() -> new EngineeringException("OWNER_REQUIRED", "Registered design has no owner"));
            EngineeringSubmission submission = EngineeringSubmission.create(revision, profiles.require(revision.profileId()),
                    engine, estimator, java.util.Optional.of(owner));
            HardwareModel model = EngineeringModelConverter.toModel(revision.design());
            if (modelRegistry.find(model.key()).isEmpty()) {
                registerModel(submission, owner);
            } else if (!modelRegistry.find(model.key()).orElseThrow().equals(model)) {
                throw new EngineeringException("MODEL_MISMATCH", "Persisted design conflicts with the registered model");
            }
            ManufacturingDefinitionKey definitionKey = definitionKey(revision);
            ManufacturingDefinition expected = definitionFor(revision, submission);
            if (manufacturingCatalog.find(definitionKey).isEmpty()) {
                registerManufacturingDefinition(submission, owner);
            } else if (!manufacturingCatalog.find(definitionKey).orElseThrow().equals(expected)) {
                throw new EngineeringException("MANUFACTURING_DEFINITION_MISMATCH",
                        "Persisted design conflicts with the manufacturing definition");
            }
        }
    }

    private ManufacturingDefinitionKey definitionKey(EngineeringDesignRevision revision) {
        return new ManufacturingDefinitionKey(DEFINITION_PREFIX + revision.designId(), revision.revision());
    }

    private void requireDefinitionCapacity(EngineeringDesignRevision revision) {
        ManufacturingDefinitionKey key = definitionKey(revision);
        if (manufacturingCatalog.find(key).isPresent()) {
            throw new EngineeringException("DUPLICATE_MANUFACTURING_DEFINITION", "Manufacturing definition already exists");
        }
        if (manufacturingCatalog.definitions().size() >= dev.powerup.hardware.manufacturing.ManufacturingLimits.MAX_DEFINITIONS
                || manufacturingCatalog.definitions(key.definitionId()).size()
                >= dev.powerup.hardware.manufacturing.ManufacturingLimits.MAX_REVISIONS_PER_DEFINITION) {
            throw new EngineeringException("MANUFACTURING_CATALOG_FULL", "Manufacturing catalog capacity exceeded");
        }
    }

    private ManufacturingDefinition definitionFor(EngineeringDesignRevision revision, EngineeringSubmission submission) {
        var capability = revision.design().requiredCapabilities().stream().findFirst()
                .orElse(ManufacturingModels.PRECISION_ASSEMBLY);
        return new ManufacturingDefinition(
                definitionKey(revision),
                EngineeringModelConverter.toModel(revision.design()).key(), submission.costEstimate().resources(), capability,
                revision.design().technologyTier(), MANUFACTURING_DURATION_TICKS, ManufacturingOutputMetadataPolicy.OPTIONAL_CUSTOM_NAME,
                ManufacturingDefinitionOrigin.EXTERNAL, ManufacturingDefinitionValidationState.VALID);
    }

    private EngineeringDesignRevision validated(EngineeringSubmission submission, UUID requesterId) {
        Objects.requireNonNull(submission, "submission");
        Objects.requireNonNull(requesterId, "requesterId");
        EngineeringDesignRevision revision = submission.revision();
        if (revision.design().ownerId().isEmpty() || !revision.design().ownerId().orElseThrow().equals(requesterId)
                || submission.submitterId().isEmpty() || !submission.submitterId().orElseThrow().equals(requesterId)) {
            throw new EngineeringException("OWNER_MISMATCH", "Server requester does not own this engineering submission");
        }
        EngineeringConstraintProfile profile = profiles.require(revision.profileId());
        EngineeringValidationResult current = engine.validate(revision, profile);
        if (!current.registrationEligible() || !current.equals(submission.validation())) {
            throw new EngineeringException("INVALID_DESIGN", "Design is not eligible for registration: " + current.status());
        }
        EngineeringCostEstimate currentEstimate = estimator.estimate(revision, profile);
        if (!currentEstimate.equals(submission.costEstimate())) {
            throw new EngineeringException("STALE_COST_ESTIMATE", "Cost estimate does not match the current design");
        }
        return revision;
    }
}
