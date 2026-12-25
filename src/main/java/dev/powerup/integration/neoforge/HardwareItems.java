package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentInstanceCodec;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.HardwareModels;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class HardwareItems {
    public static final Identifier HARDWARE_COMPONENT_ID = Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID,
            "hardware_component");
    private static Item hardwareComponentItem;

    private HardwareItems() {
    }

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        if (event.getRegistryKey().equals(Registries.ITEM)) {
            Item item = new Item(new Item.Properties().setId(ResourceKey.create(Registries.ITEM,
                    HARDWARE_COMPONENT_ID)).stacksTo(1));
            hardwareComponentItem = item;
            event.register(Registries.ITEM, HARDWARE_COMPONENT_ID, () -> item);
        } else if (event.getRegistryKey().equals(Registries.DATA_COMPONENT_TYPE)) {
            event.register(Registries.DATA_COMPONENT_TYPE, HardwareComponents.INSTANCE_ID, () -> HardwareComponents.INSTANCE);
        }
    }

    public static Item hardwareComponentItem() {
        return Objects.requireNonNull(hardwareComponentItem, "Hardware component item is not registered");
    }

    public static ItemStack createStack(HardwareComponentInstance instance) {
        ItemStack stack = new ItemStack(hardwareComponentItem());
        stack.set(HardwareComponents.INSTANCE, HardwareComponentInstanceCodec.encodeBase64(instance));
        return stack;
    }

    public static ItemStack createDemonstrationStack() {
        return createStack(HardwareComponentInstance.create(HardwareModels.cpu()));
    }

    public static Optional<HardwareComponentInstance> readInstance(ItemStack stack) {
        return readInstance(stack, HardwareModelRegistry.withBuiltins());
    }

    public static Optional<HardwareComponentInstance> readInstance(ItemStack stack, HardwareModelRegistry registry) {
        if (stack == null || stack.isEmpty()) {
            return Optional.empty();
        }
        String encoded = stack.get(HardwareComponents.INSTANCE);
        if (encoded == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(HardwareComponentInstanceCodec.decodeBase64(encoded, registry));
        } catch (RuntimeException error) {
            return Optional.empty();
        }
    }
}
