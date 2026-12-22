package dev.powerup.runtime.robot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RobotMovementControllerTest {
    @Test
    void movementQueuesPhysicalTranslationAndAppliesItAtTheSafePoint() {
        RobotHardware hardware = hardware(100);
        TestWorld world = new TestWorld();
        TestSink sink = new TestSink();
        RobotMovementController controller = new RobotMovementController(hardware, world, sink,
                new RobotMovementPose(0, 0, 64, 0, RobotMovementDirection.NORTH));
        RobotMovementResult moved = controller.request(RobotMovementAction.FORWARD);
        assertTrue(moved.success());
        assertEquals(-1, moved.pose().z());
        assertEquals(95, hardware.energy().stored());
        assertTrue(controller.hasPendingMove());
        assertEquals("MOVEMENT_COOLDOWN", controller.request(RobotMovementAction.FORWARD).code());
        assertEquals("MOVEMENT_COOLDOWN", controller.request(RobotMovementAction.TURN_LEFT).code());

        controller.applyPendingMove();
        assertFalse(controller.hasPendingMove());
        assertEquals(1, sink.moves);
        assertEquals(-1, sink.lastTo.z());
        assertEquals("OK", controller.lastResult().orElseThrow().code());

        for (int index = 0; index < 5; index++) {
            controller.tick();
        }
        world.solid.add("0,64,-2");
        long energy = hardware.energy().stored();
        assertEquals("COLLISION", controller.request(RobotMovementAction.FORWARD).code());
        assertEquals(-1, controller.pose().z());
        assertEquals(energy, hardware.energy().stored());
        assertTrue(controller.request(RobotMovementAction.TURN_LEFT).success());
        assertEquals(RobotMovementDirection.WEST, controller.pose().direction());
        for (int index = 0; index < 2; index++) {
            controller.tick();
        }
        hardware.energy().setStored(0);
        assertEquals("INSUFFICIENT_ENERGY", controller.request(RobotMovementAction.TURN_RIGHT).code());
        assertTrue(controller.isStopped());
    }

    @Test
    void rejectedAndFailingSinksRevertPoseAndRefundEnergy() {
        RobotHardware hardware = hardware(100);
        RobotMovementController rejected = new RobotMovementController(hardware, new TestWorld(),
                (from, to) -> false, new RobotMovementPose(0, 0, 64, 0, RobotMovementDirection.NORTH));
        assertTrue(rejected.request(RobotMovementAction.FORWARD).success());
        assertEquals(95, hardware.energy().stored());
        rejected.applyPendingMove();
        assertEquals(100, hardware.energy().stored());
        assertEquals(0, rejected.pose().z());
        assertEquals("MOVEMENT_REJECTED", rejected.lastResult().orElseThrow().code());

        RobotHardware throwingHardware = hardware(100);
        RobotMovementController throwing = new RobotMovementController(throwingHardware, new TestWorld(),
                (from, to) -> {
                    throw new IllegalStateException("boom");
                }, new RobotMovementPose(0, 0, 64, 0, RobotMovementDirection.NORTH));
        assertTrue(throwing.request(RobotMovementAction.BACKWARD).success());
        throwing.applyPendingMove();
        assertEquals(100, throwingHardware.energy().stored());
        assertEquals(0, throwing.pose().z());
        assertEquals("MOVEMENT_FAILED", throwing.lastResult().orElseThrow().code());
    }

    @Test
    void stopCancelsPendingTranslationAndRefunds() {
        RobotHardware hardware = hardware(100);
        TestSink sink = new TestSink();
        RobotMovementController controller = new RobotMovementController(hardware, new TestWorld(), sink,
                new RobotMovementPose(0, 0, 64, 0, RobotMovementDirection.NORTH));
        assertTrue(controller.request(RobotMovementAction.FORWARD).success());
        assertEquals(95, hardware.energy().stored());
        assertTrue(controller.stop().success());
        assertEquals(100, hardware.energy().stored());
        assertEquals(0, controller.pose().z());
        assertFalse(controller.hasPendingMove());
        controller.applyPendingMove();
        assertEquals(0, sink.moves);
        assertEquals("ROBOT_STOPPED", controller.request(RobotMovementAction.FORWARD).code());
        assertTrue(controller.start().success());
        assertEquals("INVALID_ORIENTATION", controller.setOrientation("UP").code());
        assertEquals("INVALID_ORIENTATION", controller.setOrientation("SOUTH").code());

        RobotHardware unloadedHardware = hardware(100);
        RobotMovementController unloaded = new RobotMovementController(unloadedHardware, new TestWorld(), new TestSink(),
                new RobotMovementPose(0, 0, 300, 0, RobotMovementDirection.NORTH));
        assertEquals("WORLD_UNLOADED", unloaded.request(RobotMovementAction.FORWARD).code());
        assertTrue(unloaded.isStopped());
        assertEquals(100, unloadedHardware.energy().stored());
    }

    @Test
    void unavailableWorldSinkDefersTranslationButAllowsBoundedTurns() {
        RobotHardware hardware = hardware(100);
        RobotMovementController controller = new RobotMovementController(hardware, new TestWorld(), null,
                new RobotMovementPose(0, 0, 64, 0, RobotMovementDirection.NORTH));
        assertEquals("WORLD_MOVEMENT_UNAVAILABLE", controller.request(RobotMovementAction.FORWARD).code());
        assertEquals(100, hardware.energy().stored());
        assertTrue(controller.request(RobotMovementAction.TURN_RIGHT).success());
        assertEquals(RobotMovementDirection.EAST, controller.pose().direction());
    }

    @Test
    void motionStateRestoreSeedsPoseCooldownAndResult() {
        RobotHardware hardware = hardware(100);
        RobotMovementController controller = new RobotMovementController(hardware, new TestWorld(), new TestSink(),
                new RobotMovementPose(0, 0, 64, 0, RobotMovementDirection.NORTH));
        RobotMovementPose restored = new RobotMovementPose(0, 5, 70, -3, RobotMovementDirection.EAST);
        controller.restoreMotionState(restored, 3, true,
                RobotMovementResult.success(restored, RobotMovementController.MOVE_ENERGY_COST));
        assertEquals(restored, controller.pose());
        assertEquals(3, controller.cooldownTicks());
        assertTrue(controller.isStopped());
        assertEquals("OK", controller.lastResult().orElseThrow().code());
        controller.restorePose(new RobotMovementPose(0, 5, 70, -3, RobotMovementDirection.WEST));
        assertEquals(RobotMovementDirection.WEST, controller.pose().direction());
        controller.remove();
        assertTrue(controller.isRemoved());
        controller.restorePose(restored);
        assertEquals(RobotMovementDirection.WEST, controller.pose().direction());
    }

    private static RobotHardware hardware(long energy) {
        return RobotHardware.create("robot-movement", "basic_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor"), RobotModuleRegistry.withDefaults(), energy);
    }

    private static final class TestWorld implements RobotMovementWorld {
        private final Set<String> solid = new HashSet<>();

        @Override
        public boolean isLoaded(long dimension, int x, int y, int z) {
            return dimension == 0 && y >= 0 && y < 256;
        }

        @Override
        public boolean isSolid(long dimension, int x, int y, int z) {
            return solid.contains(x + "," + y + "," + z);
        }
    }

    private static final class TestSink implements RobotMovementSink {
        private int moves;
        private RobotMovementPose lastTo;

        @Override
        public boolean move(RobotMovementPose from, RobotMovementPose to) {
            moves++;
            lastTo = to;
            return true;
        }
    }
}
