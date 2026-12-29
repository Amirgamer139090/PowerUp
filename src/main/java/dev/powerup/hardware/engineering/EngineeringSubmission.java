package dev.powerup.hardware.engineering;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record EngineeringSubmission(EngineeringDesignRevision revision, EngineeringValidationResult validation,
                                    EngineeringCostEstimate costEstimate, Optional<UUID> submitterId) {
    public EngineeringSubmission {
        Objects.requireNonNull(revision, "revision");
        Objects.requireNonNull(validation, "validation");
        Objects.requireNonNull(costEstimate, "costEstimate");
        Objects.requireNonNull(submitterId, "submitterId");
        if (!validation.designKey().equals(revision.key()) || !costEstimate.designKey().equals(revision.key())
                || !validation.profileId().equals(revision.profileId()) || !costEstimate.profileId().equals(revision.profileId())) {
            throw new IllegalArgumentException("Engineering submission identities do not match");
        }
    }

    public static EngineeringSubmission create(EngineeringDesignRevision revision,
                                               EngineeringConstraintProfile profile,
                                               EngineeringValidationEngine engine,
                                               EngineeringCostEstimator estimator,
                                               Optional<UUID> submitterId) {
        Objects.requireNonNull(revision, "revision");
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(engine, "engine");
        Objects.requireNonNull(estimator, "estimator");
        Objects.requireNonNull(submitterId, "submitterId");
        EngineeringValidationResult validation = engine.validate(revision, profile);
        EngineeringCostEstimate estimate = estimator.estimate(revision, profile);
        return new EngineeringSubmission(revision, validation, estimate, submitterId);
    }
}
