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
public final class NetworkBlocks {
    public static final String CABLE_NAME = "network_cable";
    public static final Identifier CABLE_ID = Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, CABLE_NAME);

    private static NetworkCableBlock cableBlock;
    private static BlockItem cableBlockItem;
    private static BlockEntityType<NetworkCableBlockEntity> cableBlockEntityType;

    private NetworkBlocks() {
    }

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        if (event.getRegistryKey().equals(Registries.BLOCK)) {
            cableBlock = new NetworkCableBlock(BlockBehaviour.Properties.of()
                    .setId(ResourceKey.create(Registries.BLOCK, CABLE_ID))
                    .strength(1.0F).sound(SoundType.STONE));
            event.register(Registries.BLOCK, CABLE_ID, () -> cableBlock);
        } else if (event.getRegistryKey().equals(Registries.ITEM)) {
            BlockItem item = new BlockItem(cableBlock(), new Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM, CABLE_ID)));
            cableBlockItem = item;
            event.register(Registries.ITEM, CABLE_ID, () -> item);
        } else if (event.getRegistryKey().equals(Registries.BLOCK_ENTITY_TYPE)) {
            BlockEntityType<NetworkCableBlockEntity> type = new BlockEntityType<>(NetworkCableBlockEntity::new,
                    Set.of(cableBlock()));
            cableBlockEntityType = type;
            event.register(Registries.BLOCK_ENTITY_TYPE, CABLE_ID, () -> type);
        }
    }

    public static NetworkCableBlock cableBlock() {
        return Objects.requireNonNull(cableBlock, "Network cable block is not registered");
    }

    public static BlockItem cableBlockItem() {
        return Objects.requireNonNull(cableBlockItem, "Network cable item is not registered");
    }

    public static BlockEntityType<NetworkCableBlockEntity> cableBlockEntityType() {
        return Objects.requireNonNull(cableBlockEntityType, "Network cable block entity type is not registered");
    }
}
