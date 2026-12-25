package dev.powerup.hardware.engineering;

public interface EngineeringValidationRule {
    String id();

    EngineeringValidationDimension dimension();

    EngineeringRuleResult evaluate(EngineeringDesignRevision revision, EngineeringConstraintProfile profile);
}
