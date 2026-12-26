package dev.powerup.hardware.manufacturing;

import java.util.List;
import java.util.Objects;

public record ManufacturingResourceLedgerSnapshot(List<ManufacturingMaterial> materials,
                                                   List<ManufacturingEnergy> energy) {
    public ManufacturingResourceLedgerSnapshot {
        Objects.requireNonNull(materials, "materials");
        Objects.requireNonNull(energy, "energy");
        if (materials.size() > ManufacturingLimits.MAX_RESOURCE_ENTRIES
                || energy.size() > ManufacturingEnergyUnit.values().length) {
            throw new IllegalArgumentException("Manufacturing resource snapshot exceeds its bounds");
        }
        java.util.Set<String> materialIds = new java.util.HashSet<>();
        for (ManufacturingMaterial material : materials) {
            Objects.requireNonNull(material, "material");
            if (!materialIds.add(material.resourceId())) {
                throw new IllegalArgumentException("Duplicate material in resource snapshot");
            }
        }
        java.util.Set<ManufacturingEnergyUnit> energyUnits = new java.util.HashSet<>();
        for (ManufacturingEnergy amount : energy) {
            Objects.requireNonNull(amount, "energy");
            if (!energyUnits.add(amount.unit())) {
                throw new IllegalArgumentException("Duplicate energy unit in resource snapshot");
            }
        }
        materials = ManufacturingSupport.sortedList(materials,
                java.util.Comparator.comparing(ManufacturingMaterial::resourceId));
        energy = ManufacturingSupport.sortedList(energy,
                java.util.Comparator.comparing(value -> value.unit().name()));
    }
}
