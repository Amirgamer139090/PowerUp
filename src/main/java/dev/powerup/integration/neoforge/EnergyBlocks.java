package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class EnergyBlocks {
    public static final String GENERATOR_NAME = "coal_generator";
    public static final String CABLE_NAME = "energy_cable";
    public static final String BATTERY_NAME = "battery";
    public static final Identifier GENERATOR_ID = Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, GENERATOR_NAME);
    public static final Identifier CABLE_ID = Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, CABLE_NAME);
    public static final Identifier BATTERY_ID = Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, BATTERY_NAME);

    private static CoalGeneratorBlock generatorBlock;
    private static BlockItem generatorBlockItem;
    private static BlockEntityType<CoalGeneratorBlockEntity> generatorBlockEntityType;
    private static EnergyCableBlock cableBlock;
    private static BlockItem cableBlockItem;
    private static BlockEntityType<EnergyCableBlockEntity> cableBlockEntityType;
    private static BatteryBlock batteryBlock;
    private static BlockItem batteryBlockItem;
    private static BlockEntityType<BatteryBlockEntity> batteryBlockEntityType;

    private EnergyBlocks() {
    }

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        if (event.getRegistryKey().equals(Registries.BLOCK)) {
            generatorBlock = new CoalGeneratorBlock(
                    BlockBehaviour.Properties.of()
                            .setId(ResourceKey.create(Registries.BLOCK, GENERATOR_ID))
                            .strength(3.5F).sound(SoundType.METAL));
            cableBlock = new EnergyCableBlock(
                    BlockBehaviour.Properties.of()
                            .setId(ResourceKey.create(Registries.BLOCK, CABLE_ID))
                            .strength(1.0F).sound(SoundType.STONE));
            batteryBlock = new BatteryBlock(
                    BlockBehaviour.Properties.of()
                            .setId(ResourceKey.create(Registries.BLOCK, BATTERY_ID))
                            .strength(3.5F).sound(SoundType.METAL));
            event.register(Registries.BLOCK, GENERATOR_ID, () -> generatorBlock);
            event.register(Registries.BLOCK, CABLE_ID, () -> cableBlock);
            event.register(Registries.BLOCK, BATTERY_ID, () -> batteryBlock);
        } else if (event.getRegistryKey().equals(Registries.ITEM)) {
            generatorBlockItem = new BlockItem(generatorBlock(), new Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM, GENERATOR_ID)));
            cableBlockItem = new BlockItem(cableBlock(), new Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM, CABLE_ID)));
            batteryBlockItem = new BlockItem(batteryBlock(), new Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM, BATTERY_ID)));
            event.register(Registries.ITEM, GENERATOR_ID, () -> generatorBlockItem);
            event.register(Registries.ITEM, CABLE_ID, () -> cableBlockItem);
            event.register(Registries.ITEM, BATTERY_ID, () -> batteryBlockItem);
        } else if (event.getRegistryKey().equals(Registries.BLOCK_ENTITY_TYPE)) {
            generatorBlockEntityType = new BlockEntityType<>(CoalGeneratorBlockEntity::new,
                    Set.of(generatorBlock()));
            cableBlockEntityType = new BlockEntityType<>(EnergyCableBlockEntity::new,
                    Set.of(cableBlock()));
            batteryBlockEntityType = new BlockEntityType<>(BatteryBlockEntity::new,
                    Set.of(batteryBlock()));
            event.register(Registries.BLOCK_ENTITY_TYPE, GENERATOR_ID, () -> generatorBlockEntityType);
            event.register(Registries.BLOCK_ENTITY_TYPE, CABLE_ID, () -> cableBlockEntityType);
            event.register(Registries.BLOCK_ENTITY_TYPE, BATTERY_ID, () -> batteryBlockEntityType);
        }
    }

    public static CoalGeneratorBlock generatorBlock() {
        return Objects.requireNonNull(generatorBlock, "Generator block is not registered");
    }

    public static BlockItem generatorBlockItem() {
        return Objects.requireNonNull(generatorBlockItem, "Generator block item is not registered");
    }

    public static BlockEntityType<CoalGeneratorBlockEntity> generatorBlockEntityType() {
        return Objects.requireNonNull(generatorBlockEntityType, "Generator block entity type is not registered");
    }

    public static EnergyCableBlock cableBlock() {
        return Objects.requireNonNull(cableBlock, "Cable block is not registered");
    }

    public static BlockItem cableBlockItem() {
        return Objects.requireNonNull(cableBlockItem, "Cable block item is not registered");
    }

    public static BlockEntityType<EnergyCableBlockEntity> cableBlockEntityType() {
        return Objects.requireNonNull(cableBlockEntityType, "Cable block entity type is not registered");
    }

    public static BatteryBlock batteryBlock() {
        return Objects.requireNonNull(batteryBlock, "Battery block is not registered");
    }

    public static BlockItem batteryBlockItem() {
        return Objects.requireNonNull(batteryBlockItem, "Battery block item is not registered");
    }

    public static BlockEntityType<BatteryBlockEntity> batteryBlockEntityType() {
        return Objects.requireNonNull(batteryBlockEntityType, "Battery block entity type is not registered");
    }
}
