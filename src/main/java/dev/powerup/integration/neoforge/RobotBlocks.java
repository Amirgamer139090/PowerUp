package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.runtime.robot.RobotChassisDefinition;
import dev.powerup.runtime.robot.RobotModuleDefinition;
import dev.powerup.runtime.robot.RobotModuleRegistry;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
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
public final class RobotBlocks {
    public static final Identifier ASSEMBLY_STATION_ID = Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID,
            "robot_assembly_station");
    public static final Identifier ROBOT_ID = Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, "robot");

    private static final Map<String, Item> COMPONENT_ITEMS = new TreeMap<>();
    private static RobotAssemblyStationBlock assemblyStationBlock;
    private static RobotBlock robotBlock;
    private static BlockItem assemblyStationItem;
    private static RobotItem robotItem;
    private static BlockEntityType<RobotAssemblyStationBlockEntity> assemblyStationBlockEntityType;
    private static BlockEntityType<RobotBlockEntity> robotBlockEntityType;

    private RobotBlocks() {
    }

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        if (event.getRegistryKey().equals(Registries.BLOCK)) {
            assemblyStationBlock = new RobotAssemblyStationBlock(properties(ASSEMBLY_STATION_ID));
            robotBlock = new RobotBlock(properties(ROBOT_ID));
            event.register(Registries.BLOCK, ASSEMBLY_STATION_ID, () -> assemblyStationBlock);
            event.register(Registries.BLOCK, ROBOT_ID, () -> robotBlock);
        } else if (event.getRegistryKey().equals(Registries.ITEM)) {
            assemblyStationItem = new BlockItem(assemblyStationBlock(), new Item.Properties().setId(
                    ResourceKey.create(Registries.ITEM, ASSEMBLY_STATION_ID)));
            robotItem = new RobotItem(robotBlock(), new Item.Properties().setId(
                    ResourceKey.create(Registries.ITEM, ROBOT_ID)).stacksTo(1));
            event.register(Registries.ITEM, ASSEMBLY_STATION_ID, () -> assemblyStationItem);
            event.register(Registries.ITEM, ROBOT_ID, () -> robotItem);
            RobotModuleRegistry registry = RobotModuleRegistry.withDefaults();
            for (RobotChassisDefinition chassis : registry.chassis()) {
                registerComponent(event, chassis.id(), chassis.itemId());
            }
            for (RobotModuleDefinition module : registry.modules()) {
                registerComponent(event, module.id(), module.itemId());
            }
        } else if (event.getRegistryKey().equals(Registries.BLOCK_ENTITY_TYPE)) {
            assemblyStationBlockEntityType = new BlockEntityType<>(RobotAssemblyStationBlockEntity::new,
                    Set.of(assemblyStationBlock()));
            robotBlockEntityType = new BlockEntityType<>(RobotBlockEntity::new, Set.of(robotBlock()));
            event.register(Registries.BLOCK_ENTITY_TYPE, ASSEMBLY_STATION_ID, () -> assemblyStationBlockEntityType);
            event.register(Registries.BLOCK_ENTITY_TYPE, ROBOT_ID, () -> robotBlockEntityType);
        } else if (event.getRegistryKey().equals(Registries.DATA_COMPONENT_TYPE)) {
            event.register(Registries.DATA_COMPONENT_TYPE, RobotComponents.HARDWARE_ID, () -> RobotComponents.HARDWARE);
            event.register(Registries.DATA_COMPONENT_TYPE, RobotComponents.PROGRAM_ID, () -> RobotComponents.PROGRAM);
            event.register(Registries.DATA_COMPONENT_TYPE, RobotComponents.OWNER_ID, () -> RobotComponents.OWNER);
            event.register(Registries.DATA_COMPONENT_TYPE, RobotComponents.DIRECTION_ID, () -> RobotComponents.DIRECTION);
        }
    }

    public static RobotAssemblyStationBlock assemblyStationBlock() {
        return Objects.requireNonNull(assemblyStationBlock, "Robot assembly station is not registered");
    }

    public static RobotBlock robotBlock() {
        return Objects.requireNonNull(robotBlock, "Robot block is not registered");
    }

    public static BlockItem assemblyStationItem() {
        return Objects.requireNonNull(assemblyStationItem, "Robot assembly station item is not registered");
    }

    public static RobotItem robotItem() {
        return Objects.requireNonNull(robotItem, "Robot item is not registered");
    }

    public static BlockEntityType<RobotAssemblyStationBlockEntity> assemblyStationBlockEntityType() {
        return Objects.requireNonNull(assemblyStationBlockEntityType, "Robot assembly station type is not registered");
    }

    public static BlockEntityType<RobotBlockEntity> robotBlockEntityType() {
        return Objects.requireNonNull(robotBlockEntityType, "Robot block entity type is not registered");
    }

    public static Item componentItem(String moduleId) {
        return Objects.requireNonNull(COMPONENT_ITEMS.get(moduleId), "Robot component is not registered: " + moduleId);
    }

    private static void registerComponent(RegisterEvent event, String moduleId, String itemId) {
        Identifier identifier = Identifier.parse(itemId);
        Item item = new Item(new Item.Properties().setId(ResourceKey.create(Registries.ITEM, identifier)));
        COMPONENT_ITEMS.put(moduleId, item);
        event.register(Registries.ITEM, identifier, () -> item);
    }

    private static BlockBehaviour.Properties properties(Identifier id) {
        return BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK, id))
                .strength(3.5F).sound(SoundType.METAL);
    }
}
