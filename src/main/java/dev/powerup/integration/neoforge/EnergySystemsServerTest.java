package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Server-side integration checks for the renewable energy generators. Runs only
 * when the POWERUP_ENERGY_IT environment variable names a result file, writes
 * one line per check plus a final ENERGY_IT_RESULT line, and then stops the
 * server. The checks exercise the real NeoForge world: solar day/night
 * production, wind production, and hydroelectric detection of both source and
 * flowing water.
 */
@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class EnergySystemsServerTest {
    private static String resultPath;
    private static int ticks;
    private static MinecraftServer server;
    private static ServerLevel level;
    private static BlockPos base;
    private static List<String> lines;
    private static boolean passed = true;

    private static RenewableGeneratorBlockEntity solar;
    private static RenewableGeneratorBlockEntity wind;
    private static RenewableGeneratorBlockEntity hydroSource;
    private static RenewableGeneratorBlockEntity hydroFlowing;
    private static BlockPos hydroFlowPos;
    private static BlockPos hydroSourcePos;
    private static long solarBeforeNight;
    private static long windBeforeNight;
    private static long hydroFlowBeforeNight;

    private static CoalGeneratorBlockEntity transformerGenerator;
    private static TransformerBlockEntity transformer;
    private static BatteryBlockEntity transformerBattery;

    private EnergySystemsServerTest() {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        resultPath = System.getenv("POWERUP_ENERGY_IT");
        if (resultPath == null || resultPath.isBlank()) {
            return;
        }
        server = event.getServer();
        level = server.overworld();
        base = new BlockPos(8, level.getMaxY() - 20, 8);
        clearArea();
        ChunkPos chunk = new ChunkPos(base);
        level.setChunkForced(chunk.x, chunk.z, true);
        level.setDayTime(6_000);
        lines = new ArrayList<>();
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (resultPath == null) {
            return;
        }
        ticks++;
        if (ticks <= 60) {
            ChunkPos chunk = new ChunkPos(base);
            level.setChunkForced(chunk.x, chunk.z, true);
        }
        if (ticks == 10) {
            setup();
        }
        if (ticks == 60) {
            daytimeChecks();
            solarBeforeNight = solar.energyStored();
            windBeforeNight = wind.energyStored();
            hydroFlowBeforeNight = hydroFlowing.energyStored();
            level.setDayTime(13_000);
        } else if (ticks == 120) {
            nightChecks();
            finish(event);
        }
    }

    private static void finish(ServerTickEvent.Post event) {
        lines.add(passed ? "PASS energy systems integration checks" : "FAIL energy systems integration checks");
        lines.add("ENERGY_IT_RESULT=" + (passed ? "PASS" : "FAIL"));
        try {
            Files.writeString(Path.of(resultPath), String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
        } catch (IOException error) {
            PowerUpMod.LOGGER.error("Energy systems integration result could not be written", error);
        }
        event.getServer().halt(false);
    }

    private static void clearArea() {
        for (int dx = -8; dx <= 16; dx++) {
            for (int dy = -2; dy <= 8; dy++) {
                for (int dz = -4; dz <= 4; dz++) {
                    level.setBlock(base.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
    }

    private static void setup() {
        BlockPos solarPos = base.above(2);
        BlockPos windPos = base.above(2).east(4);
        hydroSourcePos = base.above(2).east(8);
        hydroFlowPos = base.above(2).east(12);
        level.setBlock(solarPos, AdvancedEnergyBlocks.solarPanelBlock().defaultBlockState(), 3);
        level.setBlock(windPos, AdvancedEnergyBlocks.windTurbineBlock().defaultBlockState(), 3);
        level.setBlock(hydroSourcePos, AdvancedEnergyBlocks.hydroelectricBlock().defaultBlockState(), 3);
        level.setBlock(hydroFlowPos, AdvancedEnergyBlocks.hydroelectricBlock().defaultBlockState(), 3);
        placeConfinedSource(hydroSourcePos.east());
        setupFlowingWater(hydroFlowPos);
        setupTransformerRow();
        solar = blockEntity(solarPos);
        wind = blockEntity(windPos);
        hydroSource = blockEntity(hydroSourcePos);
        hydroFlowing = blockEntity(hydroFlowPos);
        if (solar == null || wind == null || hydroSource == null || hydroFlowing == null) {
            lines.add("FAIL could not place renewable generator blocks");
            passed = false;
        }
    }

    private static void placeConfinedSource(BlockPos pos) {
        level.setBlock(pos, Blocks.WATER.defaultBlockState(), 3);
        for (Direction direction : Direction.values()) {
            BlockPos neighbor = pos.relative(direction);
            if (level.getBlockState(neighbor).isAir()) {
                level.setBlock(neighbor, Blocks.STONE.defaultBlockState(), 3);
            }
        }
    }

    /**
     * Builds a source block whose water flows into one confined neighbour cell.
     * Vanilla removes isolated flowing water on its next fluid tick, so the
     * flowing water must be sustained by an adjacent source; the hydro block
     * sits next to the flowing cell and observes it.
     */
    private static void setupFlowingWater(BlockPos hydroPos) {
        BlockPos source = hydroPos.east(2);
        BlockPos flow = hydroPos.east();
        level.setBlock(source.east(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(source.north(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(source.south(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(source.above(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(source.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(flow.north(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(flow.south(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(flow.above(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(flow.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(source, Blocks.WATER.defaultBlockState(), 3);
    }

    private static void setupTransformerRow() {
        BlockPos generatorPos = base.above(2).west(2);
        BlockPos cableAPos = generatorPos.west();
        BlockPos transformerPos = cableAPos.west();
        BlockPos cableBPos = transformerPos.west();
        BlockPos batteryPos = cableBPos.west();
        level.setBlock(generatorPos, EnergyBlocks.generatorBlock().defaultBlockState(), 3);
        level.setBlock(cableAPos, EnergyBlocks.cableBlock().defaultBlockState(), 3);
        level.setBlock(transformerPos, AdvancedEnergyBlocks.transformerBlock().defaultBlockState(), 3);
        level.setBlock(cableBPos, EnergyBlocks.cableBlock().defaultBlockState(), 3);
        level.setBlock(batteryPos, EnergyBlocks.batteryBlock().defaultBlockState(), 3);
        transformerGenerator = level.getBlockEntity(generatorPos) instanceof CoalGeneratorBlockEntity generator
                ? generator : null;
        transformer = level.getBlockEntity(transformerPos) instanceof TransformerBlockEntity block ? block : null;
        transformerBattery = level.getBlockEntity(batteryPos) instanceof BatteryBlockEntity battery ? battery : null;
        if (transformerGenerator == null || transformer == null || transformerBattery == null) {
            lines.add("FAIL could not place transformer test blocks");
            passed = false;
            return;
        }
        startGeneratorBurn(transformerGenerator, 1_200);
    }

    private static void startGeneratorBurn(CoalGeneratorBlockEntity generator, int burnTicks) {
        try {
            Field remaining = CoalGeneratorBlockEntity.class.getDeclaredField("burnTicksRemaining");
            remaining.setAccessible(true);
            remaining.setInt(generator, burnTicks);
            Field total = CoalGeneratorBlockEntity.class.getDeclaredField("burnTicksTotal");
            total.setAccessible(true);
            total.setInt(generator, burnTicks);
            Field fuel = CoalGeneratorBlockEntity.class.getDeclaredField("currentFuelId");
            fuel.setAccessible(true);
            fuel.set(generator, "minecraft:coal");
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Could not start generator burn", error);
        }
    }

    private static RenewableGeneratorBlockEntity blockEntity(BlockPos pos) {
        return level.getBlockEntity(pos) instanceof RenewableGeneratorBlockEntity generator ? generator : null;
    }

    private static void daytimeChecks() {
        passed &= check(lines, solar != null && solar.energyStored() > 0,
                "solar panel produces during daytime (stored=" + (solar == null ? -1 : solar.energyStored()) + ")");
        passed &= check(lines, wind != null && wind.energyStored() > 0,
                "wind turbine produces (stored=" + (wind == null ? -1 : wind.energyStored()) + ")");
        passed &= check(lines, hydroSource != null && hydroSource.energyStored() > 0,
                "hydroelectric generator detects adjacent source water (stored="
                        + (hydroSource == null ? -1 : hydroSource.energyStored()) + ")");
        passed &= check(lines, hydroFlowing != null && hydroFlowing.energyStored() > 0,
                "hydroelectric generator detects adjacent flowing water (stored="
                        + (hydroFlowing == null ? -1 : hydroFlowing.energyStored()) + ")");
        passed &= check(lines, transformerGenerator != null && transformerGenerator.isBurning(),
                "transformer test generator is burning fuel");
        passed &= check(lines, transformerBattery != null && transformerBattery.energyStored() > 0,
                "energy crosses the transformer into the battery (stored="
                        + (transformerBattery == null ? -1 : transformerBattery.energyStored()) + ")");
        passed &= check(lines, transformerBattery != null
                        && transformerBattery.energyStored() <= transformerBattery.energyCapacity(),
                "transformer battery energy within capacity (no duplication)");
    }

    private static void nightChecks() {
        passed &= check(lines, solar.energyStored() == solarBeforeNight,
                "solar panel produces no energy at night (" + solarBeforeNight + " -> "
                        + solar.energyStored() + ")");
        passed &= check(lines, wind.energyStored() > windBeforeNight,
                "wind turbine keeps producing at night (" + windBeforeNight + " -> "
                        + wind.energyStored() + ")");
        passed &= check(lines, hydroFlowing.energyStored() > hydroFlowBeforeNight,
                "hydroelectric generator with flowing water keeps producing at night ("
                        + hydroFlowBeforeNight + " -> " + hydroFlowing.energyStored() + ")");
        passed &= check(lines, transformerBattery.energyStored() > 0,
                "transformer network still delivers energy at night (stored="
                        + transformerBattery.energyStored() + ")");
    }

    private static boolean check(List<String> lines, boolean condition, String name) {
        lines.add((condition ? "PASS " : "FAIL ") + name);
        return condition;
    }
}
