package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.device.DeviceCall;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceOperationResult;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.machine.MachineKind;
import dev.powerup.runtime.machine.ProgrammableMachine;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.robot.RobotComputerService;
import dev.powerup.runtime.robot.RobotHardware;
import dev.powerup.runtime.robot.RobotHardwareDeviceAdapter;
import dev.powerup.runtime.robot.RobotHardwareSnapshot;
import dev.powerup.runtime.robot.RobotModuleRegistry;
import dev.powerup.runtime.robot.RobotMovementDirection;
import dev.powerup.runtime.robot.RobotDeploymentRegistry;
import dev.powerup.runtime.robot.RobotProgramAssignment;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

/**
 * Server-side integration checks for the robot subsystem. Runs only when the
 * POWERUP_ROBOT_IT environment variable names a result file, writes one line per
 * check plus a final ROBOT_IT_RESULT line, and then stops the server. The checks
 * exercise the real NeoForge world: block placement, physical block relocation,
 * collision, energy, NBT persistence round-trips, and a compiled robot program
 * that moves while its runtime is actively executing.
 */
@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class RobotServerIntegrationTest {
    private static final UUID OWNER = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID OTHER = UUID.fromString("99999999-8888-7777-6666-555555555555");

    private static String resultPath;
    private static int ticks;
    private static MinecraftServer server;
    private static ServerLevel level;
    private static BlockPos base;
    private static List<String> lines;
    private static boolean passed = true;
    private static RobotBlockEntity sensorRobot;
    private static BlockPos sensorOrigin;
    private static net.minecraft.world.entity.Entity sensorCow;
    private static net.minecraft.world.entity.Entity sensorZombie;
    private static ComputerBlockEntity wirelessComputer;
    private static ComputerBlockEntity wirelessComputer2;
    private static RobotBlockEntity wirelessRobotA;
    private static RobotBlockEntity wirelessRobotB;
    private static RobotBlockEntity wirelessRobotC;

    private RobotServerIntegrationTest() {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        resultPath = System.getenv("POWERUP_ROBOT_IT");
        if (resultPath == null || resultPath.isBlank()) {
            return;
        }
        server = event.getServer();
        level = server.overworld();
        base = new BlockPos(8, level.getMaxY() - 20, 8);
        clearArea(level, base);
        lines = new ArrayList<>();
    }

    @SubscribeEvent
    public static void onServerTick(net.neoforged.neoforge.event.tick.ServerTickEvent.Post event) {
        if (resultPath == null) {
            return;
        }
        ticks++;
        if (ticks == 10) {
            try {
                passed &= discoveryChecks(server, level, base, lines);
                passed &= movementChecks(server, level, base, lines);
                passed &= programMovementChecks(server, level, base, lines);
                sensorSetup(server, level, base, lines);
                wirelessSetup(server, level, base, lines);
            } catch (RuntimeException error) {
                lines.add("FAIL harness setup: " + error);
                passed = false;
            }
        } else if (ticks == 30) {
            try {
                passed &= sensorChecks(server, level, base, lines);
                passed &= wirelessChecks(server, level, base, lines);
                passed &= recipeChecks(server, lines);
                passed &= automationChecks(server, level, base, lines);
            } catch (RuntimeException error) {
                lines.add("FAIL harness checks: " + error);
                passed = false;
            }
            clearArea(level, base);
            lines.add(passed ? "PASS robot integration checks" : "FAIL robot integration checks");
            lines.add("ROBOT_IT_RESULT=" + (passed ? "PASS" : "FAIL"));
            try {
                Files.writeString(Path.of(resultPath), String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
            } catch (IOException error) {
                PowerUpMod.LOGGER.error("Robot integration result could not be written", error);
            }
            event.getServer().halt(false);
        }
    }

    private static void clearArea(ServerLevel level, BlockPos base) {
        for (int dx = -4; dx <= 4; dx++) {
            for (int dy = -2; dy <= 16; dy++) {
                for (int dz = -4; dz <= 4; dz++) {
                    level.setBlock(base.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
    }

    private static boolean discoveryChecks(MinecraftServer server, ServerLevel level, BlockPos base,
                                           List<String> lines) {
        level.setBlock(base, ComputerBlocks.computerBlock().defaultBlockState(), 3);
        if (!(level.getBlockEntity(base) instanceof ComputerBlockEntity computer)) {
            lines.add("FAIL computer block entity missing");
            return false;
        }
        boolean passed = true;
        passed &= check(lines, ComputerBlocks.computerBlock().getTicker(level, level.getBlockState(base),
                ComputerBlocks.computerBlockEntityType()) == null,
                "computer block leaves ticking to the central computer runtime (no double tick)");
        List<String> ownedIds = new ArrayList<>();
        String unownedId = null;
        for (Direction direction : Direction.values()) {
            BlockPos pos = base.relative(direction);
            level.setBlock(pos, RobotBlocks.robotBlock().defaultBlockState(), 3);
            if (!(level.getBlockEntity(pos) instanceof RobotBlockEntity robot)) {
                lines.add("FAIL robot block entity missing at " + direction);
                return false;
            }
            RobotHardwareSnapshot snapshot = snapshot("robot-it-" + direction.getName(), 0);
            RobotDeploymentRegistry.Reservation reservation = RobotServerRuntime.reserve(server, snapshot);
            robot.restore(snapshot);
            if (direction == Direction.DOWN) {
                unownedId = snapshot.id();
            } else {
                robot.restoreOwner(OWNER);
                ownedIds.add(snapshot.id());
            }
            if (!reservation.reserved() || !RobotServerRuntime.loaded(server, snapshot.id())) {
                lines.add("FAIL deployment registration at " + direction);
                passed = false;
            }
            robot.markRegistered();
            if (robot.energyCapability() == null) {
                lines.add("FAIL energy capability missing at " + direction);
                passed = false;
            }
        }
        RobotComputerService service = computer.robotService();
        List<String> listed = service.list(OWNER);
        for (String id : ownedIds) {
            if (!listed.contains(id)) {
                lines.add("FAIL robot list missing owned robot " + id);
                passed = false;
            }
        }
        if (unownedId == null || !listed.contains(unownedId)) {
            lines.add("FAIL robot list missing unclaimed robot " + unownedId);
            passed = false;
        }
        if (listed.size() != 6) {
            lines.add("FAIL robot list expected 6 robots but got " + listed);
            passed = false;
        }

        BlockPos distant = base.above(3);
        level.setBlock(distant, RobotBlocks.robotBlock().defaultBlockState(), 3);
        if (level.getBlockEntity(distant) instanceof RobotBlockEntity distantRobot) {
            RobotHardwareSnapshot distantSnapshot = snapshot("robot-it-distant-other", 0);
            RobotServerRuntime.reserve(server, distantSnapshot);
            distantRobot.restore(distantSnapshot);
            distantRobot.restoreOwner(OTHER);
            RobotServerRuntime.loaded(server, distantSnapshot.id());
            distantRobot.markRegistered();
            if (service.list(OWNER).contains(distantSnapshot.id()) || service.list(OTHER).contains(distantSnapshot.id())) {
                lines.add("FAIL robot list exposed a non-adjacent robot");
                passed = false;
            }
        }

        if (RobotServerRuntime.register(server, snapshot("robot-it-north", 0))) {
            lines.add("FAIL duplicate robot identity was registered");
            passed = false;
        }
        if (RobotServerRuntime.pickup(server, "robot-it-north").isEmpty()) {
            lines.add("FAIL registry pickup of loaded robot failed");
            passed = false;
        }
        if (RobotServerRuntime.pickup(server, "robot-it-north").isPresent()) {
            lines.add("FAIL registry pickup duplicated robot identity");
            passed = false;
        }
        return passed;
    }

    private static void sensorSetup(MinecraftServer server, ServerLevel level, BlockPos base, List<String> lines) {
        sensorOrigin = base.above(14);
        level.setBlock(sensorOrigin.north(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(sensorOrigin.east(), Blocks.DIRT.defaultBlockState(), 3);
        level.setBlock(sensorOrigin, RobotBlocks.robotBlock().defaultBlockState(), 3);
        if (!(level.getBlockEntity(sensorOrigin) instanceof RobotBlockEntity robot)) {
            lines.add("FAIL could not place sensor test robot");
            passed = false;
            return;
        }
        RobotHardwareSnapshot sensorSnapshot = RobotHardware.create("robot-it-sensor", "advanced_chassis",
                List.of("advanced_processor", "advanced_battery", "advanced_motor", "advanced_sensor_module"),
                RobotModuleRegistry.withDefaults(), 5_000).snapshot();
        if (!RobotServerRuntime.reserve(server, sensorSnapshot).reserved()) {
            lines.add("FAIL sensor robot deployment reservation");
            passed = false;
            return;
        }
        robot.restore(sensorSnapshot);
        robot.restoreOwner(OWNER);
        if (!RobotServerRuntime.loaded(server, sensorSnapshot.id())) {
            lines.add("FAIL sensor robot deployment registration");
            passed = false;
            return;
        }
        robot.markRegistered();
        sensorRobot = robot;

        net.minecraft.world.entity.Entity cow = net.minecraft.world.entity.EntityType.COW.create(level,
                net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        net.minecraft.world.entity.Entity zombie = net.minecraft.world.entity.EntityType.ZOMBIE.create(level,
                net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        if (cow != null) {
            cow.snapTo(sensorOrigin.east(2).getX() + 0.5, sensorOrigin.east(2).getY(), sensorOrigin.east(2).getZ() + 0.5);
            cow.setNoGravity(true);
            lines.add("INFO cow spawned=" + level.addFreshEntity(cow) + " pos=" + cow.blockPosition());
            sensorCow = cow;
        }
        if (zombie != null) {
            zombie.snapTo(sensorOrigin.west(2).getX() + 0.5, sensorOrigin.west(2).getY(),
                    sensorOrigin.west(2).getZ() + 0.5);
            zombie.setNoGravity(true);
            lines.add("INFO zombie spawned=" + level.addFreshEntity(zombie) + " pos=" + zombie.blockPosition());
            sensorZombie = zombie;
        }
    }

    private static boolean sensorChecks(MinecraftServer server, ServerLevel level, BlockPos base,
                                        List<String> lines) {
        boolean passed = true;
        if (sensorRobot == null) {
            lines.add("FAIL sensor test robot missing");
            return false;
        }
        BlockPos origin = sensorOrigin;
        RobotBlockEntity robot = sensorRobot;
        ValueRuntime values = new ValueRuntime();

        DeviceOperationResult available = robot.deviceAdapter().sensorAvailable(sensorCall(robot, "available",
                List.of()));
        passed &= check(lines, available.isSuccess() && ((dev.powerup.runtime.BooleanValue) available.valueOrThrow())
                .value(), "sensor available reports loaded chunk");

        DeviceOperationResult block = robot.deviceAdapter().sensorBlock(sensorCall(robot, "block", List.of(
                values.integer(0), values.integer(0), values.integer(-1))));
        passed &= check(lines, block.isSuccess() && "minecraft:stone".equals(
                ((dev.powerup.runtime.StringValue) ((dev.powerup.runtime.DictValue) block.valueOrThrow())
                        .get(values.string("id"))).value()), "sensor block reads real world block id");
        passed &= check(lines, ((dev.powerup.runtime.BooleanValue) ((dev.powerup.runtime.DictValue) block
                .valueOrThrow()).get(values.string("solid"))).value(), "sensor block reports solid state");

        DeviceOperationResult dirt = robot.deviceAdapter().sensorBlock(sensorCall(robot, "block", List.of(
                values.integer(1), values.integer(0), values.integer(0))));
        passed &= check(lines, dirt.isSuccess() && "minecraft:dirt".equals(
                ((dev.powerup.runtime.StringValue) ((dev.powerup.runtime.DictValue) dirt.valueOrThrow())
                        .get(values.string("id"))).value()), "sensor block reads second real block");

        DeviceOperationResult outOfRange = robot.deviceAdapter().sensorBlock(sensorCall(robot, "block", List.of(
                values.integer(0), values.integer(5), values.integer(0))));
        passed &= check(lines, !outOfRange.isSuccess()
                && "SENSOR_RANGE_LIMIT".equals(outOfRange.error().orElseThrow().code()),
                "sensor block rejects offset beyond tier range");

        DeviceOperationResult blockId = robot.deviceAdapter().sensorBlockId(sensorCall(robot, "blockId", List.of(
                values.integer(0), values.integer(0), values.integer(-1))));
        passed &= check(lines, blockId.isSuccess() && "minecraft:stone".equals(
                ((dev.powerup.runtime.StringValue) blockId.valueOrThrow()).value()),
                "sensor blockId returns scalar block identifier");

        DeviceOperationResult solid = robot.deviceAdapter().sensorBlockSolid(sensorCall(robot, "blockSolid", List.of(
                values.integer(0), values.integer(0), values.integer(-1))));
        passed &= check(lines, solid.isSuccess() && ((dev.powerup.runtime.BooleanValue) solid.valueOrThrow()).value(),
                "sensor blockSolid detects solid block");
        DeviceOperationResult airSolid = robot.deviceAdapter().sensorBlockSolid(sensorCall(robot, "blockSolid",
                List.of(values.integer(0), values.integer(1), values.integer(0))));
        passed &= check(lines, airSolid.isSuccess()
                && !((dev.powerup.runtime.BooleanValue) airSolid.valueOrThrow()).value(),
                "sensor blockSolid rejects air as solid");

        DeviceOperationResult scan = robot.deviceAdapter().sensorScan(sensorCall(robot, "scan",
                List.of(values.integer(2))));
        boolean scanHasStone = false;
        if (scan.isSuccess()) {
            for (int index = 0; index < ((dev.powerup.runtime.ListValue) scan.valueOrThrow()).size(); index++) {
                dev.powerup.runtime.DictValue entry = (dev.powerup.runtime.DictValue) ((dev.powerup.runtime.ListValue)
                        scan.valueOrThrow()).get(index);
                if ("minecraft:stone".equals(((dev.powerup.runtime.StringValue) entry.get(values.string("id")))
                        .value())) {
                    scanHasStone = true;
                }
            }
        }
        passed &= check(lines, scanHasStone, "sensor scan finds placed stone block");

        DeviceOperationResult entities = robot.deviceAdapter().sensorEntities(sensorCall(robot, "entities",
                List.of(values.integer(4))));
        boolean hasAnimal = false;
        boolean hasMonster = false;
        if (entities.isSuccess()) {
            dev.powerup.runtime.ListValue readings = (dev.powerup.runtime.ListValue) entities.valueOrThrow();
            for (int index = 0; index < readings.size(); index++) {
                String category = ((dev.powerup.runtime.StringValue) ((dev.powerup.runtime.DictValue) readings.get(
                        index)).get(values.string("category"))).value();
                hasAnimal |= "animal".equals(category);
                hasMonster |= "monster".equals(category);
            }
        }
        passed &= check(lines, hasAnimal && hasMonster, "sensor entities categorizes spawned animal and monster");
        DeviceOperationResult entityCount = robot.deviceAdapter().sensorEntityCount(sensorCall(robot, "entityCount",
                List.of(values.integer(4))));
        passed &= check(lines, entityCount.isSuccess()
                && ((dev.powerup.runtime.IntValue) entityCount.valueOrThrow()).value() >= 2,
                "sensor entityCount reports spawned entities");
        if (sensorCow != null) {
            sensorCow.discard();
            sensorCow = null;
        }
        if (sensorZombie != null) {
            sensorZombie.discard();
            sensorZombie = null;
        }

        DeviceOperationResult environment = robot.deviceAdapter().sensorEnvironment(sensorCall(robot, "environment",
                List.of()));
        passed &= check(lines, environment.isSuccess() && !((dev.powerup.runtime.StringValue) ((dev.powerup.runtime.DictValue)
                environment.valueOrThrow()).get(values.string("biome"))).value().isEmpty(),
                "sensor environment reads real biome");
        DeviceOperationResult isDay = robot.deviceAdapter().sensorIsDay(sensorCall(robot, "isDay", List.of()));
        passed &= check(lines, isDay.isSuccess(), "sensor isDay returns a boolean reading");

        DeviceOperationResult energy = robot.deviceAdapter().sensorEnergy(sensorCall(robot, "energy", List.of()));
        passed &= check(lines, energy.isSuccess() && ((dev.powerup.runtime.IntValue) ((dev.powerup.runtime.DictValue)
                energy.valueOrThrow()).get(values.string("capacity"))).value() == 10_000,
                "sensor energy reads robot battery capacity");
        DeviceOperationResult energyPercent = robot.deviceAdapter().sensorEnergyPercent(sensorCall(robot,
                "energyPercent", List.of()));
        passed &= check(lines, energyPercent.isSuccess() && ((dev.powerup.runtime.IntValue) energyPercent
                .valueOrThrow()).value() == 50, "sensor energyPercent reads scalar percentage");
        DeviceOperationResult energyLow = robot.deviceAdapter().sensorEnergyLow(sensorCall(robot, "energyLow",
                List.of()));
        passed &= check(lines, energyLow.isSuccess()
                && !((dev.powerup.runtime.BooleanValue) energyLow.valueOrThrow()).value(),
                "sensor energyLow is false at half charge");

        DeviceOperationResult robotState = robot.deviceAdapter().sensorRobotState(sensorCall(robot, "robotState",
                List.of()));
        passed &= check(lines, robotState.isSuccess() && "NORTH".equals(
                ((dev.powerup.runtime.StringValue) ((dev.powerup.runtime.DictValue) robotState.valueOrThrow())
                        .get(values.string("direction"))).value()), "sensor robotState reads orientation");

        DeviceOperationResult distance = robot.deviceAdapter().sensorDistance(sensorCall(robot, "distance", List.of(
                values.integer(3), values.integer(0), values.integer(0))));
        passed &= check(lines, distance.isSuccess() && ((dev.powerup.runtime.IntValue) distance.valueOrThrow())
                .value() == 3, "sensor distance computes chebyshev distance");

        final PbcModule sensorModule;
        try {
            sensorModule = compile("def main():\n    if powerup.sensor.blockSolid(0, 0, -1):\n"
                    + "        powerup.robot.turnLeft()\n    if powerup.sensor.energyLow():\n"
                    + "        return 2\n    return 0\n");
        } catch (RuntimeException error) {
            lines.add("FAIL sensor program compilation: " + error);
            return false;
        }
        RobotHardwareDeviceAdapter sensorAdapter = robot.deviceAdapter();
        RobotProgramAssignment sensorAssignment;
        try {
            sensorAssignment = RobotProgramAssignment.create(
                    ComputerProgramReference.main(ProgramId.of("it-sensor")), sensorModule,
                    sensorAdapter.metadata().supportedCapabilities());
        } catch (RuntimeException error) {
            lines.add("FAIL sensor program assignment: " + error);
            return false;
        }
        passed &= check(lines, robot.assignProgram(sensorAssignment, OWNER).success(), "sensor program assigned");
        passed &= check(lines, robot.startProgram(OWNER).success(), "sensor program started");
        for (int tick = 0; tick < 100 && robot.isProgramActive(); tick++) {
            robot.serverTick();
        }
        passed &= check(lines, !robot.isProgramActive(), "sensor program completed");
        passed &= check(lines, robot.movementPose() != null
                && robot.movementPose().direction() == RobotMovementDirection.WEST,
                "sensor reading drove physical program behavior (turned west)");
        level.setBlock(origin.north(), Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(origin.east(), Blocks.AIR.defaultBlockState(), 3);
        return passed;
    }

    private static void wirelessSetup(MinecraftServer server, ServerLevel level, BlockPos base, List<String> lines) {
        BlockPos computerPos = base.above(8).east(3);
        BlockPos computer2Pos = computerPos.south(2);
        level.setBlock(computerPos, ComputerBlocks.computerBlock().defaultBlockState(), 3);
        level.setBlock(computer2Pos, ComputerBlocks.computerBlock().defaultBlockState(), 3);
        level.setBlock(computerPos.south(), NetworkBlocks.cableBlock().defaultBlockState(), 3);
        if (level.getBlockEntity(computerPos) instanceof ComputerBlockEntity computer) {
            chargeComputer(computer);
            wirelessComputer = computer;
        } else {
            lines.add("FAIL could not place wireless computer");
            passed = false;
        }
        if (level.getBlockEntity(computer2Pos) instanceof ComputerBlockEntity computer) {
            chargeComputer(computer);
            wirelessComputer2 = computer;
        } else {
            lines.add("FAIL could not place second wireless computer");
            passed = false;
        }
        wirelessRobotA = placeWirelessRobot(server, level, base.above(10).east(3), "robot-it-wireless-a", 1_000);
        wirelessRobotB = placeWirelessRobot(server, level, base.above(10).west(3), "robot-it-wireless-b", 1_000,
                List.of("advanced_sensor_module"));
        wirelessRobotC = placeWirelessRobot(server, level, base.above(10).east(3).north(40), "robot-it-wireless-c",
                1_000);
        if (wirelessRobotA == null || wirelessRobotB == null || wirelessRobotC == null) {
            lines.add("FAIL could not place wireless test robots");
            passed = false;
        }
    }

    private static void chargeComputer(ComputerBlockEntity computer) {
        long remaining = 5_000;
        while (remaining > 0) {
            long inserted = computer.insertEnergy(Math.min(remaining, computer.maxEnergyTransfer()));
            if (inserted <= 0) {
                return;
            }
            remaining -= inserted;
        }
    }

    private static RobotBlockEntity placeWirelessRobot(MinecraftServer server, ServerLevel level, BlockPos pos,
                                                       String id, long energy) {
        return placeWirelessRobot(server, level, pos, id, energy, List.of());
    }

    private static RobotBlockEntity placeWirelessRobot(MinecraftServer server, ServerLevel level, BlockPos pos,
                                                       String id, long energy, List<String> extraModules) {
        level.setBlock(pos, RobotBlocks.robotBlock().defaultBlockState(), 3);
        if (!(level.getBlockEntity(pos) instanceof RobotBlockEntity robot)) {
            return null;
        }
        List<String> modules = new ArrayList<>(List.of("advanced_processor", "advanced_battery", "advanced_motor",
                "basic_wireless_module"));
        modules.addAll(extraModules);
        RobotHardwareSnapshot snapshot = RobotHardware.create(id, "advanced_chassis",
                modules, RobotModuleRegistry.withDefaults(), energy).snapshot();
        if (!RobotServerRuntime.reserve(server, snapshot).reserved()) {
            return null;
        }
        robot.restore(snapshot);
        robot.restoreOwner(OWNER);
        if (!RobotServerRuntime.loaded(server, snapshot.id())) {
            return null;
        }
        robot.markRegistered();
        return robot;
    }

    private static boolean wirelessChecks(MinecraftServer server, ServerLevel level, BlockPos base,
                                          List<String> lines) {
        boolean passed = true;
        if (wirelessComputer == null || wirelessComputer2 == null || wirelessRobotA == null || wirelessRobotB == null
                || wirelessRobotC == null) {
            lines.add("FAIL wireless test devices missing");
            return false;
        }
        ComputerDeviceAdapter computer = wirelessComputer.deviceAdapter();
        ComputerDeviceAdapter computer2 = wirelessComputer2.deviceAdapter();
        RobotHardwareDeviceAdapter robotA = wirelessRobotA.deviceAdapter();
        RobotHardwareDeviceAdapter robotB = wirelessRobotB.deviceAdapter();
        ValueRuntime values = new ValueRuntime();
        String computerAddress = "wireless:" + wirelessComputer.deviceId().value();
        String computer2Address = "wireless:" + wirelessComputer2.deviceId().value();
        String robotAAddress = "wireless:" + wirelessRobotA.hardware().id();
        String robotBAddress = "wireless:" + wirelessRobotB.hardware().id();
        String robotCAddress = "wireless:" + wirelessRobotC.hardware().id();

        DeviceOperationResult available = computer.networkWirelessAvailable(networkCall(wirelessComputer.deviceId(),
                "wirelessAvailable", List.of()));
        passed &= check(lines, available.isSuccess()
                && ((dev.powerup.runtime.BooleanValue) available.valueOrThrow()).value(),
                "wireless computer reports availability");
        DeviceOperationResult address = computer.networkWirelessAddress(networkCall(wirelessComputer.deviceId(),
                "wirelessAddress", List.of()));
        passed &= check(lines, address.isSuccess()
                && computerAddress.equals(((dev.powerup.runtime.StringValue) address.valueOrThrow()).value()),
                "wireless computer address uses the wireless transport");

        DeviceOperationResult scan = computer.networkWirelessScan(networkCall(wirelessComputer.deviceId(),
                "wirelessScan", List.of()));
        boolean scanHasA = false;
        boolean scanHasB = false;
        boolean scanHasC = false;
        if (scan.isSuccess()) {
            dev.powerup.runtime.ListValue entries = (dev.powerup.runtime.ListValue) scan.valueOrThrow();
            for (int index = 0; index < entries.size(); index++) {
                String nodeId = ((dev.powerup.runtime.StringValue) ((dev.powerup.runtime.DictValue) entries.get(index))
                        .get(values.string("nodeId"))).value();
                scanHasA |= nodeId.equals(wirelessRobotA.hardware().id());
                scanHasB |= nodeId.equals(wirelessRobotB.hardware().id());
                scanHasC |= nodeId.equals(wirelessRobotC.hardware().id());
            }
        }
        passed &= check(lines, scanHasA && scanHasB && !scanHasC,
                "wireless discovery finds in-range robots and rejects the distant robot");

        DeviceOperationResult signal = computer.networkSignal(networkCall(wirelessComputer.deviceId(), "signal",
                List.of(values.string(robotAAddress))));
        passed &= check(lines, signal.isSuccess() && ((dev.powerup.runtime.IntValue) signal.valueOrThrow())
                .value() > 0, "wireless signal is positive in range");
        DeviceOperationResult noSignal = computer.networkSignal(networkCall(wirelessComputer.deviceId(), "signal",
                List.of(values.string(robotCAddress))));
        passed &= check(lines, noSignal.isSuccess()
                && ((dev.powerup.runtime.IntValue) noSignal.valueOrThrow()).value() == 0,
                "wireless signal is zero out of range");

        DeviceOperationResult channel = computer.networkChannel(networkCall(wirelessComputer.deviceId(), "channel",
                List.of()));
        passed &= check(lines, channel.isSuccess() && "default".equals(
                ((dev.powerup.runtime.StringValue) channel.valueOrThrow()).value()),
                "wireless channel defaults to default");
        DeviceOperationResult setChannel = computer.networkSetChannel(networkCall(wirelessComputer.deviceId(),
                "setChannel", List.of(values.string("w33"))));
        passed &= check(lines, setChannel.isSuccess(), "wireless channel can be configured");
        DeviceOperationResult rescan = computer.networkWirelessScan(networkCall(wirelessComputer.deviceId(),
                "wirelessScan", List.of()));
        passed &= check(lines, rescan.isSuccess()
                && ((dev.powerup.runtime.ListValue) rescan.valueOrThrow()).size() == 0,
                "channel mismatch hides discovered devices");
        passed &= check(lines, computer.networkSetChannel(networkCall(wirelessComputer.deviceId(), "setChannel",
                List.of(values.string("default")))).isSuccess(), "wireless channel can be restored");

        long computerEnergyBefore = wirelessComputer.energyStored();
        DeviceOperationResult sent = computer.networkSend(networkCall(wirelessComputer.deviceId(), "send",
                List.of(values.string(robotAAddress), values.string("PING"))));
        passed &= check(lines, sent.isSuccess(), "wireless computer sends to robot");
        passed &= check(lines, wirelessComputer.energyStored() == computerEnergyBefore - 2,
                "wireless transmission charges the computer energy");
        DeviceOperationResult robotPending = robotA.networkPending(networkCall(DeviceId.of("robot-it-wireless-a"),
                "pending", List.of()));
        passed &= check(lines, robotPending.isSuccess()
                && ((dev.powerup.runtime.IntValue) robotPending.valueOrThrow()).value() == 1,
                "robot receives the pending wireless message");
        DeviceOperationResult robotMessage = robotA.networkReceive(networkCall(DeviceId.of("robot-it-wireless-a"),
                "receive", List.of()));
        passed &= check(lines, robotMessage.isSuccess()
                && robotMessage.valueOrThrow() instanceof dev.powerup.runtime.DictValue robotDict
                && "PING".equals(((dev.powerup.runtime.StringValue) robotDict.get(values.string("payload")))
                        .value())
                && computerAddress.equals(((dev.powerup.runtime.StringValue) robotDict.get(values.string("source")))
                        .value()),
                "robot receives the computer message with source address");

        long robotEnergyBefore = wirelessRobotA.hardware().energy().stored();
        DeviceOperationResult robotSent = robotA.networkSend(networkCall(DeviceId.of("robot-it-wireless-a"), "send",
                List.of(values.string(computerAddress), values.string("PONG"))));
        passed &= check(lines, robotSent.isSuccess(), "wireless robot sends to computer");
        passed &= check(lines, wirelessRobotA.hardware().energy().stored() < robotEnergyBefore,
                "robot transmission charges the robot battery");
        DeviceOperationResult computerMessage = computer.networkReceive(networkCall(wirelessComputer.deviceId(),
                "receive", List.of()));
        passed &= check(lines, computerMessage.isSuccess()
                && computerMessage.valueOrThrow() instanceof dev.powerup.runtime.DictValue computerDict
                && "PONG".equals(((dev.powerup.runtime.StringValue) computerDict.get(values.string("payload")))
                        .value()),
                "computer receives the robot message");

        DeviceOperationResult outOfRange = robotA.networkSend(networkCall(DeviceId.of("robot-it-wireless-a"), "send",
                List.of(values.string(robotCAddress), values.string("X"))));
        passed &= check(lines, !outOfRange.isSuccess() && "DEVICE_NETWORK_DISCONNECTED".equals(
                outOfRange.error().orElseThrow().code()), "out-of-range wireless send is rejected");

        passed &= check(lines, robotB.networkSetChannel(networkCall(DeviceId.of("robot-it-wireless-b"),
                "setChannel", List.of(values.string("other")))).isSuccess(), "robot channel can be configured");
        DeviceOperationResult wrongChannel = robotA.networkSend(networkCall(DeviceId.of("robot-it-wireless-a"),
                "send", List.of(values.string(robotBAddress), values.string("X"))));
        passed &= check(lines, !wrongChannel.isSuccess() && "DEVICE_NETWORK_CHANNEL".equals(
                wrongChannel.error().orElseThrow().code()), "channel mismatch rejects the message");
        passed &= check(lines, robotB.networkSetChannel(networkCall(DeviceId.of("robot-it-wireless-b"),
                "setChannel", List.of(values.string("default")))).isSuccess(), "robot channel restored");

        wirelessRobotA.hardware().energy().setStored(0);
        DeviceOperationResult pendingBeforeResult = computer.networkPending(
                networkCall(wirelessComputer.deviceId(), "pending", List.of()));
        int computerPendingBefore = pendingBeforeResult.isSuccess()
                ? (int) ((dev.powerup.runtime.IntValue) pendingBeforeResult.valueOrThrow()).value() : -1;
        DeviceOperationResult noEnergy = robotA.networkSend(networkCall(DeviceId.of("robot-it-wireless-a"), "send",
                List.of(values.string(computerAddress), values.string("X"))));
        passed &= check(lines, !noEnergy.isSuccess() && "DEVICE_INSUFFICIENT_ENERGY".equals(
                noEnergy.error().orElseThrow().code()), "insufficient energy rejects transmission");
        int computerPendingAfter = (int) ((dev.powerup.runtime.IntValue) computer.networkPending(
                networkCall(wirelessComputer.deviceId(), "pending", List.of())).valueOrThrow()).value();
        passed &= check(lines, computerPendingAfter == computerPendingBefore,
                "rejected transmission does not deliver or charge");
        wirelessRobotA.hardware().energy().setStored(1_000);

        DeviceOperationResult wiredSend = computer.networkSend(networkCall(wirelessComputer.deviceId(), "send",
                List.of(values.string("wired:" + wirelessComputer2.deviceId().value()), values.string("WIRED"))));
        passed &= check(lines, wiredSend.isSuccess(), "wired computer sends over the cable network");
        DeviceOperationResult wiredMessage = computer2.networkReceive(networkCall(wirelessComputer2.deviceId(),
                "receive", List.of()));
        passed &= check(lines, wiredMessage.isSuccess()
                && wiredMessage.valueOrThrow() instanceof dev.powerup.runtime.DictValue wiredDict
                && "WIRED".equals(((dev.powerup.runtime.StringValue) wiredDict.get(values.string("payload")))
                        .value()),
                "second computer receives the wired message");

        final PbcModule sendModule;
        try {
            sendModule = compile("def main():\n    powerup.network.send(\"" + computerAddress + "\", \"FROM_ROBOT\")\n"
                    + "    return 0\n");
        } catch (RuntimeException error) {
            lines.add("FAIL wireless program compilation: " + error);
            return false;
        }
        RobotProgramAssignment sendAssignment;
        try {
            sendAssignment = RobotProgramAssignment.create(
                    ComputerProgramReference.main(ProgramId.of("it-wireless-send")), sendModule,
                    robotA.metadata().supportedCapabilities());
        } catch (RuntimeException error) {
            lines.add("FAIL wireless program assignment: " + error);
            return false;
        }
        passed &= check(lines, wirelessRobotA.assignProgram(sendAssignment, OWNER).success(),
                "wireless send program assigned to robot");
        passed &= check(lines, wirelessRobotA.startProgram(OWNER).success(), "wireless send program started");
        for (int tick = 0; tick < 100 && wirelessRobotA.isProgramActive(); tick++) {
            wirelessRobotA.serverTick();
        }
        lines.add("INFO wireless send program status: " + wirelessRobotA.programStatus(OWNER).diagnostic());
        DeviceOperationResult programMessage = computer.networkReceive(networkCall(wirelessComputer.deviceId(),
                "receive", List.of()));
        passed &= check(lines, programMessage.isSuccess()
                && programMessage.valueOrThrow() instanceof dev.powerup.runtime.DictValue programDict
                && "FROM_ROBOT".equals(((dev.powerup.runtime.StringValue) programDict.get(values.string("payload")))
                        .value()),
                "compiled robot program transmits wirelessly to the computer");

        passed &= check(lines, computer.networkSend(networkCall(wirelessComputer.deviceId(), "send",
                List.of(values.string(robotAAddress), values.string("WAKE")))).isSuccess(),
                "computer wakes the robot with a wireless message");
        final PbcModule pendingModule;
        try {
            pendingModule = compile("def main():\n    if powerup.network.pending() > 0:\n"
                    + "        powerup.robot.turnLeft()\n    return 0\n");
        } catch (RuntimeException error) {
            lines.add("FAIL wireless pending program compilation: " + error);
            return false;
        }
        RobotProgramAssignment pendingAssignment;
        try {
            pendingAssignment = RobotProgramAssignment.create(
                    ComputerProgramReference.main(ProgramId.of("it-wireless-pending")), pendingModule,
                    robotA.metadata().supportedCapabilities());
        } catch (RuntimeException error) {
            lines.add("FAIL wireless pending program assignment: " + error);
            return false;
        }
        passed &= check(lines, wirelessRobotA.assignProgram(pendingAssignment, OWNER).success(),
                "wireless pending program assigned to robot");
        passed &= check(lines, wirelessRobotA.startProgram(OWNER).success(), "wireless pending program started");
        for (int tick = 0; tick < 100 && wirelessRobotA.isProgramActive(); tick++) {
            wirelessRobotA.serverTick();
        }
        passed &= check(lines, wirelessRobotA.movementPose() != null
                && wirelessRobotA.movementPose().direction() == RobotMovementDirection.WEST,
                "sensor-style scalar pending reading drives robot program behavior");
        return passed;
    }

    private static boolean recipeChecks(MinecraftServer server, List<String> lines) {
        boolean passed = true;
        String[] names = {"computer", "coal_generator", "solar_panel", "wind_turbine", "hydroelectric_generator",
                "battery", "energy_cable", "transformer", "network_cable", "programmable_processor",
                "programmable_sorter", "programmable_fabricator", "robot_assembly_station", "basic_chassis",
                "advanced_chassis", "basic_processor", "advanced_processor", "basic_battery", "advanced_battery",
                "basic_motor", "advanced_motor", "generic_tool_module", "advanced_tool_module",
                "basic_sensor_module", "advanced_sensor_module", "basic_wireless_module",
                "advanced_wireless_module"};
        for (String name : names) {
            boolean loaded = server.getRecipeManager()
                    .byKey(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.RECIPE,
                            net.minecraft.resources.Identifier.fromNamespaceAndPath("powerup", name)))
                    .isPresent();
            passed &= check(lines, loaded, "survival recipe loaded: powerup:" + name);
        }
        return passed;
    }

    private static boolean automationChecks(MinecraftServer server, ServerLevel level, BlockPos base,
                                            List<String> lines) {
        boolean passed = true;
        ValueRuntime values = new ValueRuntime();

        BlockPos sorterPos = base.above(4).west(3);
        level.setBlock(sorterPos, MachineBlocks.block(MachineKind.SORTER).defaultBlockState(), 3);
        if (level.getBlockEntity(sorterPos) instanceof ProgrammableMachineBlockEntity sorterBlock) {
            sorterBlock.onLoad();
            ProgrammableMachine sorter = sorterBlock.machine();
            passed &= check(lines, sorter.configure("route", "minecraft:stone=output-0").success(),
                    "sorter stone route configured");
            passed &= check(lines, sorter.configure("route", "minecraft:dirt=output-1").success(),
                    "sorter dirt route configured");
            passed &= check(lines, sorter.configure("default", "hold").success(), "sorter default destination holds");
            sorter.energy().insert(1_000);
            sorter.insertInput("minecraft:stone", 2);
            sorter.insertInput("minecraft:dirt", 2);
            passed &= check(lines, sorter.start().success(), "sorter started");
            for (int tick = 0; tick < 20; tick++) {
                sorterBlock.serverTick();
            }
            passed &= check(lines, sorter.destinations().get(0).get("minecraft:stone") == 2,
                    "sorter routed stone to first output");
            passed &= check(lines, sorter.destinations().get(1).get("minecraft:dirt") == 2,
                    "sorter routed dirt to second output");
            passed &= check(lines, sorter.input().get("minecraft:stone") == 0
                    && sorter.input().get("minecraft:dirt") == 0, "sorter input inventory drained");
        } else {
            lines.add("FAIL could not place programmable sorter");
            passed = false;
        }

        BlockPos fabricatorPos = base.above(4).east(3);
        level.setBlock(fabricatorPos, MachineBlocks.block(MachineKind.FABRICATOR).defaultBlockState(), 3);
        if (level.getBlockEntity(fabricatorPos) instanceof ProgrammableMachineBlockEntity fabricatorBlock) {
            fabricatorBlock.onLoad();
            ProgrammableMachine fabricator = fabricatorBlock.machine();
            passed &= check(lines, fabricator.configure("recipe", "fabricate_torch").success(),
                    "fabricator recipe configured");
            fabricator.insertInput("minecraft:coal", 1);
            fabricator.insertInput("minecraft:stick", 1);
            fabricator.energy().insert(4);
            passed &= check(lines, fabricator.start().success(), "fabricator started with partial energy");
            for (int tick = 0; tick < 10; tick++) {
                fabricatorBlock.serverTick();
            }
            passed &= check(lines, fabricator.output().get("minecraft:torch") == 0
                    && "INSUFFICIENT_ENERGY".equals(fabricator.diagnostic()),
                    "fabricator withholds output while energy is insufficient");
            fabricator.energy().insert(1_000);
            passed &= check(lines, fabricator.start().success(), "fabricator resumed after recharge");
            for (int tick = 0; tick < 20; tick++) {
                fabricatorBlock.serverTick();
            }
            passed &= check(lines, fabricator.output().get("minecraft:torch") == 4,
                    "fabricator produced torches once energy was restored");
        } else {
            lines.add("FAIL could not place programmable fabricator");
            passed = false;
        }

        if (wirelessComputer != null && wirelessRobotB != null) {
            final PbcModule monitorModule;
            try {
                monitorModule = compile("def main():\n    if powerup.sensor.energyPercent() < 90:\n"
                        + "        powerup.network.send(\"wireless:robot-it-wireless-b\", \"LOW_ENERGY\")\n"
                        + "    return 0\n");
            } catch (RuntimeException error) {
                lines.add("FAIL energy monitor program compilation: " + error);
                return false;
            }
            wirelessComputer.onLoad();
            wirelessComputer.installProgram(
                    ComputerProgramReference.forModule(ProgramId.of("it-energy-monitor"), monitorModule),
                    monitorModule);
            wirelessComputer.requestRun();
            RobotHardwareDeviceAdapter robotB = wirelessRobotB.deviceAdapter();
            for (int tick = 0; tick < 200; tick++) {
                wirelessComputer.serverTick();
                DeviceOperationResult pendingNow = robotB.networkPending(
                        networkCall(DeviceId.of("robot-it-wireless-b"), "pending", List.of()));
                if (pendingNow.isSuccess() && ((dev.powerup.runtime.IntValue) pendingNow.valueOrThrow()).value() > 0) {
                    break;
                }
            }
            DeviceOperationResult monitorPending = robotB.networkPending(
                    networkCall(DeviceId.of("robot-it-wireless-b"), "pending", List.of()));
            passed &= check(lines, monitorPending.isSuccess() && ((dev.powerup.runtime.IntValue) monitorPending
                    .valueOrThrow()).value() == 1, "energy monitor message queued at robot");
            DeviceOperationResult monitorMessage = robotB.networkReceive(
                    networkCall(DeviceId.of("robot-it-wireless-b"), "receive", List.of()));
            passed &= check(lines, monitorMessage.isSuccess()
                    && monitorMessage.valueOrThrow() instanceof dev.powerup.runtime.DictValue monitorDict
                    && "LOW_ENERGY".equals(((dev.powerup.runtime.StringValue) monitorDict.get(values.string("payload")))
                            .value()),
                    "computer energy monitor warned the robot wirelessly");
        } else {
            lines.add("FAIL energy monitor devices missing");
            passed = false;
        }

        if (wirelessRobotB != null) {
            BlockPos robotBPos = wirelessRobotB.getBlockPos();
            level.setBlock(robotBPos.north(2), Blocks.STONE.defaultBlockState(), 3);
            final PbcModule avoidModule;
            try {
                avoidModule = compile("def main():\n    powerup.robot.move(0, 0, -1)\n    powerup.time.wait(6)\n"
                        + "    if powerup.sensor.blockSolid(0, 0, -1):\n        powerup.robot.turnLeft()\n"
                        + "    return 0\n");
            } catch (RuntimeException error) {
                lines.add("FAIL obstacle avoidance program compilation: " + error);
                return false;
            }
            RobotHardwareDeviceAdapter robotBAdapter = wirelessRobotB.deviceAdapter();
            final RobotProgramAssignment avoidAssignment;
            try {
                avoidAssignment = RobotProgramAssignment.create(
                        ComputerProgramReference.main(ProgramId.of("it-obstacle-avoid")), avoidModule,
                        robotBAdapter.metadata().supportedCapabilities());
            } catch (RuntimeException error) {
                lines.add("FAIL obstacle avoidance program assignment: " + error);
                return false;
            }
            passed &= check(lines, wirelessRobotB.assignProgram(avoidAssignment, OWNER).success(),
                    "obstacle avoidance program assigned");
            passed &= check(lines, wirelessRobotB.startProgram(OWNER).success(),
                    "obstacle avoidance program started");
            RobotBlockEntity current = wirelessRobotB;
            for (int tick = 0; tick < 200 && current.isProgramActive(); tick++) {
                current.serverTick();
                if (current.movementPose() != null) {
                    RobotBlockEntity atPose = robotAt(level, new BlockPos(current.movementPose().x(),
                            current.movementPose().y(), current.movementPose().z()));
                    if (atPose != null && atPose != current) {
                        current = atPose;
                    }
                }
            }
            passed &= check(lines, !current.isProgramActive(), "obstacle avoidance program completed");
            passed &= check(lines, robotAt(level, robotBPos.north()) != null,
                    "robot physically advanced toward the obstacle");
            passed &= check(lines, current.movementPose() != null
                    && current.movementPose().direction() == RobotMovementDirection.WEST,
                    "robot turned after detecting the obstacle");
            level.setBlock(robotBPos.north(2), Blocks.AIR.defaultBlockState(), 3);
        } else {
            lines.add("FAIL obstacle avoidance robot missing");
            passed = false;
        }

        if (wirelessComputer != null && wirelessRobotA != null) {
            RobotHardwareDeviceAdapter robotAAdapter = wirelessRobotA.deviceAdapter();
            for (int settle = 0; settle < 10; settle++) {
                wirelessRobotA.serverTick();
            }
            for (int drain = 0; drain < 8; drain++) {
                DeviceOperationResult pendingResult = robotAAdapter.networkPending(
                        networkCall(DeviceId.of("robot-it-wireless-a"), "pending", List.of()));
                int pending = pendingResult.isSuccess()
                        ? (int) ((dev.powerup.runtime.IntValue) pendingResult.valueOrThrow()).value() : 0;
                if (pending <= 0) {
                    break;
                }
                robotAAdapter.networkReceive(networkCall(DeviceId.of("robot-it-wireless-a"), "receive", List.of()));
            }
            String robotAAddress = "wireless:" + wirelessRobotA.hardware().id();
            passed &= check(lines, wirelessComputer.deviceAdapter().networkSend(networkCall(
                    wirelessComputer.deviceId(), "send",
                    List.of(values.string(robotAAddress), values.string("GO")))).isSuccess(),
                    "computer sent wireless movement command");
            final PbcModule controlModule;
            try {
                controlModule = compile("def main():\n    if powerup.network.pending() > 0:\n"
                        + "        powerup.robot.move(-1, 0, 0)\n    return 0\n");
            } catch (RuntimeException error) {
                lines.add("FAIL wireless control program compilation: " + error);
                return false;
            }
            final RobotProgramAssignment controlAssignment;
            try {
                controlAssignment = RobotProgramAssignment.create(
                        ComputerProgramReference.main(ProgramId.of("it-wireless-control")), controlModule,
                        robotAAdapter.metadata().supportedCapabilities());
            } catch (RuntimeException error) {
                lines.add("FAIL wireless control program assignment: " + error);
                return false;
            }
            passed &= check(lines, wirelessRobotA.assignProgram(controlAssignment, OWNER).success(),
                    "wireless control program assigned");
            passed &= check(lines, wirelessRobotA.startProgram(OWNER).success(),
                    "wireless control program started");
            BlockPos robotAPos = wirelessRobotA.getBlockPos();
            RobotBlockEntity current = wirelessRobotA;
            for (int tick = 0; tick < 200 && current.isProgramActive(); tick++) {
                current.serverTick();
                if (current.movementPose() != null) {
                    RobotBlockEntity atPose = robotAt(level, new BlockPos(current.movementPose().x(),
                            current.movementPose().y(), current.movementPose().z()));
                    if (atPose != null && atPose != current) {
                        current = atPose;
                    }
                }
            }
            passed &= check(lines, !current.isProgramActive(), "wireless control program completed");
            passed &= check(lines, robotAt(level, robotAPos.west()) != null,
                    "robot physically moved after the wireless command");
        } else {
            lines.add("FAIL wireless control devices missing");
            passed = false;
        }
        return passed;
    }

    private static DeviceCall networkCall(DeviceId device, String function, List<dev.powerup.runtime.Value> arguments) {
        return new DeviceCall(device, ProgramId.of("it-network"), "powerup.network", function, arguments, 0,
                new ValueRuntime());
    }

    private static boolean movementChecks(MinecraftServer server, ServerLevel level, BlockPos base,
                                          List<String> lines) {        boolean passed = true;
        BlockPos origin = base.above(6);
        RobotBlockEntity robot = placeRobot(server, level, origin, "robot-it-mover", 1_000, OWNER);
        if (robot == null) {
            lines.add("FAIL could not place movement test robot");
            return false;
        }
        ValueRuntime values = new ValueRuntime();

        DeviceOperationResult forward = robot.deviceAdapter().robotMove(call(robot, "move",
                List.of(values.integer(0), values.integer(0), values.integer(-1))));
        check(lines, forward.isSuccess(), "forward move request accepted");
        passed &= forward.isSuccess();
        robot.serverTick();
        BlockPos afterForward = origin.north();
        RobotBlockEntity moved = robotAt(level, afterForward);
        passed &= check(lines, moved != null && moved.isDeviceLoaded(), "robot block physically relocated north");
        passed &= check(lines, level.getBlockState(origin).isAir(), "origin block cleared after relocation");
        if (moved != null && moved.isDeviceLoaded() && moved.deviceAdapter() != null) {
            passed &= check(lines, moved.movementPose().z() == afterForward.getZ(), "pose follows physical position");
            passed &= check(lines, moved.hardware().energy().stored() == 995, "movement energy charged once");
            passed &= check(lines, moved.movementPose().direction() == RobotMovementDirection.NORTH,
                    "orientation preserved across relocation");
            for (int tick = 0; tick < 5; tick++) {
                moved.serverTick();
            }

            DeviceOperationResult turn = moved.deviceAdapter().robotTurnLeft(call(moved, "turnLeft", List.of()));
            passed &= check(lines, turn.isSuccess(), "turn left accepted");
            moved.serverTick();
            passed &= check(lines, moved.movementPose().direction() == RobotMovementDirection.WEST,
                    "logical orientation turned west");
            passed &= check(lines, level.getBlockState(afterForward).getValue(RobotBlock.FACING) == Direction.WEST,
                    "blockstate facing synchronized to clients");
            for (int tick = 0; tick < 2; tick++) {
                moved.serverTick();
            }

            DeviceOperationResult backward = moved.deviceAdapter().robotMove(call(moved, "move",
                    List.of(values.integer(-1), values.integer(0), values.integer(0))));
            passed &= check(lines, backward.isSuccess(), "forward move while facing west accepted");
            moved.serverTick();
            RobotBlockEntity movedWest = robotAt(level, afterForward.west());
            passed &= check(lines, movedWest != null && movedWest.isDeviceLoaded(), "robot physically moved west");
            if (movedWest != null && movedWest.isDeviceLoaded() && movedWest.deviceAdapter() != null) {
                passed &= check(lines, movedWest.hardware().energy().stored() == 989,
                        "turn and second movement energy charged once each");

                level.setBlock(afterForward.west(2), Blocks.STONE.defaultBlockState(), 3);
                DeviceOperationResult blocked = movedWest.deviceAdapter().robotMove(call(movedWest, "move",
                        List.of(values.integer(-1), values.integer(0), values.integer(0))));
                passed &= check(lines, !blocked.isSuccess(), "movement into a solid block rejected");
                passed &= check(lines, robotAt(level, afterForward.west()) != null, "robot unchanged after collision");
                passed &= check(lines, movedWest.hardware().energy().stored() == 989,
                        "collision does not charge energy");

                CompoundTag tag = movedWest.saveWithFullMetadata(level.registryAccess());
                RobotBlockEntity fresh = new RobotBlockEntity(movedWest.getBlockPos(),
                        level.getBlockState(movedWest.getBlockPos()));
                fresh.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
                passed &= check(lines, fresh.movementPose() != null
                        && fresh.movementPose().direction() == RobotMovementDirection.WEST,
                        "orientation persisted through NBT round-trip");
                passed &= check(lines, fresh.movementPose() != null
                        && fresh.movementPose().x() == movedWest.getBlockPos().getX()
                        && fresh.movementPose().z() == movedWest.getBlockPos().getZ(),
                        "position persisted through NBT round-trip");
                passed &= check(lines, OWNER.equals(fresh.ownerId()), "ownership persisted through NBT round-trip");
                passed &= check(lines, fresh.hardware().energy().stored() == 989,
                        "battery charge persisted through NBT round-trip");

                CompoundTag corrupted = tag.copy();
                corrupted.putString("PowerUpRobotPose", "not-a-pose");
                RobotBlockEntity freshCorrupted = new RobotBlockEntity(movedWest.getBlockPos(),
                        level.getBlockState(movedWest.getBlockPos()));
                boolean corruptedFailed = false;
                try {
                    freshCorrupted.loadWithComponents(
                            TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), corrupted));
                } catch (RuntimeException error) {
                    corruptedFailed = true;
                }
                passed &= check(lines, !corruptedFailed && freshCorrupted.movementPose() != null
                        && freshCorrupted.movementPose().direction() == RobotMovementDirection.NORTH,
                        "corrupted pose rejected safely with default orientation");

                movedWest.hardware().energy().setStored(0);
                DeviceOperationResult exhausted = movedWest.deviceAdapter().robotMove(call(movedWest, "move",
                        List.of(values.integer(-1), values.integer(0), values.integer(0))));
                passed &= check(lines, !exhausted.isSuccess(), "movement without energy rejected");
                passed &= check(lines, robotAt(level, afterForward.west()) != null,
                        "robot unchanged after energy exhaustion");
            }
        }
        level.setBlock(afterForward.west(2), Blocks.AIR.defaultBlockState(), 3);
        return passed;
    }

    private static boolean programMovementChecks(MinecraftServer server, ServerLevel level, BlockPos base,
                                                 List<String> lines) {
        boolean passed = true;
        BlockPos origin = base.above(12);
        level.setBlock(origin, RobotBlocks.robotBlock().defaultBlockState(), 3);
        RobotBlockEntity robot = level.getBlockEntity(origin) instanceof RobotBlockEntity placed ? placed : null;
        if (robot == null) {
            lines.add("FAIL could not place program test robot");
            return false;
        }
        RobotHardwareSnapshot programSnapshot = RobotHardware.create("robot-it-programmer", "advanced_chassis",
                List.of("advanced_processor", "advanced_battery", "advanced_motor"), RobotModuleRegistry.withDefaults(),
                5_000).snapshot();
        if (!RobotServerRuntime.reserve(server, programSnapshot).reserved()) {
            lines.add("FAIL program robot deployment reservation");
            return false;
        }
        robot.restore(programSnapshot);
        robot.restoreOwner(OWNER);
        if (!RobotServerRuntime.loaded(server, programSnapshot.id())) {
            lines.add("FAIL program robot deployment registration");
            return false;
        }
        robot.markRegistered();
        final PbcModule module;
        try {
            module = compile("def main():\n    powerup.robot.move(0, 0, -1)\n    powerup.time.wait(6)\n"
                    + "    powerup.robot.move(0, 0, -1)\n    return 1\n");
        } catch (RuntimeException error) {
            lines.add("FAIL program compilation: " + error);
            return false;
        }
        RobotHardwareDeviceAdapter adapter = robot.deviceAdapter();
        RobotProgramAssignment assignment;
        try {
            assignment = RobotProgramAssignment.create(ComputerProgramReference.main(ProgramId.of("it-programmer")),
                    module, adapter.metadata().supportedCapabilities());
        } catch (RuntimeException error) {
            lines.add("FAIL program assignment: " + error);
            return false;
        }
        passed &= check(lines, robot.assignProgram(assignment, OWNER).success(), "program assigned to robot");
        passed &= check(lines, robot.startProgram(OWNER).success(), "program started");
        RobotBlockEntity current = robot;
        lines.add("INFO program after start: " + robot.programStatus(OWNER).diagnostic());
        for (int tick = 0; tick < 200 && current.isProgramActive(); tick++) {
            current.serverTick();
            if (tick < 6 || !current.isProgramActive()) {
                lines.add("INFO tick " + tick + " pose=" + current.movementPose() + " active=" + current.isProgramActive()
                        + " lastMove=" + (current.movementLastResult() == null ? "none"
                                : current.movementLastResult().code()) + " status="
                        + current.programStatus(OWNER).diagnostic());
            }
            if (current.movementPose() != null) {
                RobotBlockEntity atPose = robotAt(level, new BlockPos(current.movementPose().x(),
                        current.movementPose().y(), current.movementPose().z()));
                if (atPose != null && atPose != current) {
                    current = atPose;
                    lines.add("INFO relocated to " + current.getBlockPos() + " active=" + current.isProgramActive()
                            + " status=" + current.programStatus(OWNER).diagnostic());
                }
            }
        }
        RobotBlockEntity finalRobot = robotAt(level, origin.north(2));
        passed &= check(lines, finalRobot != null && finalRobot.isDeviceLoaded(),
                "program-driven robot physically relocated two blocks");
        passed &= check(lines, level.getBlockState(origin).isAir() && level.getBlockState(origin.north()).isAir(),
                "program movement cleared both origin blocks");
        if (finalRobot != null) {
            passed &= check(lines, !finalRobot.isProgramActive(), "program completed after relocated execution");
            passed &= check(lines, finalRobot.movementPose().direction() == RobotMovementDirection.NORTH,
                    "orientation preserved through program-driven relocation");
            passed &= check(lines, finalRobot.hardware().energy().stored() < 5_000,
                    "program and movement energy consumed");
        }
        return passed;
    }

    private static RobotBlockEntity placeRobot(MinecraftServer server, ServerLevel level, BlockPos pos, String id,
                                               long energy, UUID owner) {
        level.setBlock(pos, RobotBlocks.robotBlock().defaultBlockState(), 3);
        if (!(level.getBlockEntity(pos) instanceof RobotBlockEntity robot)) {
            return null;
        }
        RobotHardwareSnapshot snapshot = snapshot(id, energy);
        if (!RobotServerRuntime.reserve(server, snapshot).reserved()) {
            return null;
        }
        robot.restore(snapshot);
        robot.restoreOwner(owner);
        if (!RobotServerRuntime.loaded(server, snapshot.id())) {
            return null;
        }
        robot.markRegistered();
        return robot;
    }

    private static RobotBlockEntity robotAt(ServerLevel level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof RobotBlockEntity robot ? robot : null;
    }

    private static DeviceCall call(RobotBlockEntity robot, String function, List<dev.powerup.runtime.Value> arguments) {
        return new DeviceCall(DeviceId.of(robot.hardware().id()), ProgramId.of("it-program"), "powerup.robot", function,
                arguments, 0, new ValueRuntime());
    }

    private static DeviceCall sensorCall(RobotBlockEntity robot, String function,
                                         List<dev.powerup.runtime.Value> arguments) {
        return new DeviceCall(DeviceId.of(robot.hardware().id()), ProgramId.of("it-sensor"), "powerup.sensor", function,
                arguments, 0, new ValueRuntime());
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        if (!lexed.diagnostics().isEmpty()) {
            throw new IllegalArgumentException("lex: " + lexed.diagnostics());
        }
        ParseResult parsed = Parser.parse(lexed.tokens());
        if (parsed.hasErrors()) {
            throw new IllegalArgumentException("parse: " + parsed.diagnostics());
        }
        CompilationResult compiled = Compiler.compile(parsed.program());
        if (!compiled.isSuccess()) {
            throw new IllegalArgumentException("compile: " + compiled.diagnostics());
        }
        PbcModule module = compiled.moduleOrThrow();
        if (!PbcVerifier.verify(module).isValid()) {
            throw new IllegalArgumentException("verify: " + PbcVerifier.verify(module).diagnostics());
        }
        return module;
    }

    private static boolean check(List<String> lines, boolean condition, String name) {
        lines.add((condition ? "PASS " : "FAIL ") + name);
        return condition;
    }

    private static RobotHardwareSnapshot snapshot(String id, long energy) {
        return RobotHardware.create(id, "basic_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor"), RobotModuleRegistry.withDefaults(), energy)
                .snapshot();
    }
}
