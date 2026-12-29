package dev.powerup.hardware.engineering;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class EngineeringValidationEngine {
    private final List<EngineeringValidationRule> rules;

    public EngineeringValidationEngine() {
        this(EngineeringRules.standard());
    }

    public EngineeringValidationEngine(List<EngineeringValidationRule> rules) {
        Objects.requireNonNull(rules, "rules");
        if (rules.isEmpty() || rules.size() > EngineeringLimits.MAX_RULES) {
            throw new IllegalArgumentException("Engineering rule count is outside its bounds");
        }
        Set<String> identifiers = new HashSet<>();
        for (EngineeringValidationRule rule : rules) {
            Objects.requireNonNull(rule, "rule");
            if (!identifiers.add(rule.id())) {
                throw new IllegalArgumentException("Duplicate engineering validation rule");
            }
            Objects.requireNonNull(rule.dimension(), "ruleDimension");
        }
        this.rules = List.copyOf(rules);
    }

    public EngineeringValidationResult validate(EngineeringDesignRevision revision,
                                                EngineeringConstraintProfile profile) {
        Objects.requireNonNull(revision, "revision");
        Objects.requireNonNull(profile, "profile");
        if (!revision.profileId().equals(profile.profileId())) {
            throw new EngineeringException("PROFILE_MISMATCH", "Design revision and constraint profile do not match");
        }
        EnumMap<EngineeringValidationDimension, EngineeringValidationStatus> dimensions =
                new EnumMap<>(EngineeringValidationDimension.class);
        for (EngineeringValidationDimension dimension : EngineeringValidationDimension.values()) {
            dimensions.put(dimension, EngineeringValidationStatus.COMPATIBLE);
        }
        List<EngineeringDiagnostic> diagnostics = new ArrayList<>();
        for (EngineeringValidationRule rule : rules) {
            EngineeringRuleResult result;
            try {
                result = rule.evaluate(revision, profile);
            } catch (RuntimeException error) {
                result = new EngineeringRuleResult(EngineeringValidationStatus.INCOMPATIBLE, List.of(
                        EngineeringDiagnostic.of("RULE_EVALUATION_FAILED", rule.dimension(),
                                EngineeringValidationSeverity.ERROR, "Engineering rule could not be evaluated: " + rule.id())));
            }
            if (result == null) {
                throw new EngineeringException("RULE_EVALUATION_FAILED", "Engineering rule returned no result: " + rule.id());
            }
            dimensions.merge(rule.dimension(), result.status(), EngineeringValidationEngine::worst);
            for (EngineeringDiagnostic diagnostic : result.diagnostics()) {
                if (diagnostic.dimension() != rule.dimension()) {
                    throw new EngineeringException("RULE_DIMENSION_MISMATCH",
                            "Engineering rule returned a diagnostic for another dimension");
                }
                diagnostics.add(diagnostic);
            }
            if (diagnostics.size() > EngineeringLimits.MAX_DIAGNOSTICS) {
                throw new EngineeringException("TOO_MANY_DIAGNOSTICS", "Engineering validation diagnostic limit exceeded");
            }
        }
        EngineeringValidationStatus overall = dimensions.values().stream()
                .reduce(EngineeringValidationStatus.COMPATIBLE, EngineeringValidationEngine::worst);
        return new EngineeringValidationResult(revision.key(), profile.profileId(), overall, dimensions, diagnostics);
    }

    public List<EngineeringValidationRule> rules() {
        return rules;
    }

    private static EngineeringValidationStatus worst(EngineeringValidationStatus left,
                                                     EngineeringValidationStatus right) {
        return left.rank() >= right.rank() ? left : right;
    }
}
