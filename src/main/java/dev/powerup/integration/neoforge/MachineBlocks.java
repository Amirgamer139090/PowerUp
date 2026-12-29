package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.runtime.machine.MachineKind;
import java.util.EnumMap;
import java.util.Map;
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
public final class MachineBlocks {
    private static final Map<MachineKind, ProgrammableMachineBlock> BLOCKS = new EnumMap<>(MachineKind.class);
    private static final Map<MachineKind, BlockItem> ITEMS = new EnumMap<>(MachineKind.class);
    private static final Map<MachineKind, BlockEntityType<ProgrammableMachineBlockEntity>> TYPES =
            new EnumMap<>(MachineKind.class);

    private MachineBlocks() {
    }

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        if (event.getRegistryKey().equals(Registries.BLOCK)) {
            for (MachineKind kind : MachineKind.values()) {
                ProgrammableMachineBlock block = new ProgrammableMachineBlock(properties(kind), kind);
                BLOCKS.put(kind, block);
                event.register(Registries.BLOCK, id(kind), () -> block);
            }
        } else if (event.getRegistryKey().equals(Registries.ITEM)) {
            for (MachineKind kind : MachineKind.values()) {
                BlockItem item = new BlockItem(block(kind), new Item.Properties().setId(
                        ResourceKey.create(Registries.ITEM, id(kind))));
                ITEMS.put(kind, item);
                event.register(Registries.ITEM, id(kind), () -> item);
            }
        } else if (event.getRegistryKey().equals(Registries.BLOCK_ENTITY_TYPE)) {
            for (MachineKind kind : MachineKind.values()) {
                BlockEntityType<ProgrammableMachineBlockEntity> type = new BlockEntityType<>(
                        (pos, state) -> new ProgrammableMachineBlockEntity(pos, state, kind), Set.of(block(kind)));
                TYPES.put(kind, type);
                event.register(Registries.BLOCK_ENTITY_TYPE, id(kind), () -> type);
            }
        }
    }

    public static ProgrammableMachineBlock block(MachineKind kind) {
        return Objects.requireNonNull(BLOCKS.get(kind), "Machine block is not registered: " + kind);
    }

    public static BlockItem item(MachineKind kind) {
        return Objects.requireNonNull(ITEMS.get(kind), "Machine item is not registered: " + kind);
    }

    public static BlockEntityType<ProgrammableMachineBlockEntity> blockEntityType(MachineKind kind) {
        return Objects.requireNonNull(TYPES.get(kind), "Machine block entity type is not registered: " + kind);
    }

    public static Identifier id(MachineKind kind) {
        return Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, "programmable_" + kind.id());
    }

    private static BlockBehaviour.Properties properties(MachineKind kind) {
        return BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK, id(kind)))
                .strength(3.5F).sound(SoundType.METAL);
    }
}
