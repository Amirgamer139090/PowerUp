package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.runtime.energy.RenewableGeneratorType;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class AdvancedEnergyBlocks {
    public static final String SOLAR_PANEL_NAME = "solar_panel";
    public static final String WIND_TURBINE_NAME = "wind_turbine";
    public static final String HYDROELECTRIC_NAME = "hydroelectric_generator";
    public static final String TRANSFORMER_NAME = "transformer";
    public static final Identifier SOLAR_PANEL_ID = id(SOLAR_PANEL_NAME);
    public static final Identifier WIND_TURBINE_ID = id(WIND_TURBINE_NAME);
    public static final Identifier HYDROELECTRIC_ID = id(HYDROELECTRIC_NAME);
    public static final Identifier TRANSFORMER_ID = id(TRANSFORMER_NAME);

    private static RenewableGeneratorBlock solarPanelBlock;
    private static RenewableGeneratorBlock windTurbineBlock;
    private static RenewableGeneratorBlock hydroelectricBlock;
    private static TransformerBlock transformerBlock;
    private static BlockItem solarPanelBlockItem;
    private static BlockItem windTurbineBlockItem;
    private static BlockItem hydroelectricBlockItem;
    private static BlockItem transformerBlockItem;
    private static BlockEntityType<RenewableGeneratorBlockEntity> solarPanelBlockEntityType;
    private static BlockEntityType<RenewableGeneratorBlockEntity> windTurbineBlockEntityType;
    private static BlockEntityType<RenewableGeneratorBlockEntity> hydroelectricBlockEntityType;
    private static BlockEntityType<TransformerBlockEntity> transformerBlockEntityType;

    private AdvancedEnergyBlocks() {
    }

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        if (event.getRegistryKey().equals(Registries.BLOCK)) {
            solarPanelBlock = new RenewableGeneratorBlock(properties(SOLAR_PANEL_ID), RenewableGeneratorType.SOLAR_PANEL);
            windTurbineBlock = new RenewableGeneratorBlock(properties(WIND_TURBINE_ID), RenewableGeneratorType.WIND_TURBINE);
            hydroelectricBlock = new RenewableGeneratorBlock(properties(HYDROELECTRIC_ID),
                    RenewableGeneratorType.HYDROELECTRIC);
            transformerBlock = new TransformerBlock(properties(TRANSFORMER_ID));
            event.register(Registries.BLOCK, SOLAR_PANEL_ID, () -> solarPanelBlock);
            event.register(Registries.BLOCK, WIND_TURBINE_ID, () -> windTurbineBlock);
            event.register(Registries.BLOCK, HYDROELECTRIC_ID, () -> hydroelectricBlock);
            event.register(Registries.BLOCK, TRANSFORMER_ID, () -> transformerBlock);
        } else if (event.getRegistryKey().equals(Registries.ITEM)) {
            solarPanelBlockItem = blockItem(solarPanelBlock(), SOLAR_PANEL_ID);
            windTurbineBlockItem = blockItem(windTurbineBlock(), WIND_TURBINE_ID);
            hydroelectricBlockItem = blockItem(hydroelectricBlock(), HYDROELECTRIC_ID);
            transformerBlockItem = blockItem(transformerBlock(), TRANSFORMER_ID);
            event.register(Registries.ITEM, SOLAR_PANEL_ID, () -> solarPanelBlockItem);
            event.register(Registries.ITEM, WIND_TURBINE_ID, () -> windTurbineBlockItem);
            event.register(Registries.ITEM, HYDROELECTRIC_ID, () -> hydroelectricBlockItem);
            event.register(Registries.ITEM, TRANSFORMER_ID, () -> transformerBlockItem);
        } else if (event.getRegistryKey().equals(Registries.BLOCK_ENTITY_TYPE)) {
            solarPanelBlockEntityType = new BlockEntityType<>(
                    (pos, state) -> new RenewableGeneratorBlockEntity(pos, state, RenewableGeneratorType.SOLAR_PANEL,
                            solarPanelBlockEntityType), Set.of(solarPanelBlock()));
            windTurbineBlockEntityType = new BlockEntityType<>(
                    (pos, state) -> new RenewableGeneratorBlockEntity(pos, state, RenewableGeneratorType.WIND_TURBINE,
                            windTurbineBlockEntityType), Set.of(windTurbineBlock()));
            hydroelectricBlockEntityType = new BlockEntityType<>(
                    (pos, state) -> new RenewableGeneratorBlockEntity(pos, state, RenewableGeneratorType.HYDROELECTRIC,
                            hydroelectricBlockEntityType), Set.of(hydroelectricBlock()));
            transformerBlockEntityType = new BlockEntityType<>(TransformerBlockEntity::new, Set.of(transformerBlock()));
            event.register(Registries.BLOCK_ENTITY_TYPE, SOLAR_PANEL_ID, () -> solarPanelBlockEntityType);
            event.register(Registries.BLOCK_ENTITY_TYPE, WIND_TURBINE_ID, () -> windTurbineBlockEntityType);
            event.register(Registries.BLOCK_ENTITY_TYPE, HYDROELECTRIC_ID, () -> hydroelectricBlockEntityType);
            event.register(Registries.BLOCK_ENTITY_TYPE, TRANSFORMER_ID, () -> transformerBlockEntityType);
        }
    }

    static RenewableGeneratorBlockEntity newGeneratorBlockEntity(RenewableGeneratorType type, BlockPos pos,
                                                                  BlockState state) {
        return switch (type) {
            case SOLAR_PANEL -> new RenewableGeneratorBlockEntity(pos, state, type, solarPanelBlockEntityType);
            case WIND_TURBINE -> new RenewableGeneratorBlockEntity(pos, state, type, windTurbineBlockEntityType);
            case HYDROELECTRIC -> new RenewableGeneratorBlockEntity(pos, state, type, hydroelectricBlockEntityType);
        };
    }

    public static RenewableGeneratorBlock solarPanelBlock() {
        return Objects.requireNonNull(solarPanelBlock, "Solar panel block is not registered");
    }

    public static RenewableGeneratorBlock windTurbineBlock() {
        return Objects.requireNonNull(windTurbineBlock, "Wind turbine block is not registered");
    }

    public static RenewableGeneratorBlock hydroelectricBlock() {
        return Objects.requireNonNull(hydroelectricBlock, "Hydroelectric generator block is not registered");
    }

    public static TransformerBlock transformerBlock() {
        return Objects.requireNonNull(transformerBlock, "Transformer block is not registered");
    }

    public static BlockItem solarPanelBlockItem() {
        return Objects.requireNonNull(solarPanelBlockItem, "Solar panel item is not registered");
    }

    public static BlockItem windTurbineBlockItem() {
        return Objects.requireNonNull(windTurbineBlockItem, "Wind turbine item is not registered");
    }

    public static BlockItem hydroelectricBlockItem() {
        return Objects.requireNonNull(hydroelectricBlockItem, "Hydroelectric generator item is not registered");
    }

    public static BlockItem transformerBlockItem() {
        return Objects.requireNonNull(transformerBlockItem, "Transformer item is not registered");
    }

    public static BlockEntityType<RenewableGeneratorBlockEntity> solarPanelBlockEntityType() {
        return Objects.requireNonNull(solarPanelBlockEntityType, "Solar panel block entity type is not registered");
    }

    public static BlockEntityType<RenewableGeneratorBlockEntity> windTurbineBlockEntityType() {
        return Objects.requireNonNull(windTurbineBlockEntityType, "Wind turbine block entity type is not registered");
    }

    public static BlockEntityType<RenewableGeneratorBlockEntity> hydroelectricBlockEntityType() {
        return Objects.requireNonNull(hydroelectricBlockEntityType,
                "Hydroelectric generator block entity type is not registered");
    }

    public static BlockEntityType<TransformerBlockEntity> transformerBlockEntityType() {
        return Objects.requireNonNull(transformerBlockEntityType, "Transformer block entity type is not registered");
    }

    private static Identifier id(String name) {
        return Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, name);
    }

    private static BlockBehaviour.Properties properties(Identifier id) {
        return BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK, id))
                .strength(3.5F).sound(SoundType.METAL);
    }

    private static BlockItem blockItem(Block block, Identifier id) {
        return new BlockItem(block, new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id)));
    }
}
