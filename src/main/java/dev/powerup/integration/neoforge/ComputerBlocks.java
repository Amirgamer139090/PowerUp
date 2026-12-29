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
public final class ComputerBlocks {
    public static final String COMPUTER_NAME = "computer";
    public static final Identifier COMPUTER_ID = Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, COMPUTER_NAME);
    private static ComputerBlock computerBlock;
    private static BlockItem computerBlockItem;
    private static BlockEntityType<ComputerBlockEntity> computerBlockEntityType;

    private ComputerBlocks() {
    }

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        if (event.getRegistryKey().equals(Registries.BLOCK)) {
            ComputerBlock block = new ComputerBlock(BlockBehaviour.Properties.of()
                    .setId(ResourceKey.create(Registries.BLOCK, COMPUTER_ID))
                    .strength(3.5F).sound(SoundType.METAL));
            computerBlock = block;
            event.register(Registries.BLOCK, COMPUTER_ID, () -> block);
        } else if (event.getRegistryKey().equals(Registries.ITEM)) {
            BlockItem item = new BlockItem(computerBlock(), new Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM, COMPUTER_ID)));
            computerBlockItem = item;
            event.register(Registries.ITEM, COMPUTER_ID, () -> item);
        } else if (event.getRegistryKey().equals(Registries.BLOCK_ENTITY_TYPE)) {
            BlockEntityType<ComputerBlockEntity> type = new BlockEntityType<>(ComputerBlockEntity::new,
                    Set.of(computerBlock()));
            computerBlockEntityType = type;
            event.register(Registries.BLOCK_ENTITY_TYPE, COMPUTER_ID, () -> type);
        }
    }

    public static ComputerBlock computerBlock() {
        return Objects.requireNonNull(computerBlock, "Computer block is not registered");
    }

    public static BlockItem computerBlockItem() {
        return Objects.requireNonNull(computerBlockItem, "Computer block item is not registered");
    }

    public static BlockEntityType<ComputerBlockEntity> computerBlockEntityType() {
        return Objects.requireNonNull(computerBlockEntityType, "Computer block entity type is not registered");
    }
}
