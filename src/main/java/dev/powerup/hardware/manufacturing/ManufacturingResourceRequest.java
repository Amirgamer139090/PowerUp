package dev.powerup.hardware.manufacturing;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public record ManufacturingResourceRequest(List<ManufacturingMaterial> materials,
                                            Optional<ManufacturingEnergy> energy) {
    private static final Comparator<ManufacturingMaterial> MATERIAL_ORDER = Comparator
            .comparing(ManufacturingMaterial::resourceId);

    public ManufacturingResourceRequest {
        Objects.requireNonNull(materials, "materials");
        Objects.requireNonNull(energy, "energy");
        if (materials.size() > ManufacturingLimits.MAX_MATERIALS) {
            throw new IllegalArgumentException("Too many manufacturing materials");
        }
        Set<String> identifiers = new HashSet<>();
        for (ManufacturingMaterial material : materials) {
            Objects.requireNonNull(material, "material");
            if (!identifiers.add(material.resourceId())) {
                throw new IllegalArgumentException("Duplicate manufacturing material");
            }
        }
        materials = ManufacturingSupport.sortedList(materials, MATERIAL_ORDER);
    }

    public static ManufacturingResourceRequest of(List<ManufacturingMaterial> materials,
                                                   Optional<ManufacturingEnergy> energy) {
        return new ManufacturingResourceRequest(materials, energy);
    }

    public static ManufacturingResourceRequest of(List<ManufacturingMaterial> materials) {
        return new ManufacturingResourceRequest(materials, Optional.empty());
    }
}
