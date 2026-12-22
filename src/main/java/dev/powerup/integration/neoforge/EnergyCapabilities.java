package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class EnergyCapabilities {
    private EnergyCapabilities() {
    }

    @SubscribeEvent
    public static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.Energy.BLOCK, EnergyBlocks.generatorBlockEntityType(),
                (generator, context) -> generator.energyCapability());
        event.registerBlockEntity(Capabilities.Energy.BLOCK, EnergyBlocks.cableBlockEntityType(),
                (cable, context) -> cable.energyCapability());
        event.registerBlockEntity(Capabilities.Energy.BLOCK, EnergyBlocks.batteryBlockEntityType(),
                (battery, context) -> battery.energyCapability());
        event.registerBlockEntity(Capabilities.Energy.BLOCK, AdvancedEnergyBlocks.solarPanelBlockEntityType(),
                (generator, context) -> generator.energyCapability());
        event.registerBlockEntity(Capabilities.Energy.BLOCK, AdvancedEnergyBlocks.windTurbineBlockEntityType(),
                (generator, context) -> generator.energyCapability());
        event.registerBlockEntity(Capabilities.Energy.BLOCK, AdvancedEnergyBlocks.hydroelectricBlockEntityType(),
                (generator, context) -> generator.energyCapability());
        event.registerBlockEntity(Capabilities.Energy.BLOCK, AdvancedEnergyBlocks.transformerBlockEntityType(),
                (transformer, context) -> transformer.energyCapability());
    }
}
