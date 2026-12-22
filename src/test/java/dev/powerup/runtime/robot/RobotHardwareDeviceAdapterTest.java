package dev.powerup.runtime.robot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.device.DeviceCall;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceOperationResult;
import dev.powerup.runtime.device.DeviceState;
import dev.powerup.runtime.device.ProgramId;
import java.util.List;
import org.junit.jupiter.api.Test;

class RobotHardwareDeviceAdapterTest {
    @Test
    void adapterExposesControlledIdentityHardwareAndEnergyOperations() {
        RobotHardware hardware = RobotHardware.create("robot-adapter-1", "basic_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor"),
                RobotModuleRegistry.withDefaults(), 1_000);
        RobotHardwareDeviceAdapter adapter = new RobotHardwareDeviceAdapter(hardware);
        DeviceCall statusCall = call(hardware, "status", List.of());
        DictValue status = (DictValue) adapter.robotStatus(statusCall).valueOrThrow();
        ValueRuntime values = statusCall.values();
        assertEquals("robot-adapter-1", ((dev.powerup.runtime.StringValue) status.get(values.string("id"))).value());
        assertEquals(1_000, ((IntValue) status.get(values.string("energy"))).value());
        assertEquals(DeviceState.AVAILABLE, adapter.metadata().state());

        DeviceOperationResult extracted = adapter.energyExtract(call(hardware, "energyExtract",
                List.of(values.integer(500))));
        assertTrue(extracted.isSuccess());
        assertEquals(500, ((IntValue) extracted.valueOrThrow()).value());
        assertEquals(500, hardware.energy().stored());
        assertEquals(DeviceOperationResult.Status.UNSUPPORTED, adapter.robotMove(call(hardware, "move", List.of()))
                .status());

        hardware.damage(1_000);
        assertEquals(DeviceState.UNAVAILABLE, adapter.metadata().state());
        assertFalse(hardware.isOperational());
    }

    @Test
    void robotMoveRejectsDiagonalVerticalAndZeroSteps() {
        RobotHardware hardware = RobotHardware.create("robot-adapter-2", "basic_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor"),
                RobotModuleRegistry.withDefaults(), 1_000);
        RobotHardwareDeviceAdapter adapter = new RobotHardwareDeviceAdapter(hardware);
        ValueRuntime values = new ValueRuntime();
        adapter.setMovementController(new RobotMovementController(hardware, new TestWorld(),
                (from, to) -> true, new RobotMovementPose(0, 0, 64, 0, RobotMovementDirection.NORTH)));

        assertStepLimit(adapter, call(hardware, "move", List.of(values.integer(1), values.integer(0), values.integer(1))));
        assertStepLimit(adapter, call(hardware, "move", List.of(values.integer(0), values.integer(1), values.integer(0))));
        assertStepLimit(adapter, call(hardware, "move", List.of(values.integer(0), values.integer(0), values.integer(0))));
        assertStepLimit(adapter, call(hardware, "move", List.of(values.integer(2), values.integer(0), values.integer(0))));

        DeviceOperationResult forward = adapter.robotMove(call(hardware, "move",
                List.of(values.integer(0), values.integer(0), values.integer(-1))));
        assertTrue(forward.isSuccess());
        assertEquals(995, hardware.energy().stored());
    }

    private static void assertStepLimit(RobotHardwareDeviceAdapter adapter, DeviceCall call) {
        DeviceOperationResult result = adapter.robotMove(call);
        assertFalse(result.isSuccess());
        assertEquals("DEVICE_ROBOT_STEP_LIMIT", result.error().orElseThrow().code());
    }

    private static DeviceCall call(RobotHardware hardware, String function, List<dev.powerup.runtime.Value> arguments) {
        return new DeviceCall(DeviceId.of(hardware.id()), ProgramId.of("program-adapter"), "powerup.robot", function,
                arguments, 0, new ValueRuntime());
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
}
