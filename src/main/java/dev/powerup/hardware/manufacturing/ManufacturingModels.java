package dev.powerup.hardware.manufacturing;

import dev.powerup.hardware.HardwareModels;
import java.util.List;
import java.util.Optional;

public final class ManufacturingModels {
    public static final ManufacturingCapability PRECISION_ASSEMBLY = ManufacturingCapability.of("precision_assembly");

    private ManufacturingModels() {
    }

    public static List<ManufacturingDefinition> builtins() {
        ManufacturingDefinition cpu = new ManufacturingDefinition(
                ManufacturingDefinitionKey.of("PU-MFG-CPU-08C-35", 1), HardwareModels.cpu().key(),
                new ManufacturingResourceRequest(List.of(
                        ManufacturingMaterial.of("minecraft:iron_ingot", 4),
                        ManufacturingMaterial.of("minecraft:redstone", 2),
                        ManufacturingMaterial.of("minecraft:gold_ingot", 2)),
                        Optional.of(ManufacturingEnergy.of(500, ManufacturingEnergyUnit.RF))),
                PRECISION_ASSEMBLY, 1, 200, ManufacturingOutputMetadataPolicy.OPTIONAL_CUSTOM_NAME,
                ManufacturingDefinitionOrigin.BUILT_IN, ManufacturingDefinitionValidationState.VALID);
        ManufacturingDefinition ram = new ManufacturingDefinition(
                ManufacturingDefinitionKey.of("PU-MFG-DDR5-16GB-5600", 1), HardwareModels.ram().key(),
                new ManufacturingResourceRequest(List.of(
                        ManufacturingMaterial.of("minecraft:iron_ingot", 2),
                        ManufacturingMaterial.of("minecraft:redstone", 4),
                        ManufacturingMaterial.of("minecraft:gold_ingot", 4)),
                        Optional.of(ManufacturingEnergy.of(200, ManufacturingEnergyUnit.RF))),
                PRECISION_ASSEMBLY, 1, 120, ManufacturingOutputMetadataPolicy.OPTIONAL_CUSTOM_NAME,
                ManufacturingDefinitionOrigin.BUILT_IN, ManufacturingDefinitionValidationState.VALID);
        return List.of(cpu, ram);
    }
}
