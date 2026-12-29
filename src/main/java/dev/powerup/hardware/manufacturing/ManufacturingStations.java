package dev.powerup.hardware.manufacturing;

import java.util.Objects;
import java.util.Set;

public final class ManufacturingStations {
    private ManufacturingStations() {
    }

    public static void validate(ManufacturingStation station) {
        Objects.requireNonNull(station, "station");
        ManufacturingSupport.identifier("stationId", station.id());
        Objects.requireNonNull(station.capabilities(), "capabilities");
        if (station.capabilities().isEmpty() || station.capabilities().size() > 64) {
            throw new IllegalArgumentException("Station capabilities are invalid");
        }
        station.capabilities().forEach(capability -> Objects.requireNonNull(capability, "capability"));
        if (station.technologyLevel() < 0 || station.technologyLevel() > ManufacturingLimits.MAX_TECHNOLOGY_LEVEL
                || station.maxConcurrentJobs() < 1 || station.maxConcurrentJobs() > ManufacturingLimits.MAX_JOBS) {
            throw new IllegalArgumentException("Station technology or capacity is invalid");
        }
        Objects.requireNonNull(station.resources(), "resources");
        Objects.requireNonNull(station.supportedEnergyUnits(), "supportedEnergyUnits");
    }

    public static ManufacturingStation inMemory(String id, Set<ManufacturingCapability> capabilities,
                                                int technologyLevel, int maxConcurrentJobs,
                                                ManufacturingResourceTransaction resources) {
        ManufacturingSupport.identifier("stationId", id);
        Objects.requireNonNull(capabilities, "capabilities");
        Objects.requireNonNull(resources, "resources");
        Set<ManufacturingCapability> immutableCapabilities = ManufacturingSupport.orderedSet(capabilities,
                java.util.Comparator.comparing(ManufacturingCapability::id));
        return new ManufacturingStation() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public Set<ManufacturingCapability> capabilities() {
                return immutableCapabilities;
            }

            @Override
            public int technologyLevel() {
                return technologyLevel;
            }

            @Override
            public int maxConcurrentJobs() {
                return maxConcurrentJobs;
            }

            @Override
            public ManufacturingResourceTransaction resources() {
                return resources;
            }
        };
    }
}
