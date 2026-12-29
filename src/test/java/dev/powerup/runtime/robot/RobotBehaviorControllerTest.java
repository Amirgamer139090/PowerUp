package dev.powerup.runtime.robot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.device.DeviceCall;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceOperationResult;
import dev.powerup.runtime.device.ProgramId;
import java.util.List;
import org.junit.jupiter.api.Test;

class RobotBehaviorControllerTest {
    @Test
    void planIsBoundedAndRepeatsDeterministically() {
        assertThrows(IllegalArgumentException.class, () -> new RobotBehaviorPlan(List.of(), 1));
        assertThrows(IllegalArgumentException.class, () -> new RobotBehaviorPlan(
                java.util.Collections.nCopies(17, RobotMovementAction.TURN_LEFT), 1));
        assertThrows(IllegalArgumentException.class, () -> new RobotBehaviorPlan(
                List.of(RobotMovementAction.TURN_LEFT), 0));
        assertThrows(IllegalArgumentException.class, () -> new RobotBehaviorPlan(
                List.of(RobotMovementAction.TURN_LEFT), 17));

        RobotHardware hardware = hardware(100);
        RobotMovementController movement = new RobotMovementController(hardware, new TestWorld(), new TestSink(),
                new RobotMovementPose(0, 0, 64, 0, RobotMovementDirection.NORTH));
        RobotBehaviorController behavior = new RobotBehaviorController(movement);
        assertTrue(behavior.start(new RobotBehaviorPlan(List.of(RobotMovementAction.TURN_LEFT,
                RobotMovementAction.TURN_RIGHT), 2)).running());
        for (int index = 0; index < 30 && behavior.isRunning(); index++) {
            behavior.tick();
        }
        assertFalse(behavior.isRunning());
        assertEquals("COMPLETED", behavior.status().diagnostic());
        assertEquals(2, behavior.status().completedRepetitions());
        assertEquals(RobotMovementDirection.NORTH, movement.pose().direction());
        assertEquals(96, hardware.energy().stored());
    }

    @Test
    void behaviorStopsOnMovementFailureAndGuestApiValidatesPlans() {
        RobotHardware hardware = hardware(100);
        RobotMovementController movement = new RobotMovementController(hardware, new TestWorld(), null,
                new RobotMovementPose(0, 0, 64, 0, RobotMovementDirection.NORTH));
        RobotBehaviorController behavior = new RobotBehaviorController(movement);
        behavior.start(new RobotBehaviorPlan(List.of(RobotMovementAction.FORWARD), 1));
        behavior.tick();
        assertFalse(behavior.isRunning());
        assertEquals("WORLD_MOVEMENT_UNAVAILABLE", behavior.status().diagnostic());

        RobotHardwareDeviceAdapter adapter = new RobotHardwareDeviceAdapter(hardware);
        adapter.setMovementController(movement);
        adapter.setBehaviorController(behavior);
        ValueRuntime values = new ValueRuntime();
        DeviceCall call = new DeviceCall(DeviceId.of(hardware.id()), ProgramId.of("behavior-program"), "powerup.robot",
                "behaviorStart", List.of(values.list(values.string("TURN_LEFT")), values.integer(1)), 0, values);
        DeviceOperationResult result = adapter.robotBehaviorStart(call);
        assertTrue(result.isSuccess(), result.error().toString());
        assertEquals("RUNNING", ((dev.powerup.runtime.StringValue) result.valueOrThrow()).value());
        DeviceCall invalid = new DeviceCall(DeviceId.of(hardware.id()), ProgramId.of("behavior-program"), "powerup.robot",
                "behaviorStart", List.of(values.list(values.integer(1)), values.integer(1)), 0, values);
        assertEquals(DeviceOperationResult.Status.INVALID_ARGUMENT, adapter.robotBehaviorStart(invalid).status());
    }

    private static RobotHardware hardware(long energy) {
        return RobotHardware.create("robot-behavior", "basic_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor"), RobotModuleRegistry.withDefaults(), energy);
    }

    private static final class TestWorld implements RobotMovementWorld {
        @Override
        public boolean isLoaded(long dimension, int x, int y, int z) {
            return true;
        }

        @Override
        public boolean isSolid(long dimension, int x, int y, int z) {
            return false;
        }
    }

    private static final class TestSink implements RobotMovementSink {
        @Override
        public boolean move(RobotMovementPose from, RobotMovementPose to) {
            return true;
        }
    }
}
