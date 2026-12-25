package dev.powerup.hardware.engineering;

import dev.powerup.hardware.HardwareMemoryPerformance;
import dev.powerup.hardware.HardwareProcessingPerformance;
import dev.powerup.hardware.HardwareStoragePerformance;
import dev.powerup.hardware.manufacturing.ManufacturingEnergy;
import dev.powerup.hardware.manufacturing.ManufacturingEnergyUnit;
import dev.powerup.hardware.manufacturing.ManufacturingMaterial;
import dev.powerup.hardware.manufacturing.ManufacturingResourceRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

public final class EngineeringCostEstimator {
    private static final BigDecimal BYTES_PER_GIB = BigDecimal.valueOf(1024L * 1024L * 1024L);
    private static final BigDecimal RF_PER_WATT = BigDecimal.valueOf(1000L);

    public EngineeringCostEstimate estimate(EngineeringDesignRevision revision,
                                            EngineeringConstraintProfile profile) {
        Objects.requireNonNull(revision, "revision");
        Objects.requireNonNull(profile, "profile");
        if (!revision.profileId().equals(profile.profileId())) {
            throw new EngineeringException("PROFILE_MISMATCH", "Design revision and constraint profile do not match");
        }
        EngineeringDesign design = revision.design();
        TreeMap<String, BigDecimal> materials = new TreeMap<>();
        materials.put("minecraft:iron_ingot", BigDecimal.ONE);
        BigDecimal energy = BigDecimal.ZERO;
        switch (design.category()) {
            case PROCESSING -> {
                HardwareProcessingPerformance processing = (HardwareProcessingPerformance) design.performance();
                materials.merge("minecraft:gold_ingot", BigDecimal.valueOf(Math.max(1, processing.cores() / 4)), BigDecimal::add);
                energy = decimal(processing.baseClockMegahertz()).multiply(BigDecimal.valueOf(processing.cores()))
                        .multiply(BigDecimal.valueOf(0.01));
            }
            case MEMORY -> {
                HardwareMemoryPerformance memory = (HardwareMemoryPerformance) design.performance();
                materials.merge("minecraft:redstone", divideCeiling(BigDecimal.valueOf(memory.capacityBytes()), BYTES_PER_GIB), BigDecimal::add);
                energy = BigDecimal.valueOf(memory.frequencyMegaTransfersPerSecond()).multiply(BigDecimal.valueOf(0.02));
            }
            case STORAGE -> {
                HardwareStoragePerformance storage = (HardwareStoragePerformance) design.performance();
                materials.merge("minecraft:iron_ingot", divideCeiling(BigDecimal.valueOf(storage.capacityBytes()), BYTES_PER_GIB), BigDecimal::add);
                energy = BigDecimal.valueOf(storage.sequentialReadMegabytesPerSecond())
                        .add(BigDecimal.valueOf(storage.sequentialWriteMegabytesPerSecond())).multiply(BigDecimal.valueOf(0.5));
            }
            default -> materials.merge("minecraft:redstone", BigDecimal.ONE, BigDecimal::add);
        }
        energy = energy.add(decimal(design.electrical().powerConsumptionWatts()).multiply(RF_PER_WATT));
        energy = energy.max(BigDecimal.ONE).setScale(0, RoundingMode.CEILING);
        EngineeringQuantity maximumEnergy = requiredLimit(profile, EngineeringLimitKey.MAX_COST_ENERGY_RF);
        if (energy.compareTo(maximumEnergy.value()) > 0) {
            throw new EngineeringException("COST_ENERGY_LIMIT_EXCEEDED", "Estimated energy exceeds the profile limit");
        }
        for (var entry : materials.entrySet()) {
            BigDecimal quantity = entry.getValue().setScale(0, RoundingMode.CEILING);
            EngineeringQuantity maximum = requiredLimit(profile, EngineeringLimitKey.MAX_COST_MATERIAL_QUANTITY);
            if (quantity.compareTo(maximum.value()) > 0 || quantity.longValueExact() > dev.powerup.hardware.manufacturing.ManufacturingLimits.MAX_QUANTITY) {
                throw new EngineeringException("COST_MATERIAL_LIMIT_EXCEEDED", "Estimated material quantity exceeds its bound");
            }
        }
        List<ManufacturingMaterial> requestMaterials = new ArrayList<>();
        materials.forEach((id, quantity) -> requestMaterials.add(ManufacturingMaterial.of(id,
                quantity.setScale(0, RoundingMode.CEILING).longValueExact())));
        ManufacturingResourceRequest request = new ManufacturingResourceRequest(requestMaterials,
                Optional.of(ManufacturingEnergy.of(energy.longValueExact(), ManufacturingEnergyUnit.RF)));
        return new EngineeringCostEstimate(revision.key(), profile.profileId(), request);
    }

    private static EngineeringQuantity requiredLimit(EngineeringConstraintProfile profile, EngineeringLimitKey key) {
        EngineeringQuantity value = profile.limits().get(key);
        if (value == null) {
            throw new EngineeringException("PROFILE_LIMIT_MISSING", "Missing profile limit: " + key);
        }
        return value;
    }

    private static BigDecimal divideCeiling(BigDecimal dividend, BigDecimal divisor) {
        return dividend.divide(divisor, 0, RoundingMode.CEILING);
    }

    private static BigDecimal decimal(double value) {
        return EngineeringSupport.decimal(value);
    }
}
