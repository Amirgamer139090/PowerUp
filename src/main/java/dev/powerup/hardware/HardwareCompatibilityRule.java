package dev.powerup.hardware;

public interface HardwareCompatibilityRule {
    String id();

    HardwareCompatibilityDimension dimension();

    HardwareCompatibilityRuleOutcome evaluate(HardwareCompatibilityRuleInput input);
}
