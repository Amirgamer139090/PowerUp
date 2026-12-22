package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.runtime.machine.MachineKind;
import dev.powerup.runtime.robot.RobotChassisDefinition;
import dev.powerup.runtime.robot.RobotModuleDefinition;
import dev.powerup.runtime.robot.RobotModuleRegistry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ItemLike;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class PowerUpCreativeTab {
    public static final Identifier TAB_ID = id("main");
    public static final ResourceKey<CreativeModeTab> TAB_KEY = ResourceKey.create(Registries.CREATIVE_MODE_TAB, TAB_ID);
    public static final String TITLE_KEY = "itemGroup.powerup";
    public static final Identifier ICON_ID = ComputerBlocks.COMPUTER_ID;

    private static final List<Entry> ENTRIES = createEntries();

    private PowerUpCreativeTab() {
    }

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        if (event.getRegistryKey().equals(Registries.CREATIVE_MODE_TAB)) {
            event.register(Registries.CREATIVE_MODE_TAB, TAB_ID, PowerUpCreativeTab::newTab);
        }
    }

    @SubscribeEvent
    public static void buildContents(BuildCreativeModeTabContentsEvent event) {
        if (TAB_KEY.equals(event.getTabKey())) {
            populate(event);
        }
    }

    static CreativeModeTab newTab() {
        return CreativeModeTab.builder()
                .title(Component.translatable(TITLE_KEY))
                .icon(() -> new ItemStack(ComputerBlocks.computerBlockItem()))
                .build();
    }

    static void populate(CreativeModeTab.Output output) {
        for (Entry entry : ENTRIES) {
            output.accept(entry.item().get());
        }
    }

    static List<Identifier> entryIds() {
        return ENTRIES.stream().map(Entry::id).toList();
    }

    private static List<Entry> createEntries() {
        List<Entry> entries = new ArrayList<>();
        entries.add(entry(ComputerBlocks.COMPUTER_ID, ComputerBlocks::computerBlockItem));
        entries.add(entry(EnergyBlocks.GENERATOR_ID, EnergyBlocks::generatorBlockItem));
        entries.add(entry(AdvancedEnergyBlocks.SOLAR_PANEL_ID, AdvancedEnergyBlocks::solarPanelBlockItem));
        entries.add(entry(AdvancedEnergyBlocks.WIND_TURBINE_ID, AdvancedEnergyBlocks::windTurbineBlockItem));
        entries.add(entry(AdvancedEnergyBlocks.HYDROELECTRIC_ID, AdvancedEnergyBlocks::hydroelectricBlockItem));
        entries.add(entry(EnergyBlocks.BATTERY_ID, EnergyBlocks::batteryBlockItem));
        entries.add(entry(EnergyBlocks.CABLE_ID, EnergyBlocks::cableBlockItem));
        entries.add(entry(AdvancedEnergyBlocks.TRANSFORMER_ID, AdvancedEnergyBlocks::transformerBlockItem));
        entries.add(entry(NetworkBlocks.CABLE_ID, NetworkBlocks::cableBlockItem));
        entries.add(entry(MachineBlocks.id(MachineKind.PROCESSOR), () -> MachineBlocks.item(MachineKind.PROCESSOR)));
        entries.add(entry(MachineBlocks.id(MachineKind.SORTER), () -> MachineBlocks.item(MachineKind.SORTER)));
        entries.add(entry(MachineBlocks.id(MachineKind.FABRICATOR), () -> MachineBlocks.item(MachineKind.FABRICATOR)));
        entries.add(entry(RobotBlocks.ASSEMBLY_STATION_ID, RobotBlocks::assemblyStationItem));
        entries.add(entry(RobotBlocks.ROBOT_ID, RobotBlocks::robotItem));

        RobotModuleRegistry registry = RobotModuleRegistry.withDefaults();
        registry.chassis().stream()
                .sorted(Comparator.comparingInt(RobotChassisDefinition::tier).thenComparing(RobotChassisDefinition::id))
                .forEach(chassis -> entries.add(entry(Identifier.parse(chassis.itemId()),
                        () -> RobotBlocks.componentItem(chassis.id()))));
        registry.modules().stream()
                .sorted(Comparator.comparing(RobotModuleDefinition::category)
                        .thenComparingInt(RobotModuleDefinition::tier)
                        .thenComparing(RobotModuleDefinition::id))
                .forEach(module -> entries.add(entry(Identifier.parse(module.itemId()),
                        () -> RobotBlocks.componentItem(module.id()))));

        Set<Identifier> uniqueIds = new HashSet<>();
        for (Entry entry : entries) {
            if (!uniqueIds.add(entry.id())) {
                throw new IllegalStateException("Duplicate Power Up! creative tab entry: " + entry.id());
            }
        }
        return List.copyOf(entries);
    }

    private static Entry entry(Identifier id, Supplier<? extends ItemLike> item) {
        return new Entry(id, item);
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, path);
    }

    private record Entry(Identifier id, Supplier<? extends ItemLike> item) {
    }
}
