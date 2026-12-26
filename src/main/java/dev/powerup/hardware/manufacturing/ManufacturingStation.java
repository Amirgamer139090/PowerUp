package dev.powerup.hardware.manufacturing;

import java.util.Set;

public interface ManufacturingStation {
    String id();

    Set<ManufacturingCapability> capabilities();

    int technologyLevel();

    int maxConcurrentJobs();

    ManufacturingResourceTransaction resources();

    default Set<ManufacturingEnergyUnit> supportedEnergyUnits() {
        return resources().supportedEnergyUnits();
    }

    default long availableEnergy(ManufacturingEnergyUnit unit) {
        return resources().balance(unit);
    }

    default boolean supports(ManufacturingDefinition definition) {
        return capabilities().contains(definition.requiredCapability())
                && technologyLevel() >= definition.technologyLevel()
                && maxConcurrentJobs() > 0
                && (definition.resources().energy().isEmpty()
                || supportedEnergyUnits().contains(definition.resources().energy().orElseThrow().unit()));
    }

    default void onJobQueued(ManufacturingJob job) {
    }

    default void onJobStarted(ManufacturingJob job) {
    }

    default void onJobCompleted(ManufacturingJob job) {
    }

    default void onJobFailed(ManufacturingJob job) {
    }

    default void onJobCancelled(ManufacturingJob job) {
    }
}
