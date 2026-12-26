package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.runtime.machine.MachineKind;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class MachineCapabilities {
    private MachineCapabilities() {
    }

    @SubscribeEvent
    public static void registerCapabilities(RegisterCapabilitiesEvent event) {
        for (MachineKind kind : MachineKind.values()) {
            event.registerBlockEntity(Capabilities.Energy.BLOCK, MachineBlocks.blockEntityType(kind),
                    (machine, context) -> machine.energyCapability());
        }
    }
}
