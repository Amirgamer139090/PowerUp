package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.runtime.robot.RobotComputerService;
import dev.powerup.runtime.robot.RobotHardware;
import dev.powerup.runtime.robot.RobotHardwareSnapshot;
import dev.powerup.runtime.robot.RobotModuleRegistry;
import dev.powerup.runtime.robot.RobotDeploymentRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

/**
 * Server-side integration checks for the robot subsystem. Runs only when the
 * POWERUP_ROBOT_IT environment variable names a result file, writes one line per
 * check plus a final ROBOT_IT_RESULT line, and then stops the server.
 */
@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class RobotServerIntegrationTest {
    private static final UUID OWNER = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID OTHER = UUID.fromString("99999999-8888-7777-6666-555555555555");

    private RobotServerIntegrationTest() {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        String resultPath = System.getenv("POWERUP_ROBOT_IT");
        if (resultPath == null || resultPath.isBlank()) {
            return;
        }
        List<String> lines = new ArrayList<>();
        boolean passed = true;
        try {
            passed = run(event.getServer(), lines);
        } catch (RuntimeException error) {
            lines.add("FAIL harness: " + error);
            passed = false;
        }
        lines.add("ROBOT_IT_RESULT=" + (passed ? "PASS" : "FAIL"));
        try {
            Files.writeString(Path.of(resultPath), String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
        } catch (IOException error) {
            PowerUpMod.LOGGER.error("Robot integration result could not be written", error);
        }
        event.getServer().halt(false);
    }

    private static boolean run(MinecraftServer server, List<String> lines) {
        ServerLevel level = server.overworld();
        BlockPos base = new BlockPos(8, level.getMaxY() - 20, 8);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -1; dy <= 3; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    level.setBlock(base.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
        level.setBlock(base, ComputerBlocks.computerBlock().defaultBlockState(), 3);
        if (!(level.getBlockEntity(base) instanceof ComputerBlockEntity computer)) {
            lines.add("FAIL computer block entity missing");
            return false;
        }
        boolean passed = true;
        List<String> ownedIds = new ArrayList<>();
        String unownedId = null;
        for (Direction direction : Direction.values()) {
            BlockPos pos = base.relative(direction);
            level.setBlock(pos, RobotBlocks.robotBlock().defaultBlockState(), 3);
            if (!(level.getBlockEntity(pos) instanceof RobotBlockEntity robot)) {
                lines.add("FAIL robot block entity missing at " + direction);
                return false;
            }
            RobotHardwareSnapshot snapshot = snapshot("robot-it-" + direction.getName());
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
            RobotHardwareSnapshot distantSnapshot = snapshot("robot-it-distant-other");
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

        RobotHardwareSnapshot duplicate = snapshot("robot-it-north");
        if (RobotServerRuntime.register(server, duplicate)) {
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

        for (Direction direction : Direction.values()) {
            level.setBlock(base.relative(direction), Blocks.AIR.defaultBlockState(), 3);
        }
        level.setBlock(base, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(base.above(3), Blocks.AIR.defaultBlockState(), 3);
        lines.add(passed ? "PASS robot integration checks" : "FAIL robot integration checks");
        return passed;
    }

    private static RobotHardwareSnapshot snapshot(String id) {
        return RobotHardware.create(id, "basic_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor"), RobotModuleRegistry.withDefaults())
                .snapshot();
    }
}
